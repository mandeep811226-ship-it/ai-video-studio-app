package com.studio.videomaker.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class AiRouter(private val vault: KeyVault, private val logger: EventLogger? = null, http: OkHttpClient = OkHttpClient()) {
    // Bound provider latency so a stalled free-model route cannot leave generation hanging.
    private val http = http.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val supportedVisuals = setOf("sun","plant","leaf","droplet","bubble","co2","oxygen","glucose","chloroplast","arrow","molecule","particle","label","shape","gear","bar_chart","mountain","person","bridge")
    private val supportedMotions = setOf("pop","grow","pulse","rise","float","slide","orbit","breathe","sway","drift","fall","spring")
    private val supportedShapes = setOf("circle","ellipse","rect","rounded_rect","triangle","hexagon","line","diamond")

    suspend fun generateJobJson(topic: String, quality: String = "preview_720p"): String = withContext(Dispatchers.IO) {
        require(topic.isNotBlank()) { "Enter a topic first." }
        require(quality in setOf("preview_720p", "final_1080p")) { "Unsupported export quality." }
        val prompt = """
            You are the AI Director for a deterministic vertical video renderer.
            Create a polished 9:16 explainer about this topic: $topic
            Return ONLY one valid JSON object, no markdown or commentary.
            Exact shape:
            {"job_id":"reel_app","aspect_ratio":"9:16","quality":"$quality","theme":{"accent":"#38BDF8"},
             "scenes":[{"id":1,"duration_sec":5,"title":"short headline","caption":"clear narration sentence",
             "visuals":[{"type":"shape","shape":"circle","x":0.5,"y":0.5,"size":0.1,"color":"#38BDF8","motion":"pop","start":0,"duration":1.2}],
             "callouts":[{"text":"key phrase","start":0.5,"end":2.5,"x":0.5,"y":0.88}]}]}
            Rules:
            - Create 3 to 5 scenes, each 3 to 8 seconds, total 9 to 40 seconds.
            - Every scene needs 1 to 8 visuals and may have 0 to 3 timed callouts.
            - Visual types: sun, plant, leaf, droplet, bubble, co2, oxygen, glucose, chloroplast,
              arrow, molecule, particle, label, shape, gear, bar_chart, mountain, person, bridge.
            - Motions: pop, grow, pulse, rise, float, slide, orbit, breathe, sway, drift, fall, spring.
            - Shape primitives: circle, ellipse, rect, rounded_rect, triangle, hexagon, line, diamond.
            - Use normalized x/y/x2/y2 coordinates from 0 to 1. size 0.025 to 0.5.
            - bar_chart values must contain 1 to 8 non-negative numbers, not all zero.
            - Make visuals depict the actual nouns and actions in the narration. For outdoor, hiking,
              climbing or mountain stories, use a large mountain visual and a clearly visible full-body
              person/hiker; use a bridge visual when a bridge is mentioned. Keep the person in front
              of the mountain at a readable scale and move the person between scenes to show progress.
            - Do not substitute triangles for mountains, circles for people, or generic geometric shapes
              for named real-world objects. Use shape only for genuinely abstract ideas.
            - Each scene should contain 2 to 6 purposeful visuals, with a clear foreground subject,
              supporting environment and action. Vary camera composition and object placement between scenes.
            - Use six-digit hex colors. Do not include image URLs, HTML, scripts, code, asset paths,
              arbitrary component names or executable content.
            - Vary positions, sizes, colors and motion. Use hook, explanation and takeaway.
            - Keep text concise, factual, readable and safe-area friendly.
        """.trimIndent()
        logger?.log("INFO", "AI", "Plan generation started; configured providers: " + listOf("Gemini" to vault.geminiKey, "Groq" to vault.groqKey, "OpenRouter" to vault.openRouterKey).filter { it.second.isNotBlank() }.joinToString { it.first })
        val errors = mutableListOf<String>()
        if (vault.geminiKey.isNotBlank()) runCatching { callGemini(vault.geminiKey, prompt) }
            .onSuccess { return@withContext validateAndNormalize(it, quality) }
            .onFailure { errors += "Gemini: ${it.message}" }
        if (vault.groqKey.isNotBlank()) runCatching {
            callOpenAiCompatible("https://api.groq.com/openai/v1/chat/completions", vault.groqKey, "openai/gpt-oss-120b", prompt)
        }.onSuccess { return@withContext validateAndNormalize(it, quality) }
            .onFailure { errors += "Groq: ${it.message}" }
        if (vault.openRouterKey.isNotBlank()) {
            val startedAt = System.currentTimeMillis()
            logger?.log("INFO", "AI", "OpenRouter request started (model: openrouter/free)")
            runCatching {
                callOpenAiCompatible("https://openrouter.ai/api/v1/chat/completions", vault.openRouterKey, "openrouter/free", prompt)
            }.onSuccess {
                logger?.log("INFO", "AI", "OpenRouter response received in ${System.currentTimeMillis() - startedAt} ms")
                return@withContext validateAndNormalize(it, quality)
            }.onFailure {
                logger?.log("ERROR", "AI", "OpenRouter request failed after ${System.currentTimeMillis() - startedAt} ms: ${it.message}")
                errors += "OpenRouter: ${it.message}"
            }
        }
        logger?.log("ERROR", "AI", "All configured providers failed: ${errors.joinToString(" | ")}")
        error("All AI providers failed validation or generation -> ${errors.joinToString(" | ")}")
    }

    private fun validateAndNormalize(raw: String, quality: String): String {
        val job = JSONObject(cleanJson(raw))
        require(job.optString("job_id") == "reel_app") { "Invalid job_id" }
        require(job.optString("aspect_ratio") == "9:16") { "Invalid aspect ratio" }
        job.put("quality", quality)
        val scenes = job.optJSONArray("scenes") ?: error("No scenes array")
        require(scenes.length() in 2..12) { "AI must return 2–12 scenes" }
        val ids = mutableSetOf<Int>()
        var total = 0.0
        for (i in 0 until scenes.length()) {
            val scene = scenes.optJSONObject(i) ?: error("Scene ${i + 1} is not an object")
            val id = scene.optInt("id", -1)
            require(id > 0 && ids.add(id)) { "Scene IDs must be unique positive integers" }
            val duration = scene.optDouble("duration_sec", -1.0)
            require(duration in 2.5..15.0) { "Scene $id duration must be 2.5–15 seconds" }
            total += duration
            require(scene.optString("title").isNotBlank() && scene.optString("caption").isNotBlank()) { "Scene $id needs title and caption" }
            val visuals = scene.optJSONArray("visuals") ?: error("Scene $id has no visuals")
            require(visuals.length() in 1..24) { "Scene $id needs 1–24 visuals" }
            for (j in 0 until visuals.length()) {
                val visual = visuals.optJSONObject(j) ?: error("Scene $id visual $j is invalid")
                val type = visual.optString("type")
                require(type in supportedVisuals) { "Unsupported visual type: $type" }
                require(visual.optString("motion", "pop") in supportedMotions) { "Unsupported motion" }
                for (key in listOf("x", "y", "x2", "y2")) if (visual.has(key)) {
                    val v = visual.optDouble(key, Double.NaN)
                    require(v.isFinite() && v in 0.0..1.0) { "Visual $key must be 0–1" }
                }
                for (key in listOf("start", "duration", "size")) if (visual.has(key)) {
                    val v = visual.optDouble(key, Double.NaN)
                    require(v.isFinite() && v >= 0.0) { "Visual $key must be a non-negative finite number" }
                    if (key == "duration") require(v > 0.0) { "Visual duration must be positive" }
                    if (key == "size") require(v in 0.025..0.5) { "Visual size is outside supported range" }
                }
                if (type == "shape") require(visual.optString("shape", "circle") in supportedShapes) { "Unsupported shape" }
                if (type == "bar_chart") {
                    val values = visual.optJSONArray("values") ?: error("bar_chart needs values")
                    require(values.length() in 1..8) { "bar_chart needs 1–8 values" }
                    var max = 0.0
                    for (k in 0 until values.length()) {
                        val v = values.optDouble(k, Double.NaN)
                        require(v.isFinite() && v >= 0) { "Invalid bar_chart value" }
                        max = maxOf(max, v)
                    }
                    require(max > 0) { "bar_chart values cannot all be zero" }
                }
            }
            val callouts = scene.optJSONArray("callouts") ?: JSONArray()
            require(callouts.length() <= 12) { "Scene $id has too many callouts" }
            for (j in 0 until callouts.length()) {
                val callout = callouts.optJSONObject(j) ?: error("Scene $id callout $j is invalid")
                require(callout.optString("text").isNotBlank()) { "Scene $id callout needs text" }
                val start = callout.optDouble("start", 0.0)
                val end = callout.optDouble("end", 2.0)
                require(start.isFinite() && end.isFinite() && start >= 0.0 && end > start && start < duration) {
                    "Scene $id callout timing is invalid"
                }
                for (key in listOf("x", "y")) if (callout.has(key)) {
                    val v = callout.optDouble(key, Double.NaN)
                    require(v.isFinite() && v in 0.0..1.0) { "Callout $key must be 0–1" }
                }
            }
        }
        require(total <= 90.0) { "Total duration exceeds 90 seconds" }
        return job.toString(2)
    }

    private fun callGemini(apiKey: String, prompt: String): String {
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
        val req = Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent?key=$apiKey")
            .post(body.toString().toRequestBody(jsonMedia)).build()
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("HTTP ${resp.code}:$raw")
            return JSONObject(raw).optJSONArray("candidates")?.getJSONObject(0)?.getJSONObject("content")
                ?.getJSONArray("parts")?.getJSONObject(0)?.getString("text") ?: error("No Gemini content")
        }
    }

    private fun callOpenAiCompatible(url: String, apiKey: String, model: String, prompt: String): String {
        val body = JSONObject().put("model", model).put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
        val req = Request.Builder().url(url).header("Authorization", "Bearer $apiKey").post(body.toString().toRequestBody(jsonMedia)).build()
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("HTTP ${resp.code}:$raw")
            return JSONObject(raw).optJSONArray("choices")?.getJSONObject(0)?.getJSONObject("message")?.getString("content")
                ?: error("No model content")
        }
    }

    private fun cleanJson(text: String): String {
        val trimmed = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        return if (start >= 0 && end > start) trimmed.substring(start, end + 1) else trimmed
    }
}
