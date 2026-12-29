package com.studio.videomaker.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.text.SpannableString
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.graphics.Typeface
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Brightness
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.Contrast
import androidx.media3.effect.Crop
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.RgbFilter
import androidx.media3.effect.TextOverlay
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.google.common.collect.ImmutableList
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class TimelineRenderClip(
    val mediaPath: String,
    val startMs: Long,
    val endMs: Long,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val hue: Float = 0f,
    val crop: Float = 0f,
    val filter: String = "Original",
    val speed: Float = 1f,
    val volume: Float = 1f
)

@UnstableApi
object LocalTimelineRenderer {
    data class RenderResult(val outputFile: File, val durationMs: Long, val sizeBytes: Long, val sha256: String)

    suspend fun render(
        context: Context,
        projectId: String,
        clips: List<TimelineRenderClip>,
        textLayers: List<String>,
        imageOverlayPaths: List<String> = emptyList(),
        imageOverlayOpacity: Float = 1f,
        textSizePx: Int = 54,
        textOpacity: Float = 1f
    ): RenderResult {
        require(projectId.matches(Regex("[A-Za-z0-9_-]{1,80}"))) { "Invalid project ID" }
        require(clips.isNotEmpty()) { "Add at least one video clip before exporting" }

        val editedItems = clips.mapIndexed { index, clip ->
            val source = File(clip.mediaPath).canonicalFile
            require(source.isFile && source.length() > 0L) { "Timeline clip ${index + 1} is missing" }
            require(clip.startMs >= 0L && clip.endMs > clip.startMs) { "Timeline clip ${index + 1} has an invalid trim range" }
            val mediaItem = MediaItem.Builder()
                .setUri(Uri.fromFile(source))
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(clip.startMs)
                        .setEndPositionMs(clip.endMs)
                        .build()
                ).build()

            val videoEffects = mutableListOf<androidx.media3.common.Effect>()
            val audioProcessors = mutableListOf<androidx.media3.common.audio.AudioProcessor>()
            val speed = clip.speed.coerceIn(0.25f, 4f)
            if (speed != 1f) {
                videoEffects.add(SpeedChangeEffect(speed))
                val sonic = SonicAudioProcessor()
                sonic.setSpeed(speed)
                sonic.setPitch(1f)
                audioProcessors.add(sonic)
            }
            if (clip.volume < 0.999f) {
                val mixer = ChannelMixingAudioProcessor()
                val gain = clip.volume.coerceIn(0f, 1f)
                mixer.putChannelMixingMatrix(ChannelMixingMatrix(1, 1, floatArrayOf(gain)))
                mixer.putChannelMixingMatrix(ChannelMixingMatrix(2, 2, floatArrayOf(gain, 0f, 0f, gain)))
                audioProcessors.add(mixer)
            }
            if (clip.brightness != 0f) videoEffects.add(Brightness(clip.brightness.coerceIn(-1f, 1f)))
            if (clip.contrast != 0f) videoEffects.add(Contrast(clip.contrast.coerceIn(-1f, 1f)))
            if (clip.saturation != 0f || clip.hue != 0f) {
                videoEffects.add(
                    HslAdjustment.Builder()
                        .adjustHue(clip.hue.coerceIn(-180f, 180f))
                        .adjustSaturation((clip.saturation * 100f).coerceIn(-100f, 100f))
                        .build()
                )
            }
            if (clip.crop > 0f) {
                val inset = clip.crop.coerceIn(0f, 0.45f)
                videoEffects.add(Crop(-1f + inset, 1f - inset, -1f + inset, 1f - inset))
            }
            when (clip.filter) {
                "Mono" -> videoEffects.add(RgbFilter.createGrayscaleFilter())
                "Vivid" -> {
                    videoEffects.add(Contrast(0.18f))
                    videoEffects.add(HslAdjustment.Builder().adjustSaturation(28f).build())
                }
                "Warm" -> videoEffects.add(HslAdjustment.Builder().adjustHue(-12f).adjustLightness(3f).build())
                "Cool" -> videoEffects.add(HslAdjustment.Builder().adjustHue(12f).adjustLightness(1f).build())
                "Cinematic" -> {
                    videoEffects.add(Contrast(0.22f))
                    videoEffects.add(HslAdjustment.Builder().adjustSaturation(-18f).build())
                }
                "Vintage" -> {
                    videoEffects.add(Contrast(-0.12f))
                    videoEffects.add(HslAdjustment.Builder().adjustHue(-8f).adjustSaturation(-24f).build())
                }
            }

            if (textLayers.isNotEmpty() || imageOverlayPaths.isNotEmpty()) {
                val overlays = mutableListOf<androidx.media3.effect.TextureOverlay>()
                textLayers.filter { it.isNotBlank() }.forEach { text ->
                    val styled = SpannableString(text)
                    styled.setSpan(AbsoluteSizeSpan(textSizePx.coerceIn(18, 120), true), 0, styled.length, 0)
                    styled.setSpan(ForegroundColorSpan(android.graphics.Color.argb((textOpacity.coerceIn(0f, 1f) * 255f).toInt(), 255, 255, 255)), 0, styled.length, 0)
                    styled.setSpan(StyleSpan(Typeface.BOLD), 0, styled.length, 0)
                    overlays.add(TextOverlay.createStaticTextOverlay(styled))
                }
                imageOverlayPaths.forEach { path ->
                    val imageFile = File(path).canonicalFile
                    require(imageFile.isFile && imageFile.length() > 0L) { "An overlay image is missing" }
                    val bitmap = BitmapFactory.decodeFile(imageFile.absolutePath) ?: error("Could not decode overlay image")
                    val alpha = (imageOverlayOpacity.coerceIn(0f, 1f) * 255f).toInt()
                    val overlayBitmap = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
                    Canvas(overlayBitmap).drawBitmap(
                        bitmap,
                        null,
                        RectF(bitmap.width * 0.2f, bitmap.height * 0.2f, bitmap.width * 0.8f, bitmap.height * 0.8f),
                        Paint(Paint.ANTI_ALIAS_FLAG).apply { this.alpha = alpha }
                    )
                    bitmap.recycle()
                    overlays.add(BitmapOverlay.createStaticBitmapOverlay(overlayBitmap))
                }
                if (overlays.isNotEmpty()) videoEffects.add(OverlayEffect(ImmutableList.copyOf(overlays)))
            }

            EditedMediaItem.Builder(mediaItem)
                .setEffects(Effects(audioProcessors, videoEffects))
                .build()
        }

        val projectDir = File(File(context.filesDir, "projects"), projectId)
        val exportDir = File(projectDir, "exports")
        check(exportDir.mkdirs() || exportDir.isDirectory) { "Could not create project export directory" }
        val renderId = "timeline-${System.currentTimeMillis()}"
        val pending = File(exportDir, ".$renderId.pending.mp4")
        val output = File(exportDir, "$renderId.mp4")
        val intermediateDir = File(context.cacheDir, "motion-${projectId}-${renderId}")
        check(intermediateDir.mkdirs() || intermediateDir.isDirectory) { "Could not create temporary render directory" }

        try {
            // Media3 1.4.1 has a sequence-effects issue: effects on later items may be skipped.
            // Render each edited clip independently, then concatenate the already-processed files.
            val intermediateFiles = editedItems.mapIndexed { index, editedItem ->
                val intermediate = File(intermediateDir, "clip-${index + 1}.mp4")
                runTransform(context, intermediate.absolutePath) { transformer, path ->
                    transformer.start(editedItem, path)
                }
                check(intermediate.isFile && intermediate.length() > 0L) { "Intermediate clip ${index + 1} failed to render" }
                intermediate
            }
            val concatenationItems = intermediateFiles.map { file ->
                EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(file))).build()
            }
            val sequence = EditedMediaItemSequence(concatenationItems.first(), *concatenationItems.drop(1).toTypedArray())
            val composition = Composition.Builder(sequence).build()
            runTransform(context, pending.absolutePath) { transformer, path ->
                transformer.start(composition, path)
            }
            check(pending.isFile && pending.length() > 0L) { "Renderer completed without an MP4" }
            val metadata = probe(pending)
            check(metadata.first > 0L && metadata.second > 0 && metadata.third > 0) { "Exported MP4 failed metadata validation" }
            check(pending.renameTo(output)) { "Could not finalize exported MP4" }
            val hash = sha256(output)
            val manifest = JSONObject()
                .put("schema_version", "motion-local-timeline-render-v1")
                .put("project_id", projectId)
                .put("output_file", output.name)
                .put("duration_ms", metadata.first)
                .put("size_bytes", output.length())
                .put("output_sha256", hash)
                .put("clip_count", clips.size)
                .put("text_layer_count", textLayers.size)
                .put("storage", "app_private_local")
                .put("source_uploaded", false)
            val manifestFile = File(exportDir, "$renderId.json")
            val temp = File(exportDir, ".$renderId.json.tmp")
            temp.writeText(manifest.toString(2), Charsets.UTF_8)
            check(temp.renameTo(manifestFile)) { "Could not save timeline render manifest" }
            return RenderResult(output, metadata.first, output.length(), hash)
        } catch (error: Exception) {
            pending.delete()
            output.delete()
            throw error
        } finally {
            intermediateDir.deleteRecursively()
        }
    }

    private suspend fun runTransform(
        context: Context,
        outputPath: String,
        start: (Transformer, String) -> Unit
    ) {
        suspendCancellableCoroutine<Unit> { continuation ->
            val transformer = Transformer.Builder(context)
                .setVideoMimeType("video/avc")
                .setAudioMimeType("audio/mp4a-latm")
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (continuation.isActive) continuation.resume(Unit)
                    }
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        if (continuation.isActive) continuation.resumeWithException(exportException)
                    }
                }).build()
            continuation.invokeOnCancellation { runCatching { transformer.cancel() } }
            start(transformer, outputPath)
        }
    }

    private fun probe(file: File): Triple<Long, Int, Int> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            Triple(
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L,
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0,
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            )
        } finally { retriever.release() }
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
}
