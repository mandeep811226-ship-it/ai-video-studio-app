package com.studio.videomaker.data
 
import android.content.Context

class KeyVault(context: Context) {
    private val prefs = context.getSharedPreferences("studio_keys", Context.MODE_PRIVATE)

    var githubPat: String
        get() = prefs.getString("github_pat", "") ?: ""
        set(value) = prefs.edit().putString("github_pat", value.trim()).apply()

    var geminiKey: String
        get() = prefs.getString("gemini_key", "") ?: ""
        set(value) = prefs.edit().putString("gemini_key", value.trim()).apply()

    var groqKey: String
        get() = prefs.getString("groq_key", "") ?: ""
        set(value) = prefs.edit().putString("groq_key", value.trim()).apply()

    var openRouterKey: String
        get() = prefs.getString("openrouter_key", "") ?: ""
        set(value) = prefs.edit().putString("openrouter_key", value.trim()).apply()

    var exportTreeUri: String
        get() = prefs.getString("export_tree_uri", "") ?: ""
        set(value) = prefs.edit().putString("export_tree_uri", value).apply()
}
