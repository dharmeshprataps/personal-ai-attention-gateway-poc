package com.example.personalaigateway

import android.content.Context
import java.util.Locale

object PocConfig {
    private const val PREFS = "personal_ai_poc"
    private const val KEY_BASE_URL = "base_url"
    private const val KEY_TOKEN = "token"
    private const val KEY_GATE_MODE = "gate_mode"
    private const val KEY_PRIORITY_PEOPLE = "priority_people"
    private const val KEY_AUTO_REPLY_AT = "auto_reply_at"

    const val BUSY_REPLY = "Hi, I am a little busy right now. If there is anything urgent you want to talk about, respond with Urgent and your request. I will get back to you shortly."
    private const val AUTO_REPLY_COOLDOWN_MS = 30 * 60 * 1000L

    fun baseUrl(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_BASE_URL, "")?.trim()?.trimEnd('/') ?: ""

    fun token(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TOKEN, "")?.trim() ?: ""

    fun gateMode(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_GATE_MODE, false)

    fun priorityPeople(context: Context): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_PRIORITY_PEOPLE, emptySet())
            ?.filter { it.isNotBlank() }
            ?.toSet()
            ?: emptySet()

    fun addPriorityPerson(context: Context, displayName: String) {
        val updated = priorityPeople(context).toMutableSet().apply { add(displayName.trim()) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putStringSet(KEY_PRIORITY_PEOPLE, updated)
            .apply()
    }

    fun removePriorityPerson(context: Context, displayName: String) {
        val updated = priorityPeople(context).toMutableSet().apply { remove(displayName) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putStringSet(KEY_PRIORITY_PEOPLE, updated)
            .apply()
    }

    fun isPrioritySender(context: Context, sender: String?): Boolean {
        val normalizedSender = normalizeName(sender)
        if (normalizedSender.isBlank()) return false
        return priorityPeople(context).any { normalizeName(it) == normalizedSender }
    }

    fun isUrgentReply(text: String?): Boolean =
        text?.contains(Regex("(?i)\\burgent\\b")) == true

    @Synchronized
    fun claimAutoReply(context: Context, sender: String?, now: Long = System.currentTimeMillis()): Boolean {
        val key = normalizeName(sender)
        if (key.isBlank()) return false
        val entries = autoReplyTimes(context).toMutableMap()
        entries.entries.removeIf { now - it.value >= AUTO_REPLY_COOLDOWN_MS }
        if (now - (entries[key] ?: 0L) < AUTO_REPLY_COOLDOWN_MS) {
            saveAutoReplyTimes(context, entries)
            return false
        }
        entries[key] = now
        saveAutoReplyTimes(context, entries)
        return true
    }

    @Synchronized
    fun releaseAutoReplyClaim(context: Context, sender: String?) {
        val key = normalizeName(sender)
        if (key.isBlank()) return
        val entries = autoReplyTimes(context).toMutableMap()
        entries.remove(key)
        saveAutoReplyTimes(context, entries)
    }

    fun save(context: Context, baseUrl: String, token: String, gateMode: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_BASE_URL, baseUrl.trim().trimEnd('/'))
            .putString(KEY_TOKEN, token.trim())
            .putBoolean(KEY_GATE_MODE, gateMode)
            .apply()
    }

    fun isConfigured(context: Context): Boolean = baseUrl(context).startsWith("https://") && token(context).isNotBlank()

    private fun normalizeName(value: String?): String = value.orEmpty()
        .lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()
        .replace(Regex("\\s+"), " ")

    private fun autoReplyTimes(context: Context): Map<String, Long> {
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_AUTO_REPLY_AT, "")
            .orEmpty()
        return stored.lineSequence().mapNotNull { line ->
            val separator = line.lastIndexOf('\t')
            if (separator <= 0) return@mapNotNull null
            val value = line.substring(separator + 1).toLongOrNull() ?: return@mapNotNull null
            line.substring(0, separator) to value
        }.toMap()
    }

    private fun saveAutoReplyTimes(context: Context, entries: Map<String, Long>) {
        val stored = entries.entries.joinToString("\n") { "${it.key}\t${it.value}" }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_AUTO_REPLY_AT, stored)
            .apply()
    }
}
