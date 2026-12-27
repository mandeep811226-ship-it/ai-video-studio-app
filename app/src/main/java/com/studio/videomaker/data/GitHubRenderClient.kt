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
import java.util.zip.ZipInputStream

class GitHubRenderClient(
    private val owner: String,
    private val repo: String,
    private val patProvider: () -> String,
    private val http: OkHttpClient = OkHttpClient()
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val base = "https://api.github.com/repos/$owner/$repo"
    private val rendererBranch = "phase-5-ai-director-contract"

    private fun authed(builder: Request.Builder): Request = builder
        .header("Authorization", "Bearer ${patProvider()}")
        .header("Accept", "application/vnd.github+json")
        .header("X-GitHub-Api-Version", "2022-11-28")
        .build()

    suspend fun uploadJobJson(path: String, jobJson: String, message: String) = withContext(Dispatchers.IO) {
        // 1. Fetch existing sha if file exists
        var sha: String? = null
        val getReq = authed(Request.Builder().url("$base/contents/$path?ref=$rendererBranch").get())
        http.newCall(getReq).execute().use { resp ->
            if (resp.isSuccessful) {
                val body = resp.body?.string().orEmpty()
                sha = JSONObject(body).optString("sha").takeIf { it.isNotBlank() }
            }
        }

        // 2. PUT updated Base64 content
        val b64 = Base64.encodeToString(jobJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val payload = JSONObject().apply {
            put("message", message)
            put("content", b64)
            put("branch", rendererBranch)
            if (sha != null) put("sha", sha)
        }
        val putReq = authed(
            Request.Builder()
                .url("$base/contents/$path")
                .put(payload.toString().toRequestBody(jsonMedia))
        )
        http.newCall(putReq).execute().use { resp ->
            if (!resp.isSuccessful) error("Upload failed: ${resp.code} ${resp.body?.string()}")
        }
    }

    suspend fun dispatchBuildReel(quality: String = "preview_720p") = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("ref", rendererBranch)
            put("inputs", JSONObject().put("quality", quality))
        }
        val req = authed(
            Request.Builder()
                .url("$base/actions/workflows/build-reel.yml/dispatches")
                .post(payload.toString().toRequestBody(jsonMedia))
        )
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Dispatch failed: ${resp.code} ${resp.body?.string()}")
        }
    }

    suspend fun waitForLatestRunId(afterEpochMs: Long): Long = withContext(Dispatchers.IO) {
        repeat(20) {
            val req = authed(Request.Builder().url("$base/actions/workflows/build-reel.yml/runs?per_page=5").get())
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val runs = JSONObject(resp.body?.string().orEmpty()).optJSONArray("workflow_runs") ?: JSONArray()
                    for (i in 0 until runs.length()) {
                        val r = runs.getJSONObject(i)
                        val id = r.getLong("id")
                        val createdAt = r.optString("created_at")
                        val createdMs = runCatching {
                            java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply {
                                timeZone = java.util.TimeZone.getTimeZone("UTC")
                            }.parse(createdAt)?.time ?: 0L
                        }.getOrDefault(0L)
                        if (id > 0 && r.optString("event") == "workflow_dispatch" && createdMs >= afterEpochMs - 5000L) {
                            return@withContext id
                        }
                    }
                }
            }
            delay(3_000)
        }
        error("Timed out waiting for workflow run")
    }

    suspend fun pollRunConclusion(runId: Long): String = withContext(Dispatchers.IO) {
        repeat(120) { // up to ~10 minutes
            val req = authed(Request.Builder().url("$base/actions/runs/$runId").get())
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val obj = JSONObject(resp.body?.string().orEmpty())
                    if (obj.optString("status") == "completed") {
                        return@withContext obj.optString("conclusion", "unknown")
                    }
                }
            }
            delay(5_000)
        }
        "timeout"
    }

    suspend fun downloadArtifactZip(runId: Long, outZip: File) = withContext(Dispatchers.IO) {
        val listReq = authed(Request.Builder().url("$base/actions/runs/$runId/artifacts").get())
        val artifactId = http.newCall(listReq).execute().use { resp ->
            if (!resp.isSuccessful) error("Artifacts list failed: ${resp.code}")
            val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("artifacts") ?: JSONArray()
            if (arr.length() == 0) error("No artifacts found")
            var selectedId = -1L
            for (i in 0 until arr.length()) {
                val artifact = arr.getJSONObject(i)
                if (artifact.optString("name") == "reel-output" && !artifact.optBoolean("expired", false)) {
                    selectedId = artifact.getLong("id")
                    break
                }
            }
            if (selectedId <= 0L) error("The renderer did not publish a usable reel-output artifact")
            selectedId
        }

        val dlReq = authed(Request.Builder().url("$base/actions/artifacts/$artifactId/zip").get())
        http.newCall(dlReq).execute().use { resp ->
            if (!resp.isSuccessful) error("Artifact download failed: ${resp.code}")
            resp.body!!.byteStream().use { input ->
                outZip.outputStream().use { output -> input.copyTo(output) }
            }
        }
    }

    fun extractMp4(zipFile: File, outMp4: File) {
        ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
            var entry = zis.nextEntry
            var selected: ByteArray? = null
            while (entry != null) {
                if (!entry.isDirectory && entry.name.endsWith(".mp4")) {
                    val bytes = zis.readBytes()
                    if (entry.name == "output/output.mp4" || entry.name.endsWith("/output.mp4")) {
                        selected = bytes
                        break
                    }
                    if (selected == null) selected = bytes
                }
                entry = zis.nextEntry
            }
            val bytes = selected ?: error("No MP4 inside artifact zip")
            require(bytes.size > 1024) { "Downloaded MP4 is unexpectedly small" }
            outMp4.outputStream().use { it.write(bytes) }
        }
    }
}
