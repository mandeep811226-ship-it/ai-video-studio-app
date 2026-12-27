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
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipInputStream

data class RenderRequest(
    val requestId: String,
    val branch: String,
    val jobPath: String,
    val payloadSha256: String
)

class GitHubRenderClient(
    private val owner: String,
    private val repo: String,
    private val patProvider: () -> String,
    private val http: OkHttpClient = OkHttpClient()
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val base = "https://api.github.com/repos/$owner/$repo"
    private val rendererBranch = "main"

    private fun authed(builder: Request.Builder): Request = builder
        .header("Authorization", "Bearer ${patProvider()}")
        .header("Accept", "application/vnd.github+json")
        .header("X-GitHub-Api-Version", "2026-03-10")
        .build()

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }

    /**
     * Creates a request-specific branch from the current main head and writes
     * an immutable payload. The branch is intentionally retained on failure
     * so the exact request can be diagnosed or retried.
     */
    suspend fun createRenderRequest(jobJson: String, quality: String): RenderRequest = withContext(Dispatchers.IO) {
        require(quality == "preview_720p" || quality == "final_1080p") { "Unsupported render quality" }
        val requestId = UUID.randomUUID().toString()
        val branch = "render-request-$requestId"
        val jobPath = "jobs/requests/$requestId.json"
        val job = JSONObject(jobJson).put("request_id", requestId).put("quality", quality)
        val bytes = job.toString(2).toByteArray(Charsets.UTF_8)
        val digest = sha256(bytes)

        val mainRefReq = authed(Request.Builder().url("$base/git/ref/heads/$rendererBranch").get())
        val mainSha = http.newCall(mainRefReq).execute().use { resp ->
            if (!resp.isSuccessful) error("Could not read renderer main ref: HTTP ${resp.code}")
            JSONObject(resp.body?.string().orEmpty()).getJSONObject("object").getString("sha")
        }

        val createRefBody = JSONObject()
            .put("ref", "refs/heads/$branch")
            .put("sha", mainSha)
        val createRefReq = authed(Request.Builder().url("$base/git/refs")
            .post(createRefBody.toString().toRequestBody(jsonMedia)))
        http.newCall(createRefReq).execute().use { resp ->
            if (!resp.isSuccessful) error("Could not create immutable render branch: HTTP ${resp.code} ${resp.body?.string()}")
        }

        try {
            val putBody = JSONObject()
                .put("message", "MOTION render request $requestId")
                .put("content", Base64.encodeToString(bytes, Base64.NO_WRAP))
                .put("branch", branch)
            val putReq = authed(Request.Builder().url("$base/contents/$jobPath")
                .put(putBody.toString().toRequestBody(jsonMedia)))
            http.newCall(putReq).execute().use { resp ->
                if (!resp.isSuccessful) error("Request payload upload failed: HTTP ${resp.code} ${resp.body?.string()}")
            }
        } catch (e: Exception) {
            // Best-effort rollback; preserve the original upload error.
            runCatching { deleteRequestBranch(branch) }
            throw e
        }
        RenderRequest(requestId, branch, jobPath, digest)
    }

    suspend fun dispatchBuildReel(request: RenderRequest, quality: String): Long = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("ref", request.branch)
            put("inputs", JSONObject()
                .put("quality", quality)
                .put("request_id", request.requestId)
                .put("job_path", request.jobPath)
                .put("payload_sha256", request.payloadSha256))
        }
        val req = authed(Request.Builder()
            .url("$base/actions/workflows/build-reel.yml/dispatches?return_run_details=true")
            .post(payload.toString().toRequestBody(jsonMedia)))
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Dispatch failed: HTTP ${resp.code} ${resp.body?.string()}")
            val runId = JSONObject(resp.body?.string().orEmpty()).optLong("workflow_run_id", 0L)
            if (runId <= 0L) error("GitHub accepted dispatch but did not return workflow_run_id; refusing ambiguous run matching")
            runId
        }
    }

    suspend fun pollRunConclusion(runId: Long): String = withContext(Dispatchers.IO) {
        repeat(120) {
            val req = authed(Request.Builder().url("$base/actions/runs/$runId").get())
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Run status lookup failed: HTTP ${resp.code}")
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
            if (!resp.isSuccessful) error("Artifacts list failed: ${resp.code}")
            val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("artifacts") ?: JSONArray()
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

    /** Verify the manifest identity before writing the MP4 to an exportable path. */
    fun extractAndVerifyMp4(zipFile: File, outMp4: File, request: RenderRequest, expectedRunId: Long) {
        ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
            var entry = zis.nextEntry
            var mp4Bytes: ByteArray? = null
            var manifest: JSONObject? = null
            while (entry != null) {
                if (!entry.isDirectory) {
                    when {
                        entry.name == "output/manifest.json" -> manifest = JSONObject(String(zis.readBytes(), Charsets.UTF_8))
                        entry.name == "output/output.mp4" || entry.name.endsWith("/output.mp4") -> mp4Bytes = zis.readBytes()
                    }
                }
                entry = zis.nextEntry
            }
            val verifiedManifest = manifest ?: error("Artifact is missing output/manifest.json")
            require(verifiedManifest.optString("request_id") == request.requestId) {
                "Artifact request_id mismatch; refusing to export another request's video"
            }
            require(verifiedManifest.optString("payload_sha256") == request.payloadSha256) {
                "Artifact payload digest mismatch; refusing to export unverified video"
            }
            require(verifiedManifest.optString("workflow_run_id") == expectedRunId.toString()) {
                "Artifact workflow_run_id mismatch; refusing to export an artifact from another run"
            }
            val bytes = mp4Bytes ?: error("No expected output/output.mp4 inside artifact zip")
            require(bytes.size > 1024) { "Downloaded MP4 is unexpectedly small" }
            outMp4.outputStream().use { it.write(bytes) }
        }
    }

    suspend fun deleteRequestBranch(branch: String) = withContext(Dispatchers.IO) {
        require(branch.startsWith("render-request-")) { "Refusing to delete a non-request branch" }
        val req = authed(Request.Builder().url("$base/git/refs/heads/$branch").delete())
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful && resp.code != 404) error("Request branch cleanup failed: HTTP ${resp.code}")
        }
    }
}
