package com.example.personalaigateway

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

class PersonalAINotificationListenerService : NotificationListenerService() {
    private val executor = Executors.newCachedThreadPool()
    private val approvedChannelId = "personal_ai_approved"
    private val recentNotifications = ConcurrentHashMap<String, Long>()
    private val duplicateWindowMs = 30_000L
    private val trackedPackages by lazy {
        BuildConfig.TRACKED_PACKAGES.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    override fun onCreate() {
        super.onCreate()
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
            NotificationChannel(approvedChannelId, "AI-approved interruptions", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Messages that your attention policy decided should interrupt you"; enableVibration(true)
            }
        )
        SummaryScheduler.schedule(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!shouldTrack(sbn) || !PocConfig.gateMode(this) || !PocConfig.isConfigured(this)) return
        val extras = sbn.notification.extras
        val sender = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val conversationId = if (android.os.Build.VERSION.SDK_INT >= 30) sbn.notification.shortcutId else null
        val sourceIntent = sbn.notification.contentIntent
        val replyAction = findReplyAction(sbn.notification)
        val isGroup = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false) ||
            !extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE).isNullOrBlank()
        val fingerprint = listOf(sbn.packageName, conversationId, sender, text).joinToString("|")
        val now = System.currentTimeMillis()
        recentNotifications.entries.removeIf { now - it.value > duplicateWindowMs }
        val previous = recentNotifications.put(fingerprint, now)
        if (previous != null && now - previous < duplicateWindowMs) { cancelNotification(sbn.key); return }

        val kind = when (sbn.notification.category) {
            Notification.CATEGORY_MESSAGE -> "message"
            Notification.CATEGORY_EMAIL -> "email"
            Notification.CATEGORY_SOCIAL -> "social"
            Notification.CATEGORY_ALARM -> "alarm"
            Notification.CATEGORY_REMINDER -> "reminder"
            Notification.CATEGORY_EVENT -> "event"
            else -> "notification"
        }
        val repeatCount = RecentMessageTracker.record("${sbn.packageName}|${sender.orEmpty().lowercase()}", now)
        val effectiveMode = PocConfig.effectiveMode(this, now)
        val person = PocConfig.personPolicy(this, sender)
        val appRule = PocConfig.appRule(this, sbn.packageName)
        val groupRule = if (isGroup) PocConfig.groupRule(this) else RoutingRule.ASK_URGENCY
        val learnedAction = EventLogStore.learnedAction(this, sender)

        cancelNotification(sbn.key)
        val logId = EventLogStore.captured(this, sbn.packageName, sender, text)
        executor.execute {
            var eventId: String? = null
            var captureId: String? = null
            try {
                val policyContext = JSONObject()
                    .put("attention_mode", effectiveMode.name)
                    .put("sender_rule", person?.rule?.name ?: RoutingRule.ASK_URGENCY.name)
                    .put("app_rule", appRule.name)
                    .put("is_group", isGroup)
                    .put("repeat_count_5m", repeatCount)
                    .put("auto_reply_allowed", PocConfig.autoReplyEnabled(this) && replyAction != null && !isGroup)
                    .put("auto_reply_text", PocConfig.replyFor(this, effectiveMode))
                    .put("instruction", "Interrupt semantically urgent or important messages. Otherwise auto-handle with the supplied reply when allowed; otherwise defer. Never invent a different reply.")
                val captureIdForEvent = GatewayClient.captureNotification(
                    this, sbn.packageName, sender, text, conversationId, replyAction != null, kind, policyContext
                )
                captureId = captureIdForEvent
                val local = localDecision(appRule, groupRule, person?.rule, learnedAction, text, repeatCount)
                if (local != null) {
                    val outcome = executeLocal(local.first, local.second, logId, sender, text, sbn.packageName, sourceIntent, replyAction, person)
                    GatewayClient.recordCaptureOutcome(this, captureIdForEvent, outcome.first, "EXECUTED", outcome.second)
                    return@execute
                }

                val submitted = GatewayClient.submitNotification(
                    this, sbn.key, sbn.packageName, sender, text, conversationId,
                    replyAction != null, kind, policyContext, captureIdForEvent
                )
                eventId = submitted.getString("eventId")
                EventLogStore.attachEventId(this, logId, eventId)
                val deadline = System.currentTimeMillis() + BuildConfig.ACTION_POLL_WINDOW_MS
                while (System.currentTimeMillis() < deadline) {
                    Thread.sleep(BuildConfig.ACTION_POLL_INTERVAL_MS)
                    val decision = GatewayClient.getNotificationAction(this, eventId)
                    if (!decision.optBoolean("decided", false)) continue
                    val actionObject = decision.getJSONObject("action")
                    var chosen = actionObject.getString("action")
                    var nativeAction = chosen
                    when (chosen) {
                        "INTERRUPT" -> repost(sender, text, sbn.packageName, sourceIntent, replyAction, person, true)
                        "DEFER", "DROP" -> Unit
                        "AUTO_HANDLE" -> {
                            if (replyAction == null || sender.isNullOrBlank() || !PocConfig.autoReplyEnabled(this)) {
                                chosen = "DEFER"; nativeAction = "AUTO_REPLY_UNAVAILABLE"
                            } else if (!PocConfig.claimAutoReply(this, sender)) {
                                chosen = "DEFER"; nativeAction = "AUTO_REPLY_COOLDOWN"
                            } else {
                                try { sendDirectReply(replyAction, PocConfig.replyFor(this, effectiveMode)); nativeAction = "DIRECT_REPLY" }
                                catch (error: Exception) { PocConfig.releaseAutoReplyClaim(this, sender); throw error }
                            }
                        }
                        else -> repost(sender, text, sbn.packageName, sourceIntent, replyAction, person, false)
                    }
                    GatewayClient.acknowledgeExecution(this, eventId, "EXECUTED", nativeAction)
                    val note = actionObject.optString("note").takeIf { it.isNotBlank() }
                    val outcomeDetail = listOfNotNull(nativeAction, note).joinToString(" • ")
                    EventLogStore.completed(this, logId, chosen, "EXECUTED", outcomeDetail)
                    GatewayClient.recordCaptureOutcome(this, captureIdForEvent, chosen, "EXECUTED", outcomeDetail, eventId)
                    return@execute
                }
                repost(sender, text, sbn.packageName, sourceIntent, replyAction, person, false)
                GatewayClient.acknowledgeExecution(this, eventId, "SKIPPED", "NO_DECISION_BEFORE_EXPIRY")
                EventLogStore.completed(this, logId, "FAIL_OPEN", "SKIPPED", "No decision before expiry")
                GatewayClient.recordCaptureOutcome(this, captureIdForEvent, "FAIL_OPEN", "SKIPPED", "No decision before expiry", eventId)
            } catch (error: Exception) {
                repost(sender, text, sbn.packageName, sourceIntent, replyAction, person, false)
                if (eventId != null) try { GatewayClient.acknowledgeExecution(this, eventId, "FAILED", null, error.message) } catch (_: Exception) { }
                EventLogStore.completed(this, logId, "FAIL_OPEN", "FAILED", error.message)
                if (captureId != null) try {
                    GatewayClient.recordCaptureOutcome(this, captureId, "FAIL_OPEN", "FAILED", error.message, eventId)
                } catch (_: Exception) { }
            }
        }
    }

    private fun localDecision(
        appRule: RoutingRule, groupRule: RoutingRule, personRule: RoutingRule?, learned: String?, text: String?, repeatCount: Int
    ): Pair<String, String>? {
        if (appRule == RoutingRule.MUTE) return "DROP" to "APP_MUTED"
        if (personRule == RoutingRule.MUTE) return "DROP" to "PERSON_MUTED"
        if (groupRule == RoutingRule.MUTE) return "DROP" to "GROUP_MUTED"
        if (personRule == RoutingRule.ALWAYS_INTERRUPT) return "INTERRUPT" to "PRIORITY_PERSON"
        if (appRule == RoutingRule.ALWAYS_INTERRUPT || groupRule == RoutingRule.ALWAYS_INTERRUPT) return "INTERRUPT" to "ROUTING_RULE"
        if (personRule == RoutingRule.DEFER) return "DEFER" to "PERSON_DEFERRED"
        if (groupRule == RoutingRule.DEFER) return "DEFER" to "GROUP_DEFERRED"
        if (appRule == RoutingRule.DEFER) return "DEFER" to "APP_DEFERRED"
        if (PocConfig.isUrgentReply(text)) return "INTERRUPT" to "URGENT_REPLY"
        if (repeatCount >= PocConfig.REPEAT_THRESHOLD) return "INTERRUPT" to "REPEAT_ESCALATION"
        if (learned in setOf("INTERRUPT", "DEFER", "DROP")) return learned!! to "LEARNED_FROM_FEEDBACK"
        return null
    }

    private fun executeLocal(
        action: String, detail: String, logId: String, sender: String?, text: String?, sourcePackage: String,
        sourceIntent: PendingIntent?, replyAction: Notification.Action?, person: PersonPolicy?
    ): Pair<String, String> {
        var actual = action
        var actualDetail = detail
        when (action) {
            "INTERRUPT" -> repost(sender, text, sourcePackage, sourceIntent, replyAction, person, true)
            "AUTO_HANDLE" -> {
                if (replyAction != null && !sender.isNullOrBlank() && PocConfig.autoReplyEnabled(this) && PocConfig.claimAutoReply(this, sender)) {
                    try { sendDirectReply(replyAction, PocConfig.replyFor(this)); actualDetail = "DIRECT_REPLY • $detail" }
                    catch (error: Exception) { PocConfig.releaseAutoReplyClaim(this, sender); throw error }
                } else { actual = "DEFER"; actualDetail = "AUTO_REPLY_UNAVAILABLE_OR_COOLDOWN" }
            }
        }
        EventLogStore.completed(this, logId, actual, "EXECUTED", actualDetail)
        return actual to actualDetail
    }

    private fun shouldTrack(sbn: StatusBarNotification): Boolean {
        if (sbn.packageName == packageName || sbn.packageName == "com.android.systemui") return false
        if (sbn.notification.flags and Notification.FLAG_ONGOING_EVENT != 0) return false
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return false
        return trackedPackages.contains("*") || sbn.packageName in trackedPackages
    }

    private fun findReplyAction(notification: Notification): Notification.Action? {
        val actions = notification.actions ?: return null
        return actions.firstOrNull { action ->
            action.remoteInputs?.any { it.allowFreeFormInput } == true &&
                (action.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY || action.title?.toString()?.contains("reply", true) == true)
        } ?: actions.firstOrNull { it.remoteInputs?.any { input -> input.allowFreeFormInput } == true }
    }

    private fun sendDirectReply(action: Notification.Action, replyText: String) {
        val inputs = action.remoteInputs?.filter { it.allowFreeFormInput }?.toTypedArray().orEmpty()
        if (inputs.isEmpty()) throw IllegalStateException("Notification has no text reply input")
        val results = Bundle().apply { inputs.forEach { putCharSequence(it.resultKey, replyText.take(500)) } }
        val intent = Intent(); RemoteInput.addResultsToIntent(inputs, intent, results); action.actionIntent.send(this, 0, intent)
    }

    private fun repost(
        sender: String?, text: String?, sourcePackage: String, sourceIntent: PendingIntent?, replyAction: Notification.Action?,
        person: PersonPolicy?, approved: Boolean
    ) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val title = sender?.takeIf { it.isNotBlank() } ?: if (approved) "AI-approved notification" else "Notification (AI unavailable)"
        val body = text?.takeIf { it.isNotBlank() } ?: "From $sourcePackage"
        val builder = Notification.Builder(this, approvedChannelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(title).setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body)).setAutoCancel(true).setCategory(Notification.CATEGORY_MESSAGE)
        if (sourceIntent != null) builder.setContentIntent(sourceIntent)
        if (replyAction != null) builder.addAction(replyAction)
        if (!person?.phone.isNullOrBlank()) {
            val dial = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(person!!.phone)}"))
            builder.addAction(Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_menu_call), "Call", PendingIntent.getActivity(
                this, ("call|${person.name}").hashCode(), dial, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )).build())
        }
        if (!sender.isNullOrBlank()) {
            builder.addAction(policyAction("Always allow", PolicyActionReceiver.ACTION_ALWAYS_ALLOW, sender))
            builder.addAction(policyAction("Mute", PolicyActionReceiver.ACTION_MUTE, sender))
        }
        manager.notify((sourcePackage + "|" + title + "|" + body).hashCode(), builder.build())
    }

    private fun policyAction(label: String, action: String, sender: String): Notification.Action {
        val intent = Intent(this, PolicyActionReceiver::class.java).setAction(action).putExtra("sender", sender)
        val pending = PendingIntent.getBroadcast(this, (action + sender).hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_menu_manage), label, pending).build()
    }
}
