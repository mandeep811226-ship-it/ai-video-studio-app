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
                Create a 3-scene 9:16 vertical short video plan for topic: "$topic".
                Return ONLY valid JSON (no markdown, no explanation) matching this exact schema:
                {
                  "job_id": "reel_app",
                  "aspect_ratio": "9:16",
                  "quality": "$quality",
                  "theme": { "font_color": "white", "box_color": "black@0.65" },
                  "scenes": [
                    {
                      "id": 1,
                      "duration_sec": 4,
                      "caption": "short punchy caption",
                      "image_prompt": "vertical 9:16 cinematic photography prompt",
                      "image_url": "",
                      "motion": "zoom_in"
                    }
                  ]
                }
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
