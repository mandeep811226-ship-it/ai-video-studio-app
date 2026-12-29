package com.studio.videomaker.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.max

/**
 * Builds the edit-plan-v1 representation for a locally stored source video.
 * The URI is an app-private device path. This plan must only be executed by a
 * local renderer; it must never be sent to the GitHub-hosted renderer.
 */
object EditPlanBuilder {
    fun buildSingleSourceVideoPlan(
        project: LocalProject,
        media: LocalMediaRecord,
        profileWidth: Int = 720,
        profileHeight: Int = 1280,
        fps: Int = 30
    ): JSONObject {
        require(project.projectId == media.projectId) { "Media belongs to a different project" }
        require(media.mediaId.isNotBlank()) { "Media ID is missing" }
        require(media.sha256.matches(Regex("^[a-fA-F0-9]{64}$"))) { "Media SHA-256 is invalid" }
        require(media.localPath.isNotBlank()) { "Local media path is missing" }
        val sourceFile = File(media.localPath).canonicalFile
        val mediaDirectory = sourceFile.parentFile
        require(sourceFile.isFile && sourceFile.length() == media.sizeBytes) {
            "Local source video is missing or its size has changed"
        }
        require(
            mediaDirectory?.name == "media" &&
                mediaDirectory.parentFile?.name == project.projectId
        ) { "Source video is outside this project's local media directory" }
        val digest = MessageDigest.getInstance("SHA-256")
        sourceFile.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
        require(actualSha256.equals(media.sha256, ignoreCase = true)) {
            "Local source video failed SHA-256 integrity verification"
        }
        require(media.durationMs != null && media.durationMs > 0L) {
            "A valid video duration is required to create an edit plan"
        }
        require(profileWidth > 0 && profileHeight > 0) { "Output dimensions must be positive" }
        require(fps in setOf(24, 25, 30, 50, 60)) { "Unsupported frame rate" }

        val durationSec = media.durationMs / 1000.0
        require(durationSec > 0.0) { "Video duration is too short" }
        val aspectRatio = when {
            profileWidth * 9 == profileHeight * 16 -> "9:16"
            profileWidth * 16 == profileHeight * 9 -> "16:9"
            profileWidth == profileHeight -> "1:1"
            profileWidth * 4 == profileHeight * 5 -> "4:5"
            else -> error("Output dimensions do not match a supported aspect ratio")
        }
        val width = max(1, media.width ?: profileWidth)
        val height = max(1, media.height ?: profileHeight)

        val source = JSONObject()
            .put("media_id", media.mediaId)
            .put("kind", "video")
            .put("uri", media.localPath)
            .put("sha256", media.sha256.lowercase())
            .put("duration_sec", durationSec)
            .put("width", width)
            .put("height", height)
            .put("mime_type", media.mimeType)

        val clip = JSONObject()
            .put("clip_id", "clip-${UUID.randomUUID()}")
            .put("kind", "source_media")
            .put("media_id", media.mediaId)
            .put("timeline_start_sec", 0.0)
            .put("source_in_sec", 0.0)
            .put("source_out_sec", durationSec)
            .put("duration_sec", durationSec)
            .put("speed", 1.0)
            .put("volume", 1.0)
            .put("muted", false)
            .put("fit", "cover")

        val track = JSONObject()
            .put("track_id", "video-main")
            .put("kind", "video")
            .put("clips", JSONArray().put(clip))

        return JSONObject()
            .put("schema_version", "edit-plan-v1")
            .put("project_id", project.projectId)
            .put(
                "profile",
                JSONObject()
                    .put("width", profileWidth)
                    .put("height", profileHeight)
                    .put("fps", fps)
                    .put("aspect_ratio", aspectRatio)
            )
            .put("source_media", JSONArray().put(source))
            .put("tracks", JSONArray().put(track))
            .put("transitions", JSONArray())
            .put("captions", JSONArray())
            .put(
                "audio",
                JSONObject()
                    .put("music", JSONArray())
                    .put("voiceover", JSONArray())
                    .put("master_gain", 1.0)
                    .put("duck_music_under_voice", true)
            )
            .put(
                "metadata",
                JSONObject()
                    .put("created_by", "motion-android")
                    .put("intent", "local-source-video-edit")
                    .put(
                        "warnings",
                        JSONArray().put("Local device path: execute only with a local renderer; do not upload this plan to a remote renderer.")
                    )
                    .put(
                        "extensions",
                        JSONObject().put(
                            "motion_local",
                            JSONObject()
                                .put("storage", "app_private_local")
                                .put("project_id", project.projectId)
                                .put("media_id", media.mediaId)
                        )
                    )
            )
    }
}
