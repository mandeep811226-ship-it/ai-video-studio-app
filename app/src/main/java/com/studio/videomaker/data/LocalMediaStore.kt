package com.studio.videomaker.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID

/** Imports source media into app-private project storage; media bytes never leave the device. */
data class LocalMediaRecord(
    val mediaId: String,
    val projectId: String,
    val localPath: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sha256: String,
    val durationMs: Long?,
    val width: Int?,
    val height: Int?
)

class LocalMediaStore(private val context: Context) {
    fun importVideo(projectId: String, sourceUri: Uri, displayName: String? = null): LocalMediaRecord {
        require(projectId.matches(Regex("[A-Za-z0-9_-]{1,80}"))) { "Invalid project ID" }
        val resolver = context.contentResolver
        val mimeType = resolver.getType(sourceUri) ?: "application/octet-stream"
        require(mimeType.startsWith("video/")) { "Selected file is not a video" }

        val safeName = sanitizeName(displayName ?: queryDisplayName(sourceUri) ?: "video")
        val mediaId = UUID.randomUUID().toString()
        val projectDir = File(File(context.filesDir, "projects"), projectId)
        val mediaDir = File(projectDir, "media")
        check(mediaDir.mkdirs() || mediaDir.isDirectory) { "Could not create project media directory" }

        val target = File(mediaDir, "$mediaId-$safeName")
        val temp = File(mediaDir, ".$mediaId.importing")
        val digest = MessageDigest.getInstance("SHA-256")
        var byteCount = 0L

        try {
            val input = resolver.openInputStream(sourceUri) ?: error("Could not open selected video")
            input.use { stream ->
                FileOutputStream(temp).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        byteCount += count
                    }
                    output.fd.sync()
                }
            }
            require(byteCount > 0L) { "Selected video is empty" }
            check(temp.renameTo(target)) { "Could not finalize imported video" }

            val metadata = probe(target)
            val record = LocalMediaRecord(
                mediaId, projectId, target.absolutePath, safeName, mimeType, byteCount,
                digest.digest().joinToString("") { "%02x".format(it) },
                metadata.first, metadata.second, metadata.third
            )
            writeManifest(projectDir, record)
            return record
        } catch (error: Exception) {
            temp.delete()
            target.delete()
            throw error
        }
    }

    /** Reads persisted media manifests and ignores records whose local bytes are missing. */
    fun listMedia(projectId: String): List<LocalMediaRecord> {
        require(projectId.matches(Regex("[A-Za-z0-9_-]{1,80}"))) { "Invalid project ID" }
        val mediaDir = File(File(File(context.filesDir, "projects"), projectId), "media")
        if (!mediaDir.isDirectory) return emptyList()
        return mediaDir.listFiles { file -> file.isFile && file.extension.equals("json", ignoreCase = true) }
            .orEmpty()
            .mapNotNull { manifest ->
                runCatching {
                    val json = JSONObject(manifest.readText(Charsets.UTF_8))
                    val path = json.getString("uri")
                    val mediaFile = File(path)
                    if (!mediaFile.isFile || !mediaFile.canonicalPath.startsWith(mediaDir.canonicalPath + File.separator)) {
                        return@runCatching null
                    }
                    LocalMediaRecord(
                        mediaId = json.getString("media_id"),
                        projectId = json.getString("project_id"),
                        localPath = mediaFile.absolutePath,
                        displayName = json.getString("display_name"),
                        mimeType = json.getString("mime_type"),
                        sizeBytes = json.getLong("size_bytes"),
                        sha256 = json.getString("sha256"),
                        durationMs = if (json.isNull("duration_ms")) null else json.getLong("duration_ms"),
                        width = if (json.isNull("width")) null else json.getInt("width"),
                        height = if (json.isNull("height")) null else json.getInt("height")
                    )
                }.getOrNull()
            }
            .sortedBy { it.displayName.lowercase() }
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull()

    private fun sanitizeName(value: String): String {
        val leaf = value.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('.', '_')
            .take(100)
        return leaf.ifBlank { "video" }
    }

    private fun probe(file: File): Triple<Long?, Int?, Int?> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            Triple(
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull(),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull(),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            )
        } finally {
            retriever.release()
        }
    }

    private fun writeManifest(projectDir: File, record: LocalMediaRecord) {
        val manifest = File(projectDir, "media/${record.mediaId}.json")
        val json = JSONObject()
            .put("schema_version", "motion-local-media-v1")
            .put("media_id", record.mediaId)
            .put("project_id", record.projectId)
            .put("uri", record.localPath)
            .put("display_name", record.displayName)
            .put("mime_type", record.mimeType)
            .put("size_bytes", record.sizeBytes)
            .put("sha256", record.sha256)
            .put("duration_ms", record.durationMs)
            .put("width", record.width)
            .put("height", record.height)
            .put("storage", "app_private_local")
        val temp = File(manifest.parentFile, ".${manifest.name}.tmp")
        temp.writeText(json.toString(2), Charsets.UTF_8)
        check(temp.renameTo(manifest)) { "Could not save local media manifest" }
    }
}
