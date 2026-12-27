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
                Create a concise, useful 3-scene 9:16 vertical motion-graphics video plan for topic: "$topic".
                Return ONLY valid JSON (no markdown, no explanation) matching this exact schema:
                {
                  "job_id": "reel_app",
                  "aspect_ratio": "9:16",
                  "quality": "$quality",
                  "mode": "motion",
                  "theme": {
                    "font_color": "white",
                    "accent": "#38BDF8",
                    "bg_color": "#0F172A"
                  },
                  "scenes": [
                    {
                      "id": 1,
                      "duration_sec": 4,
                      "template": "hook_card",
                      "title": "short punchy title",
                      "bullets": [],
                      "narration": "clean spoken text without emojis, markdown or tags",
                      "sfx": "whoosh"
                    },
                    {
                      "id": 2,
                      "duration_sec": 5,
                      "template": "bullet_list",
                      "title": "clear section title",
                      "bullets": ["first useful point", "second useful point"],
                      "narration": "natural spoken explanation of the points",
                      "sfx": "pop"
                    },
                    {
                      "id": 3,
                      "duration_sec": 5,
                      "template": "diagram_card",
                      "title": "short conclusion",
                      "bullets": ["input", "process", "result"],
                      "narration": "explain the relationship clearly",
                      "sfx": "chime"
                    }
                  ]
                }
                Use only hook_card, bullet_list, diagram_card or comparison as template values.
                Use only whoosh, pop, chime or none as sfx values.
                Keep titles and bullets concise, factual and readable on a phone.
                Narration must be plain spoken text. Do not include emoji, markdown, stage directions or XML/HTML tags.
                Do not include image_prompt, image_url, caption or generated image URLs.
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
