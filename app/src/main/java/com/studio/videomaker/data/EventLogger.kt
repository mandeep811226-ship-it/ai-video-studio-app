package com.studio.videomaker.data

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class EventLogger(context: Context) {
    private val prefs = context.getSharedPreferences("studio_diagnostics", Context.MODE_PRIVATE)
    @Synchronized fun log(level: String, area: String, message: String) {
        val safe = message.replace(Regex("(?i)(Bearer\\s+)[A-Za-z0-9._-]+")) { it.groupValues[1] + "[REDACTED]" }
            .replace(Regex("(?i)(api[_-]?key|token|authorization)(\\s*[:=]\\s*)[^\\s,;]+")) {
                it.groupValues[1] + it.groupValues[2] + "[REDACTED]"
            }
            .take(1200)
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        val old = prefs.getString("events", "").orEmpty().lines().filter { it.isNotBlank() }
        val next = (old + "$stamp | ${level.uppercase(Locale.US)} | $area | $safe").takeLast(500)
        prefs.edit().putString("events", next.joinToString("\n")).apply()
    }
    fun all(): String = prefs.getString("events", "").orEmpty().ifBlank { "No diagnostic events recorded yet." }
    fun clear() { prefs.edit().remove("events").apply() }
}
