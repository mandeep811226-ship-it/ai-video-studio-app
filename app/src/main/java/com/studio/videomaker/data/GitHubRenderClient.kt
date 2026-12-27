package com.studio.videomaker.data

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipInputStream

class GitHubRenderClient(
    private val owner: String,
    private val repo: String,
    private val patProvider: () -> String,
    private val rendererRef: String = "phase-1-motion-renderer",
    private val http: OkHttpClient = OkHttpClient()
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val base = "https://api.github.com/repos/$owner/$repo"

    private fun authed(builder: Request.Builder): Request {
        val token = patProvider().trim()
        require(token.isNotBlank()) { "Add a GitHub token in Settings before rendering." }
        return builder
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .build()
    }

    suspend fun uploadJobJson(path: String, jobJson: String, message: String) = withContext(Dispatchers.IO) {
        var sha: String? = null
        val getReq = authed(Request.Builder().url("$base/contents/$path?ref=$rendererRef").get())
        http.newCall(getReq).execute().use { resp ->
            if (resp.isSuccessful) {
                sha = JSONObject(resp.body?.string().orEmpty()).optString("sha").takeIf { it.isNotBlank() }
            } else if (resp.code != 404) {
                error("Could not check existing job file: HTTP ${resp.code}")
            }
        }

        val b64 = Base64.encodeToString(jobJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val payload = JSONObject().apply {
            put("message", message)
            put("content", b64)
            put("branch", rendererRef)
            if (sha != null) put("sha", sha)
        }
        val putReq = authed(
            Request.Builder().url("$base/contents/$path")
                .put(payload.toString().toRequestBody(jsonMedia))
        )
        http.newCall(putReq).execute().use { resp ->
            if (!resp.isSuccessful) error("Job upload failed: HTTP ${resp.code} ${resp.body?.string().orEmpty()}")
        }
    }

    suspend fun dispatchBuildReel(quality: String = "preview_720p") = withContext(Dispatchers.IO) {
        require(quality == "preview_720p") { "Only 720p preview rendering is enabled in this app build." }
        val payload = JSONObject().apply {
            put("ref", rendererRef)
            put("inputs", JSONObject().put("quality", quality))
        }
        val req = authed(
            Request.Builder().url("$base/actions/workflows/build-reel.yml/dispatches")
                .post(payload.toString().toRequestBody(jsonMedia))
        )
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Workflow dispatch failed: HTTP ${resp.code} ${resp.body?.string().orEmpty()}")
        }
    }

    suspend fun waitForLatestRunId(afterEpochMs: Long): Long = withContext(Dispatchers.IO) {
        val formatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        repeat(30) {
            val req = authed(Request.Builder().url("$base/actions/workflows/build-reel.yml/runs?event=workflow_dispatch&per_page=10").get())
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Could not find render run: HTTP ${resp.code}")
                val runs = JSONObject(resp.body?.string().orEmpty()).optJSONArray("workflow_runs") ?: JSONArray()
                for (i in 0 until runs.length()) {
                    val run = runs.getJSONObject(i)
                    val createdAt = run.optString("created_at")
                    val createdMs = runCatching { formatter.parse(createdAt)?.time ?: 0L }.getOrDefault(0L)
                    if (run.optString("event") == "workflow_dispatch" &&
                        run.optString("head_branch") == rendererRef &&
                        createdMs >= afterEpochMs - 10_000L
                    ) {
                        return@withContext run.getLong("id")
                    }
                }
            }
            delay(2_000)
        }
        error("Timed out waiting for the render run on $rendererRef")
    }

    suspend fun pollRunConclusion(runId: Long): String = withContext(Dispatchers.IO) {
        repeat(120) {
            val req = authed(Request.Builder().url("$base/actions/runs/$runId").get())
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Could not check render status: HTTP ${resp.code}")
                val obj = JSONObject(resp.body?.string().orEmpty())
                if (obj.optString("status") == "completed") {
                    return@withContext obj.optString("conclusion", "unknown")
                }
            }
            delay(5_000)
        }
        "timeout"
    }

    suspend fun downloadArtifactZip(runId: Long, outZip: File) = withContext(Dispatchers.IO) {
        val listReq = authed(Request.Builder().url("$base/actions/runs/$runId/artifacts").get())
        val artifactId = http.newCall(listReq).execute().use { resp ->
            if (!resp.isSuccessful) error("Artifact listing failed: HTTP ${resp.code}")
            val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("artifacts") ?: JSONArray()
            if (arr.length() == 0) error("The render completed but no artifact was uploaded.")
            arr.getJSONObject(0).getLong("id")
        }

        val dlReq = authed(Request.Builder().url("$base/actions/artifacts/$artifactId/zip").get())
        http.newCall(dlReq).execute().use { resp ->
            if (!resp.isSuccessful) error("Artifact download failed: HTTP ${resp.code}")
            resp.body?.byteStream()?.use { input ->
                outZip.outputStream().use { output -> input.copyTo(output) }
            } ?: error("Artifact download returned an empty response.")
        }
    }

    fun extractMp4(zipFile: File, outMp4: File) {
        ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && entry.name.endsWith(".mp4", ignoreCase = true)) {
                    outMp4.outputStream().use { zis.copyTo(it) }
                    require(outMp4.length() > 0L) { "Downloaded MP4 is empty." }
                    return
                }
                entry = zis.nextEntry
            }
        }
        error("No MP4 inside render artifact.")
    }
}
