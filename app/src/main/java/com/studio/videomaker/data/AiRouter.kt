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
                Create a visually rich 4-scene 9:16 educational short video plan for topic: "$topic".
                The renderer supports scene templates: hook_card, bullet_list, diagram_card, comparison.
                It also supports animated vector visual types: sun, plant, leaf, droplet, bubble, co2, oxygen,
                glucose, chloroplast, arrow, molecule, particle, label.
                Return ONLY valid JSON (no markdown, no explanation) matching this schema:
                {
                  "job_id": "reel_app",
                  "aspect_ratio": "9:16",
                  "quality": "$quality",
                  "mode": "motion",
                  "theme": { "font_color": "white", "accent": "#8B7CFF", "bg_color": "#0F172A" },
                  "scenes": [
                    {
                      "id": 1,
                      "duration_sec": 5,
                      "template": "hook_card",
                      "title": "A short, compelling opening hook",
                      "bullets": [],
                      "narration": "Natural spoken narration for this scene.",
                      "visuals": [
                        { "type": "sun", "x": 0.78, "y": 0.24, "size": 0.10, "start": 0.0, "duration": 0.8, "motion": "pulse", "color": "#FFC857" },
                        { "type": "plant", "x": 0.48, "y": 0.84, "size": 0.42, "start": 0.4, "duration": 2.8, "motion": "grow", "color": "#56C271" },
                        { "type": "arrow", "x": 0.70, "y": 0.36, "x2": 0.56, "y2": 0.52, "start": 1.0, "duration": 0.8, "color": "#FFD36E" }
                      ],
                      "callouts": [
                        { "text": "A short on-screen phrase", "start": 0.3, "end": 2.4, "x": 0.5, "y": 0.9 },
                        { "text": "The next phrase appears later", "start": 2.5, "end": 4.9, "x": 0.5, "y": 0.9 }
                      ],
                      "sfx": "whoosh"
                    },
                    {
                      "id": 2,
                      "duration_sec": 5,
                      "template": "bullet_list",
                      "title": "One clear lesson",
                      "bullets": ["Practical point one", "Practical point two", "Practical point three"],
                      "narration": "Explain the practical points naturally.",
                      "visuals": [
                        { "type": "molecule", "x": 0.25, "y": 0.52, "size": 0.07, "start": 0.2, "duration": 1.1, "motion": "orbit", "label": "CO2" },
                        { "type": "particle", "x": 0.72, "y": 0.43, "size": 0.02, "start": 1.1, "duration": 1.2, "motion": "float", "color": "#9AD8FF" }
                      ],
                      "callouts": [
                        { "text": "One phrase at a time", "start": 0.5, "end": 4.8, "x": 0.5, "y": 0.9 }
                      ],
                      "sfx": "pop"
                    },
                    {
                      "id": 3,
                      "duration_sec": 5,
                      "template": "diagram_card",
                      "title": "A simple process",
                      "bullets": ["Step one", "Step two", "Step three"],
                      "narration": "Explain the process in plain language.",
                      "visuals": [
                        { "type": "chloroplast", "x": 0.5, "y": 0.5, "size": 0.2, "start": 0.2, "duration": 1.2 },
                        { "type": "arrow", "x": 0.28, "y": 0.5, "x2": 0.42, "y2": 0.5, "start": 1.2, "duration": 0.7 },
                        { "type": "glucose", "x": 0.72, "y": 0.45, "size": 0.08, "start": 2.0, "duration": 0.8 }
                      ],
                      "callouts": [
                        { "text": "Show the cause, then the result", "start": 0.5, "end": 4.8, "x": 0.5, "y": 0.9 }
                      ],
                      "sfx": "chime"
                    },
                    {
                      "id": 4,
                      "duration_sec": 5,
                      "template": "comparison",
                      "title": "The takeaway",
                      "bullets": ["Key outcome one", "Key outcome two"],
                      "narration": "Finish with a useful takeaway.",
                      "visuals": [
                        { "type": "oxygen", "x": 0.72, "y": 0.72, "size": 0.07, "start": 0.6, "duration": 2.1, "motion": "rise", "color": "#9AD8FF" },
                        { "type": "oxygen", "x": 0.84, "y": 0.78, "size": 0.05, "start": 1.0, "duration": 2.0, "motion": "rise", "color": "#9AD8FF" }
                      ],
                      "callouts": [
                        { "text": "A memorable final takeaway", "start": 0.5, "end": 4.9, "x": 0.5, "y": 0.9 }
                      ],
                      "sfx": "pop"
                    }
                  ]
                }
                Requirements:
                - Create 3–7 purposeful visual objects per scene; object positions x/y and x2/y2 are normalized 0.0–1.0.
                - Each visual uses a supported type, an appearance time start in seconds, an entrance duration in seconds, and an appropriate motion: pop, grow, pulse, rise, float, slide or orbit.
                - Match objects to the actual topic. For photosynthesis show sunlight, a growing plant with leaves, water travelling from roots, CO2 entering the leaf, chloroplast activity, glucose forming and oxygen bubbles leaving. Do not use unrelated decorative objects.
                - Use 2–4 short callouts per scene. Reveal them sequentially with start/end times; keep them in the lower safe area and never show all captions at once.
                - Keep scene titles concise. Use bullets as supporting information, not as the whole visual. Avoid slide-deck layouts.
                - Write accurate narration for every scene. Keep the base duration around 5 seconds; the renderer extends it to fit speech.
                - Use only supported fields/types. No external image URLs, unsupported animation names, emojis or fabricated statistics.
            """.trimIndent()

            val errors = mutableListOf<String>()

            if (vault.geminiKey.isNotBlank()) {
                runCatching { callGemini(vault.geminiKey, prompt) }
                    .onSuccess { return@withContext cleanJson(it) }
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
