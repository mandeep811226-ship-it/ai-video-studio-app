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
    private val http: OkHttpClient = OkHttpClient(),
    private val workflowFile: String = "build-reel.yml",
    private val renderBranch: String = "phase-1-motion-renderer"
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val base = "https://api.github.com/repos/$owner/$repo"

    private fun authed(builder: Request.Builder): Request = builder
        .header("Authorization", "Bearer ${patProvider()}")
        .header("Accept", "application/vnd.github+json")
        .header("X-GitHub-Api-Version", "2022-11-28")
        .build()

    suspend fun uploadJobJson(path: String, jobJson: String, message: String) = withContext(Dispatchers.IO) {
        // 1. Fetch existing sha if file exists
        var sha: String? = null
        val getReq = authed(Request.Builder().url("$base/contents/$path?ref=$renderBranch").get())
        http.newCall(getReq).execute().use { resp ->
            if (resp.isSuccessful) {
                val body = resp.body?.string().orEmpty()
                sha = JSONObject(body).optString("sha").takeIf { it.isNotBlank() }
            } else if (resp.code != 404) {
                error("Could not inspect render job: ${resp.code} ${resp.body?.string()}")
            }
        }

        // 2. PUT updated Base64 content
        val b64 = Base64.encodeToString(jobJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val payload = JSONObject().apply {
            put("message", message)
            put("content", b64)
            put("branch", renderBranch)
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
            put("ref", renderBranch)
            put("inputs", JSONObject().put("quality", quality))
        }
        val req = authed(
            Request.Builder()
                .url("$base/actions/workflows/${workflowFile}/dispatches")
                .post(payload.toString().toRequestBody(jsonMedia))
        )
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Dispatch failed: ${resp.code} ${resp.body?.string()}")
        }
    }

    suspend fun waitForLatestRunId(afterEpochMs: Long): Long = withContext(Dispatchers.IO) {
        repeat(20) {
            val req = authed(Request.Builder().url("$base/actions/workflows/${workflowFile}/runs?per_page=5").get())
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val runs = JSONObject(resp.body?.string().orEmpty()).optJSONArray("workflow_runs") ?: JSONArray()
                    for (i in 0 until runs.length()) {
                        val r = runs.getJSONObject(i)
                        val id = r.optLong("id", 0L)
                        val createdAt = r.optString("created_at")
                        val createdAtMs = runCatching {
                            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
                                timeZone = TimeZone.getTimeZone("UTC")
                            }.parse(createdAt.take(19))?.time ?: 0L
                        }.getOrDefault(0L)
                        if (
                            id > 0L &&
                            r.optString("event") == "workflow_dispatch" &&
                            createdAtMs >= afterEpochMs - 1_000L
                        ) {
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
            val artifact = (0 until arr.length())
                .map { arr.getJSONObject(it) }
                .firstOrNull { it.optString("name") == "reel-output" && !it.optBoolean("expired", false) }
                ?: error("No unexpired reel-output artifact found")
            artifact.getLong("id")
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
            while (entry != null) {
                if (!entry.isDirectory && entry.name.endsWith(".mp4")) {
                    outMp4.outputStream().use { zis.copyTo(it) }
                    return
                }
                entry = zis.nextEntry
            }
        }
        error("No MP4 inside artifact zip")
    }
}
