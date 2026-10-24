package com.example.personalaigateway

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

object PocConfig {
    private const val PREFS = "personal_ai_poc"
    private const val KEY_BASE_URL = "base_url"
    private const val KEY_TOKEN = "token"
    private const val KEY_INSTAGRAM_QUEUE_URL = "instagram_queue_url"
    private const val KEY_GATE_MODE = "gate_mode"
    private const val KEY_PRIORITY_PEOPLE = "priority_people"
    private const val KEY_PERSON_POLICIES = "person_policies"
    private const val KEY_AUTO_REPLY_AT = "auto_reply_at"
    private const val KEY_MODE = "attention_mode"
    private const val KEY_AUTO_REPLY_ENABLED = "auto_reply_enabled"
    private const val KEY_CALENDAR_AWARE = "calendar_aware"
    private const val KEY_QUIET_ENABLED = "quiet_enabled"
    private const val KEY_QUIET_START = "quiet_start"
    private const val KEY_QUIET_END = "quiet_end"
    private const val KEY_GROUP_RULE = "group_rule"
    private const val KEY_SUMMARY_TIME = "summary_time"
    private const val KEY_APP_RULE_PREFIX = "app_rule_"
    private const val KEY_REPLY_PREFIX = "reply_"

    private const val AUTO_REPLY_COOLDOWN_MS = 30 * 60 * 1000L
    const val REPEAT_WINDOW_MS = 5 * 60 * 1000L
    const val REPEAT_THRESHOLD = 3
    const val DEFAULT_BUSY_REPLY = "Hi, I am a little busy right now. If there is anything urgent you want to talk about, respond with Urgent and your request. I will get back to you shortly."

    val supportedApps = linkedMapOf(
        "com.whatsapp" to "WhatsApp",
        "com.whatsapp.w4b" to "WhatsApp Business",
        "org.telegram.messenger" to "Telegram",
        "com.google.android.apps.messaging" to "Google Messages",
        "com.samsung.android.messaging" to "Samsung Messages",
        "com.Slack" to "Slack",
        "com.google.android.gm" to "Gmail"
    )

    fun baseUrl(context: Context) = prefs(context).getString(KEY_BASE_URL, "")?.trim()?.trimEnd('/') ?: ""
    fun token(context: Context) = prefs(context).getString(KEY_TOKEN, "")?.trim() ?: ""
    fun instagramQueueUrl(context: Context) = prefs(context).getString(KEY_INSTAGRAM_QUEUE_URL, "")?.trim() ?: ""
    fun saveInstagramQueueUrl(context: Context, value: String) = prefs(context).edit()
        .putString(KEY_INSTAGRAM_QUEUE_URL, value.trim()).apply()
    fun gateMode(context: Context) = prefs(context).getBoolean(KEY_GATE_MODE, false)
    fun mode(context: Context) = AttentionMode.from(prefs(context).getString(KEY_MODE, AttentionMode.BUSY.name))
    fun autoReplyEnabled(context: Context) = prefs(context).getBoolean(KEY_AUTO_REPLY_ENABLED, true)
    fun calendarAware(context: Context) = prefs(context).getBoolean(KEY_CALENDAR_AWARE, false)
    fun quietEnabled(context: Context) = prefs(context).getBoolean(KEY_QUIET_ENABLED, true)
    fun quietStart(context: Context) = prefs(context).getString(KEY_QUIET_START, "22:00") ?: "22:00"
    fun quietEnd(context: Context) = prefs(context).getString(KEY_QUIET_END, "07:00") ?: "07:00"
    fun summaryTime(context: Context) = prefs(context).getString(KEY_SUMMARY_TIME, "19:00") ?: "19:00"
    fun groupRule(context: Context) = RoutingRule.from(prefs(context).getString(KEY_GROUP_RULE, RoutingRule.DEFER.name))
    fun appRule(context: Context, packageName: String) = RoutingRule.from(prefs(context).getString(KEY_APP_RULE_PREFIX + packageName, RoutingRule.ASK_URGENCY.name))

    fun replyFor(context: Context, mode: AttentionMode = effectiveMode(context)): String {
        val fallback = when (mode) {
            AttentionMode.AVAILABLE -> "Hi, I saw your message and will get back to you shortly. If it is urgent, reply with Urgent and your request."
            AttentionMode.BUSY -> DEFAULT_BUSY_REPLY
            AttentionMode.MEETING -> "Hi, I am in a meeting right now. If this is urgent, respond with Urgent and your request. I will get back to you shortly."
            AttentionMode.SLEEPING -> "Hi, I am unavailable right now. If this is urgent, respond with Urgent and your request. I will get back to you as soon as I can."
            AttentionMode.DRIVING -> "Hi, I am driving and cannot respond safely right now. If this is urgent, respond with Urgent and your request. I will get back to you shortly."
        }
        return prefs(context).getString(KEY_REPLY_PREFIX + mode.name, fallback)?.trim()?.take(500).orEmpty().ifBlank { fallback }
    }

    fun save(
        context: Context,
        baseUrl: String,
        token: String,
        gateMode: Boolean,
        mode: AttentionMode = mode(context),
        autoReplyEnabled: Boolean = autoReplyEnabled(context),
        calendarAware: Boolean = calendarAware(context),
        quietEnabled: Boolean = quietEnabled(context),
        quietStart: String = quietStart(context),
        quietEnd: String = quietEnd(context),
        summaryTime: String = summaryTime(context),
        groupRule: RoutingRule = groupRule(context),
        modeReply: String = replyFor(context, mode),
        appRules: Map<String, RoutingRule> = emptyMap()
    ) {
        val edit = prefs(context).edit()
            .putString(KEY_BASE_URL, baseUrl.trim().trimEnd('/'))
            .putString(KEY_TOKEN, token.trim()).putBoolean(KEY_GATE_MODE, gateMode)
            .putString(KEY_MODE, mode.name).putBoolean(KEY_AUTO_REPLY_ENABLED, autoReplyEnabled)
            .putBoolean(KEY_CALENDAR_AWARE, calendarAware).putBoolean(KEY_QUIET_ENABLED, quietEnabled)
            .putString(KEY_QUIET_START, normalizedTime(quietStart, "22:00"))
            .putString(KEY_QUIET_END, normalizedTime(quietEnd, "07:00"))
            .putString(KEY_SUMMARY_TIME, normalizedTime(summaryTime, "19:00"))
            .putString(KEY_GROUP_RULE, groupRule.name)
            .putString(KEY_REPLY_PREFIX + mode.name, modeReply.trim().take(500))
        appRules.forEach { (packageName, rule) -> edit.putString(KEY_APP_RULE_PREFIX + packageName, rule.name) }
        edit.apply()
    }

    fun personPolicies(context: Context): List<PersonPolicy> {
        val raw = prefs(context).getString(KEY_PERSON_POLICIES, null)
        val parsed = try {
            val array = if (raw.isNullOrBlank()) JSONArray() else JSONArray(raw)
            (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                PersonPolicy(item.optString("name"), item.optString("phone"), RoutingRule.from(item.optString("rule")))
            }.filter { it.name.isNotBlank() }
        } catch (_: Exception) { emptyList() }
        if (parsed.isNotEmpty()) return parsed
        val legacy = prefs(context).getStringSet(KEY_PRIORITY_PEOPLE, emptySet()).orEmpty()
            .filter { it.isNotBlank() }.map { PersonPolicy(it) }
        if (legacy.isNotEmpty()) savePersonPolicies(context, legacy)
        return legacy
    }

    fun upsertPerson(context: Context, policy: PersonPolicy) {
        val target = normalizeName(policy.name)
        val updated = personPolicies(context).filterNot { normalizeName(it.name) == target }.toMutableList()
        updated += policy.copy(name = policy.name.trim(), phone = policy.phone.trim())
        savePersonPolicies(context, updated)
    }

    fun removePerson(context: Context, name: String) = savePersonPolicies(
        context, personPolicies(context).filterNot { normalizeName(it.name) == normalizeName(name) }
    )

    fun personPolicy(context: Context, sender: String?): PersonPolicy? {
        val target = normalizeName(sender)
        if (target.isBlank()) return null
        return personPolicies(context).firstOrNull { normalizeName(it.name) == target }
    }

    fun isUrgentReply(text: String?) = text?.contains(Regex("(?i)\\burgent\\b")) == true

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
        saveAutoReplyTimes(context, autoReplyTimes(context).toMutableMap().apply { remove(key) })
    }

    fun effectiveMode(context: Context, now: Long = System.currentTimeMillis()): AttentionMode {
        if (quietEnabled(context) && timeInside(now, quietStart(context), quietEnd(context))) return AttentionMode.SLEEPING
        if (calendarAware(context) && hasActiveBusyCalendarEvent(context, now)) return AttentionMode.MEETING
        return mode(context)
    }

    fun isConfigured(context: Context) = baseUrl(context).startsWith("https://") && token(context).isNotBlank()

    private fun hasActiveBusyCalendarEvent(context: Context, now: Long): Boolean {
        if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return false
        return try {
            val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
                .appendPath((now - 60_000).toString()).appendPath((now + 60_000).toString()).build()
            context.contentResolver.query(uri, arrayOf(CalendarContract.Instances.AVAILABILITY),
                "${CalendarContract.Instances.BEGIN}<=? AND ${CalendarContract.Instances.END}>?",
                arrayOf(now.toString(), now.toString()), null
            )?.use { cursor ->
                var busy = false
                while (cursor.moveToNext()) if (cursor.getInt(0) != CalendarContract.Events.AVAILABILITY_FREE) busy = true
                busy
            } == true
        } catch (_: Exception) { false }
    }

    private fun timeInside(now: Long, start: String, end: String): Boolean {
        val calendar = Calendar.getInstance().apply { timeInMillis = now }
        val minute = calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE)
        val startMinute = minutes(start) ?: return false
        val endMinute = minutes(end) ?: return false
        return if (startMinute <= endMinute) minute in startMinute until endMinute else minute >= startMinute || minute < endMinute
    }

    private fun normalizedTime(value: String, fallback: String): String {
        val parsed = minutes(value) ?: return fallback
        return "%02d:%02d".format(Locale.ROOT, parsed / 60, parsed % 60)
    }

    private fun minutes(value: String): Int? {
        val parts = value.trim().split(':')
        if (parts.size != 2) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null
        return if (hour in 0..23 && minute in 0..59) hour * 60 + minute else null
    }

    private fun normalizeName(value: String?) = value.orEmpty().lowercase(Locale.ROOT)
        .replace(Regex("\\s*\\(\\d+\\s+messages?\\)\\s*$", RegexOption.IGNORE_CASE), "")
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().replace(Regex("\\s+"), " ")

    private fun savePersonPolicies(context: Context, policies: List<PersonPolicy>) {
        val array = JSONArray()
        policies.sortedBy { it.name.lowercase(Locale.ROOT) }.forEach {
            array.put(JSONObject().put("name", it.name).put("phone", it.phone).put("rule", it.rule.name))
        }
        prefs(context).edit().putString(KEY_PERSON_POLICIES, array.toString()).apply()
    }

    private fun autoReplyTimes(context: Context): Map<String, Long> =
        prefs(context).getString(KEY_AUTO_REPLY_AT, "").orEmpty().lineSequence().mapNotNull { line ->
            val separator = line.lastIndexOf('\t')
            if (separator <= 0) return@mapNotNull null
            val value = line.substring(separator + 1).toLongOrNull() ?: return@mapNotNull null
            line.substring(0, separator) to value
        }.toMap()

    private fun saveAutoReplyTimes(context: Context, entries: Map<String, Long>) {
        prefs(context).edit().putString(KEY_AUTO_REPLY_AT, entries.entries.joinToString("\n") { "${it.key}\t${it.value}" }).apply()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
