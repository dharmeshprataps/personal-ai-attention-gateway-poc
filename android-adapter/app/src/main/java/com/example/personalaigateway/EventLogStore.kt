package com.example.personalaigateway

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object EventLogStore {
    private const val PREFS = "personal_ai_event_log"
    private const val KEY_EVENTS = "events"
    private const val MAX_EVENTS = 200

    @Synchronized
    fun captured(context: Context, packageName: String, sender: String?, preview: String?): String {
        val id = UUID.randomUUID().toString()
        val entry = JSONObject()
            .put("id", id)
            .put("capturedAt", System.currentTimeMillis())
            .put("packageName", packageName)
            .put("sender", sender?.take(120).orEmpty())
            .put("preview", preview?.take(240).orEmpty())
            .put("status", "CAPTURED")
            .put("action", "PENDING")
        val events = load(context)
        val updated = JSONArray().put(entry)
        for (index in 0 until minOf(events.length(), MAX_EVENTS - 1)) updated.put(events.getJSONObject(index))
        save(context, updated)
        return id
    }

    @Synchronized
    fun attachEventId(context: Context, id: String, eventId: String) {
        update(context, id) { it.put("eventId", eventId).put("status", "WAITING_FOR_DECISION") }
    }

    @Synchronized
    fun completed(context: Context, id: String, action: String, status: String, detail: String? = null) {
        update(context, id) {
            it.put("action", action)
                .put("status", status)
                .put("completedAt", System.currentTimeMillis())
                .apply { if (!detail.isNullOrBlank()) put("detail", detail.take(200)) }
        }
    }

    @Synchronized
    fun correct(context: Context, id: String, action: String) {
        update(context, id) {
            it.put("correctedAction", action)
                .put("feedbackAt", System.currentTimeMillis())
        }
    }

    @Synchronized
    fun learnedAction(context: Context, sender: String?): String? {
        if (sender.isNullOrBlank()) return null
        val normalized = sender.trim().lowercase()
        val counts = mutableMapOf<String, Int>()
        recent(context).filter { it.optString("sender").trim().lowercase() == normalized }.forEach {
            val correction = it.optString("correctedAction")
            if (correction.isNotBlank()) counts[correction] = (counts[correction] ?: 0) + 1
        }
        val best = counts.maxByOrNull { it.value }
        return best?.takeIf { it.value >= 2 }?.key
    }

    @Synchronized
    fun summarySince(context: Context, since: Long): SummaryCounts {
        val events = recent(context).filter { it.optLong("capturedAt") >= since }
        return SummaryCounts(
            deferred = events.count { it.optString("action") == "DEFER" },
            dropped = events.count { it.optString("action") == "DROP" },
            replied = events.count { it.optString("action") == "AUTO_HANDLE" },
            interrupted = events.count { it.optString("action") == "INTERRUPT" }
        )
    }

    @Synchronized
    fun recent(context: Context): List<JSONObject> {
        val events = load(context)
        return (0 until events.length()).map { events.getJSONObject(it) }
    }

    @Synchronized
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_EVENTS).apply()
    }

    private fun update(context: Context, id: String, change: (JSONObject) -> Unit) {
        val events = load(context)
        for (index in 0 until events.length()) {
            val entry = events.getJSONObject(index)
            if (entry.optString("id") == id) {
                change(entry)
                save(context, events)
                return
            }
        }
    }

    private fun load(context: Context): JSONArray {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_EVENTS, null)
        return try { if (raw.isNullOrBlank()) JSONArray() else JSONArray(raw) } catch (_: Exception) { JSONArray() }
    }

    private fun save(context: Context, events: JSONArray) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_EVENTS, events.toString()).apply()
    }
}

data class SummaryCounts(val deferred: Int, val dropped: Int, val replied: Int, val interrupted: Int) {
    val total: Int get() = deferred + dropped + replied + interrupted
}
