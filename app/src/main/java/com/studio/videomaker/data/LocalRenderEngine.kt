package com.studio.videomaker.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.MainThread
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * First local-only render path.
 *
 * Reads app-private source media directly and writes the MP4 under the same
 * project's private exports directory. It never contacts GitHub or uploads media.
 * Current scope is one source-video clip with its source audio preserved.
 */
@UnstableApi
object LocalRenderEngine {
    data class RenderResult(
        val outputFile: File,
        val durationMs: Long,
        val width: Int,
        val height: Int,
        val sizeBytes: Long,
        val sha256: String
    )

    @MainThread
    suspend fun renderSingleSourceVideo(
        context: Context,
        project: LocalProject,
        media: LocalMediaRecord
    ): RenderResult {
        require(project.projectId == media.projectId) { "Media belongs to a different project" }

        // The builder performs path, size and SHA-256 validation before any render.
        val plan = EditPlanBuilder.buildSingleSourceVideoPlan(project, media)
        val clip = plan.getJSONArray("tracks")
            .getJSONObject(0)
            .getJSONArray("clips")
            .getJSONObject(0)

        val source = File(media.localPath).canonicalFile
        val startMs = (clip.getDouble("source_in_sec") * 1000.0).toLong()
        val endMs = (clip.getDouble("source_out_sec") * 1000.0).toLong()
        require(startMs >= 0L && endMs > startMs) { "Invalid source clip range" }

        val projectDir = File(File(context.filesDir, "projects"), project.projectId)
        val exportDir = File(projectDir, "exports")
        check(exportDir.mkdirs() || exportDir.isDirectory) { "Could not create project export directory" }

        val renderId = "render-${System.currentTimeMillis()}"
        val pending = File(exportDir, ".$renderId.pending.mp4")
        val output = File(exportDir, "$renderId.mp4")
        check(!output.exists() && !pending.exists()) { "Render output already exists" }

        val mediaItem = MediaItem.Builder()
            .setUri(Uri.fromFile(source))
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(startMs)
                    .setEndPositionMs(endMs)
                    .build()
            )
            .build()
        val editedItem = EditedMediaItem.Builder(mediaItem).build()

        try {
            suspendCancellableCoroutine<Unit> { continuation ->
                val transformer = Transformer.Builder(context)
                    .setVideoMimeType("video/avc")
                    .setAudioMimeType("audio/mp4a-latm")
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(
                            composition: androidx.media3.transformer.Composition,
                            exportResult: ExportResult
                        ) {
                            if (continuation.isActive) continuation.resume(Unit)
                        }

                        override fun onError(
                            composition: androidx.media3.transformer.Composition,
                            exportResult: ExportResult,
                            exportException: ExportException
                        ) {
                            if (continuation.isActive) continuation.resumeWithException(exportException)
                        }
                    })
                    .build()

                continuation.invokeOnCancellation {
                    runCatching { transformer.cancel() }
                }
                transformer.start(editedItem, pending.absolutePath)
            }

            check(pending.isFile && pending.length() > 0L) { "Renderer completed without an MP4 file" }
            val metadata = probe(pending)
            check(metadata.first > 0L && metadata.second > 0 && metadata.third > 0) {
                "Rendered MP4 is missing valid video metadata"
            }
            check(pending.renameTo(output)) { "Could not finalize rendered MP4" }

            val result = RenderResult(
                outputFile = output,
                durationMs = metadata.first,
                width = metadata.second,
                height = metadata.third,
                sizeBytes = output.length(),
                sha256 = sha256(output)
            )
            writeManifest(projectDir, project, media, result, renderId)
            return result
        } catch (error: Exception) {
            pending.delete()
            output.delete()
            throw error
        }
    }

    /** Restores the most recent valid local export after the app is reopened. */
    fun latestRender(context: Context, project: LocalProject): RenderResult? {
        val exportDir = File(File(File(context.filesDir, "projects"), project.projectId), "exports")
        if (!exportDir.isDirectory) return null
        return exportDir.listFiles { file -> file.isFile && file.name.endsWith(".json") }
            .orEmpty()
            .sortedByDescending { it.lastModified() }
            .firstNotNullOfOrNull { manifestFile ->
                runCatching {
                    val json = JSONObject(manifestFile.readText(Charsets.UTF_8))
                    require(json.getString("schema_version") == "motion-local-render-v1")
                    require(json.getString("project_id") == project.projectId)
                    val output = File(exportDir, json.getString("output_file")).canonicalFile
                    require(output.parentFile == exportDir.canonicalFile && output.isFile && output.length() > 0L)
                    require(output.length() == json.getLong("size_bytes"))
                    val expectedHash = json.getString("output_sha256")
                    require(expectedHash.matches(Regex("[0-9a-f]{64}")) && sha256(output) == expectedHash)
                    val metadata = probe(output)
                    require(metadata.first > 0L && metadata.second > 0 && metadata.third > 0)
                    RenderResult(
                        outputFile = output,
                        durationMs = metadata.first,
                        width = metadata.second,
                        height = metadata.third,
                        sizeBytes = output.length(),
                        sha256 = expectedHash
                    )
                }.getOrNull()
            }
    }

    private fun probe(file: File): Triple<Long, Int, Int> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val encodedWidth = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val encodedHeight = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull()?.let { ((it % 360) + 360) % 360 } ?: 0
            val displayWidth = if (rotation == 90 || rotation == 270) encodedHeight else encodedWidth
            val displayHeight = if (rotation == 90 || rotation == 270) encodedWidth else encodedHeight
            Triple(durationMs, displayWidth, displayHeight)
        } finally {
            retriever.release()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun writeManifest(
        projectDir: File,
        project: LocalProject,
        media: LocalMediaRecord,
        result: RenderResult,
        renderId: String
    ) {
        val manifest = File(File(projectDir, "exports"), "$renderId.json")
        val temp = File(manifest.parentFile, ".${manifest.name}.tmp")
        val json = JSONObject()
            .put("schema_version", "motion-local-render-v1")
            .put("render_id", renderId)
            .put("project_id", project.projectId)
            .put("source_media_id", media.mediaId)
            .put("source_sha256", media.sha256)
            .put("output_file", result.outputFile.name)
            .put("output_sha256", result.sha256)
            .put("size_bytes", result.sizeBytes)
            .put("duration_ms", result.durationMs)
            .put("width", result.width)
            .put("height", result.height)
            .put("storage", "app_private_local")
            .put("renderer", "androidx_media3_transformer")
            .put("source_uploaded", false)
        try {
            temp.writeText(json.toString(2), Charsets.UTF_8)
            check(temp.renameTo(manifest)) { "Could not save render manifest" }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }
}
