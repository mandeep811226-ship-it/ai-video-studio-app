package com.studio.videomaker.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class AiRouter(
    private val vault: KeyVault,
    private val http: OkHttpClient = OkHttpClient()
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    suspend fun generateJobJson(topic: String, quality: String = "preview_720p"): String =
        withContext(Dispatchers.IO) {
            val prompt = """
                You are the AI Director for a universal short-form visual storytelling engine.
                Create a 3–5 scene, 9:16 vertical video plan for the topic: "$topic".
                Do not assume the topic is biology. First classify its message shape internally:
                mechanism, workflow, evidence/data, transformation, story, comparison, or explanation.
                Choose visual components and actions that make the topic understandable.

                Return ONLY one valid JSON object. No markdown, comments, or prose.
                Required top-level fields:
                {
                  "job_id": "reel_app",
                  "aspect_ratio": "9:16",
                  "quality": "$quality",
                  "mode": "motion",
                  "theme": { "font_color": "white", "accent": "#55C8B2" },
                  "scenes": [
                    {
                      "id": 1,
                      "duration_sec": 5,
                      "template": "hook_card",
                      "title": "short scene title",
                      "narration": "spoken explanation for this scene",
                      "bullets": [],
                      "visuals": [
                        { "type": "shape", "shape": "circle", "x": 0.5, "y": 0.5, "size": 0.1,
                          "start": 0.2, "duration": 1.0, "motion": "grow", "color": "#55C8B2" }
                      ],
                      "callouts": [
                        { "text": "short readable takeaway", "start": 0.5, "end": 4.7, "x": 0.5, "y": 0.9 }
                      ]
                    }
                  ]
                }

                Supported visual types:
                shape, gear, bar_chart, sun, plant, leaf, droplet, bubble, co2, oxygen,
                glucose, chloroplast, arrow, molecule, particle, label.
                Supported shape values: circle, ellipse, rect, rounded_rect, triangle, hexagon, line, diamond.
                Supported motion values: pop, grow, pulse, rise, float, slide, orbit, breathe, sway, drift, fall, spring.

                Director rules:
                - Every scene must contain 1–8 meaningful visual objects and a clear primary action.
                - Prefer visuals that explain the actual topic, not decorative floating particles.
                - Use gears and shapes for mechanical processes; bar_chart for numeric comparisons or trends;
                  use biology-specific components only when the topic is biology.
                - For abstract topics, build a meaningful sequence from generic shapes, labels, arrows and charts.
                - Use normalized x/y coordinates between 0 and 1. Keep important subjects away from the edges.
                - Visual timing and callout timing must fit within duration_sec.
                - Vary shot composition and motion across scenes. Avoid repeating the same visual recipe.
                - Narration must explain what the viewer sees. Do not invent facts, numbers, sources, or product claims.
                - Do not output image_prompt, image_url, arbitrary code, unknown visual types, or unknown motion names.
                - Keep text concise and use simple, factual language.
            """.trimIndent()

            val errors = mutableListOf<String>()

            if (vault.geminiKey.isNotBlank()) {
                runCatching { callGemini(vault.geminiKey, prompt) }
                    .onSuccess { return@withContext validateJobJson(cleanJson(it)) }
                    .onFailure { errors += "Gemini: ${it.message}" }
            }

            if (vault.groqKey.isNotBlank()) {
                runCatching { callOpenAiCompatible("https://api.groq.com/openai/v1/chat/completions", vault.groqKey, "llama-3.3-70b-versatile", prompt) }
                    .onSuccess { return@withContext cleanJson(it) }
                    .onFailure { errors += "Groq: ${it.message}" }
            }

            if (vault.openRouterKey.isNotBlank()) {
                runCatching { callOpenAiCompatible("https://openrouter.ai/api/v1/chat/completions", vault.openRouterKey, "openrouter/free", prompt) }
                    .onSuccess { return@withContext cleanJson(it) }
                    .onFailure { errors += "OpenRouter: ${it.message}" }
            }

            error("All providers failed -> ${errors.joinToString(" | ")}")
        }

    private fun callGemini(apiKey: String, prompt: String): String {
        val body = JSONObject().put(
            "contents",
            JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt))))
        )
        val req = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey")
            .post(body.toString().toRequestBody(jsonMedia))
            .build()
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("HTTP ${resp.code}:$raw")
            val candidates = JSONObject(raw).optJSONArray("candidates") ?: error("No candidates")
            val parts = candidates.getJSONObject(0).getJSONObject("content").getJSONArray("parts")
            return parts.getJSONObject(0).getString("text")
        }
    }

    private fun callOpenAiCompatible(url: String, apiKey: String, model: String, prompt: String): String {
        val body = JSONObject()
            .put("model", model)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .post(body.toString().toRequestBody(jsonMedia))
            .build()
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("HTTP ${resp.code}:$raw")
            val choices = JSONObject(raw).optJSONArray("choices") ?: error("No choices")
            return choices.getJSONObject(0).getJSONObject("message").getString("content")
        }
    }

    private fun validateJobJson(raw: String): String {
        val job = JSONObject(raw)
        val scenes = job.optJSONArray("scenes") ?: error("AI Director output has no scenes array")
        if (scenes.length() !in 3..5) error("AI Director must create 3 to 5 scenes")
        val supportedVisuals = setOf(
            "shape", "gear", "bar_chart", "sun", "plant", "leaf", "droplet", "bubble",
            "co2", "oxygen", "glucose", "chloroplast", "arrow", "molecule", "particle", "label"
        )
        val supportedMotions = setOf(
            "pop", "grow", "pulse", "rise", "float", "slide", "orbit", "breathe",
            "sway", "drift", "fall", "spring"
        )
        val ids = mutableSetOf<Int>()
        for (i in 0 until scenes.length()) {
            val scene = scenes.getJSONObject(i)
            val id = scene.optInt("id", -1)
            if (id < 1 || !ids.add(id)) error("AI Director returned an invalid or duplicate scene id")
            val duration = scene.optDouble("duration_sec", -1.0)
            if (duration !in 2.5..60.0) error("Scene $id duration must be between 2.5 and 60 seconds")
            val visuals = scene.optJSONArray("visuals") ?: error("Scene $id has no visuals array")
            if (visuals.length() !in 1..24) error("Scene $id must contain 1 to 24 visual objects")
            for (j in 0 until visuals.length()) {
                val visual = visuals.getJSONObject(j)
                val type = visual.optString("type").lowercase()
                if (type !in supportedVisuals) error("Scene $id has unsupported visual type: $type")
                val motion = visual.optString("motion", "pop").lowercase()
                if (motion !in supportedMotions) error("Scene $id has unsupported motion: $motion")
                for (key in listOf("x", "y", "x2", "y2")) {
                    if (visual.has(key)) {
                        val value = visual.optDouble(key, Double.NaN)
                        if (value.isNaN() || value !in 0.0..1.0) error("Scene $id has invalid $key coordinate")
                    }
                }
                if (visual.has("start") && (visual.optDouble("start", -1.0) < 0.0 || visual.optDouble("start", -1.0) >= duration)) {
                    error("Scene $id visual start is outside the scene")
                }
            }
            val callouts = scene.optJSONArray("callouts") ?: error("Scene $id has no callouts array")
            if (callouts.length() > 12) error("Scene $id has too many callouts")
            for (j in 0 until callouts.length()) {
                val callout = callouts.getJSONObject(j)
                val start = callout.optDouble("start", 0.0)
                val end = callout.optDouble("end", duration)
                if (callout.optString("text").isBlank() || start < 0 || end <= start || start >= duration) {
                    error("Scene $id has invalid callout timing or text")
                }
            }
        }
        return job.toString()
    }

    private fun cleanJson(text: String): String {
        val trimmed = text.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        return if (start >= 0 && end > start) trimmed.substring(start, end + 1) else trimmed
    }
}
