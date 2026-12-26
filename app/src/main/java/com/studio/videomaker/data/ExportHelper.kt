package com.studio.videomaker.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import java.io.File

object ExportHelper {
    fun saveMp4(context: Context, sourceMp4: File, treeUriString: String, fileName: String): Uri {
        require(sourceMp4.exists() && sourceMp4.length() > 0L) { "Downloaded MP4 is empty or missing" }

        if (treeUriString.isNotBlank()) {
            val treeUri = Uri.parse(treeUriString)
            val root = DocumentFile.fromTreeUri(context, treeUri)
            if (root != null && root.canWrite()) {
                root.findFile(fileName)?.delete()
                val target = root.createFile("video/mp4", fileName)
                    ?: error("Could not create $fileName in chosen folder")
                context.contentResolver.openOutputStream(target.uri)?.use { out ->
                    sourceMp4.inputStream().use { it.copyTo(out) }
                } ?: error("Failed to open output stream for chosen folder")
                return target.uri
            }
        }

        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, "video/mp4")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/AIVideoStudio")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }

        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: error("MediaStore insert failed")

        resolver.openOutputStream(uri)?.use { out ->
            sourceMp4.inputStream().use { it.copyTo(out) }
        } ?: error("Failed to write to Downloads")

        values.clear()
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return uri
    }
}
