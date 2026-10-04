package com.example.personalaigateway

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

class PersonalAINotificationListenerService : NotificationListenerService() {
    private val executor = Executors.newCachedThreadPool()
    private val approvedChannelId = "personal_ai_approved"
    private val recentNotifications = ConcurrentHashMap<String, Long>()
    private val duplicateWindowMs = 30_000L

    private val trackedPackages: Set<String> by lazy {
        BuildConfig.TRACKED_PACKAGES.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    private fun shouldTrack(sbn: StatusBarNotification): Boolean {
        if (sbn.packageName == packageName) return false
        if (sbn.packageName == "com.android.systemui") return false
        if (sbn.notification.flags and Notification.FLAG_ONGOING_EVENT != 0) return false
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return false
        if (trackedPackages.contains("*")) return true
        return sbn.packageName in trackedPackages
    }

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                approvedChannelId,
                "AI-approved interruptions",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notifications that your personal AI decided should interrupt you"
                enableVibration(true)
            }
        )
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!shouldTrack(sbn)) return
        if (!PocConfig.gateMode(this) || !PocConfig.isConfigured(this)) return

        val extras = sbn.notification.extras
        val sender = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val conversationId = if (android.os.Build.VERSION.SDK_INT >= 30) sbn.notification.shortcutId else null
        val sourceIntent: PendingIntent? = sbn.notification.contentIntent
        val replyAction = findReplyAction(sbn.notification)
        val fingerprint = listOf(sbn.packageName, conversationId, sender, text).joinToString("|")
        val now = System.currentTimeMillis()
        recentNotifications.entries.removeIf { now - it.value > duplicateWindowMs }
        val previous = recentNotifications.put(fingerprint, now)
        if (previous != null && now - previous < duplicateWindowMs) {
            cancelNotification(sbn.key)
            return
        }
        val kind = when (sbn.notification.category) {
            Notification.CATEGORY_MESSAGE -> "message"
            Notification.CATEGORY_EMAIL -> "email"
            Notification.CATEGORY_SOCIAL -> "social"
            Notification.CATEGORY_ALARM -> "alarm"
            Notification.CATEGORY_REMINDER -> "reminder"
            Notification.CATEGORY_EVENT -> "event"
            else -> "notification"
        }

        // POC gate: capture and immediately remove the source notification. The user should
        // configure tracked source apps as SILENT first, so this happens before any meaningful
        // interruption. An INTERRUPT decision is re-posted through our high-importance channel.
        cancelNotification(sbn.key)
        val logId = EventLogStore.captured(this, sbn.packageName, sender, text)

        executor.execute {
            var eventId: String? = null
            try {
                // Explicit user policy runs locally so priority messages and urgent follow-ups do
                // not wait for the gateway polling loop. Content that cannot be safely handled by
                // this bounded policy continues to the AI decider below.
                if (PocConfig.isPrioritySender(this, sender)) {
                    repost(sender, text, sbn.packageName, sourceIntent, approved = true)
                    EventLogStore.completed(this, logId, "INTERRUPT", "EXECUTED", "PRIORITY_PERSON")
                    return@execute
                }
                if (PocConfig.isUrgentReply(text)) {
                    repost(sender, text, sbn.packageName, sourceIntent, approved = true)
                    EventLogStore.completed(this, logId, "INTERRUPT", "EXECUTED", "URGENT_REPLY")
                    return@execute
                }
                if (replyAction != null && !sender.isNullOrBlank()) {
                    if (PocConfig.claimAutoReply(this, sender)) {
                        try {
                            sendDirectReply(replyAction, PocConfig.BUSY_REPLY)
                        } catch (error: Exception) {
                            PocConfig.releaseAutoReplyClaim(this, sender)
                            throw error
                        }
                        EventLogStore.completed(this, logId, "AUTO_HANDLE", "EXECUTED", "BUSY_DIRECT_REPLY")
                    } else {
                        EventLogStore.completed(this, logId, "DEFER", "EXECUTED", "AUTO_REPLY_COOLDOWN")
                    }
                    return@execute
                }

                val submitted = GatewayClient.submitNotification(
                    context = this,
                    notificationKey = sbn.key,
                    packageName = sbn.packageName,
                    senderName = sender,
                    text = text,
                    conversationId = conversationId,
                    supportsReply = replyAction != null,
                    kind = kind
                )
                eventId = submitted.getString("eventId")
                EventLogStore.attachEventId(this, logId, eventId)

                val deadline = System.currentTimeMillis() + BuildConfig.ACTION_POLL_WINDOW_MS
                while (System.currentTimeMillis() < deadline) {
                    Thread.sleep(BuildConfig.ACTION_POLL_INTERVAL_MS)
                    val decision = GatewayClient.getNotificationAction(this, eventId)
                    if (!decision.optBoolean("decided", false)) continue

                    val chosen = decision.getJSONObject("action").getString("action")
                    when (chosen) {
                        "INTERRUPT" -> repost(sender, text, sbn.packageName, sourceIntent, approved = true)
                        "DEFER", "DROP" -> Unit
                        "AUTO_HANDLE" -> {
                            val replyText = decision.getJSONObject("action").optString("replyText").trim()
                            if (replyAction == null || replyText.isBlank()) {
                                throw IllegalStateException("Direct reply unavailable or empty")
                            }
                            sendDirectReply(replyAction, replyText)
                        }
                        else -> repost(sender, text, sbn.packageName, sourceIntent, approved = false)
                    }
                    val nativeAction = if (chosen == "AUTO_HANDLE") "DIRECT_REPLY" else chosen
                    GatewayClient.acknowledgeExecution(this, eventId, "EXECUTED", nativeAction)
                    EventLogStore.completed(this, logId, chosen, "EXECUTED", nativeAction)
                    return@execute
                }

                // Fail open. Missing an important notification is worse than one extra interruption.
                repost(sender, text, sbn.packageName, sourceIntent, approved = false)
                GatewayClient.acknowledgeExecution(this, eventId, "SKIPPED", "NO_DECISION_BEFORE_EXPIRY")
                EventLogStore.completed(this, logId, "FAIL_OPEN", "SKIPPED", "No decision before expiry")
            } catch (e: Exception) {
                // Fail open on network/ChatGPT/gateway failure.
                repost(sender, text, sbn.packageName, sourceIntent, approved = false)
                if (eventId != null) {
                    try { GatewayClient.acknowledgeExecution(this, eventId, "FAILED", null, e.message) } catch (_: Exception) { }
                }
                EventLogStore.completed(this, logId, "FAIL_OPEN", "FAILED", e.message)
            }
        }
    }

    private fun findReplyAction(notification: Notification): Notification.Action? {
        val actions = notification.actions ?: return null
        return actions.firstOrNull { action ->
            val acceptsText = action.remoteInputs?.any { it.allowFreeFormInput } == true
            acceptsText && (
                action.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY ||
                    action.title?.toString()?.contains("reply", ignoreCase = true) == true
                )
        } ?: actions.firstOrNull { action ->
            action.remoteInputs?.any { it.allowFreeFormInput } == true
        }
    }

    private fun sendDirectReply(action: Notification.Action, replyText: String) {
        val inputs = action.remoteInputs?.filter { it.allowFreeFormInput }?.toTypedArray().orEmpty()
        if (inputs.isEmpty()) throw IllegalStateException("Notification has no text reply input")
        val results = Bundle().apply {
            inputs.forEach { putCharSequence(it.resultKey, replyText) }
        }
        val intent = Intent()
        RemoteInput.addResultsToIntent(inputs, intent, results)
        action.actionIntent.send(this, 0, intent)
    }

    private fun repost(sender: String?, text: String?, sourcePackage: String, sourceIntent: PendingIntent?, approved: Boolean) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val title = sender?.takeIf { it.isNotBlank() }
            ?: if (approved) "AI-approved notification" else "Notification (AI unavailable)"
        val body = text?.takeIf { it.isNotBlank() } ?: "From $sourcePackage"
        val builder = Notification.Builder(this, approvedChannelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_MESSAGE)
        if (sourceIntent != null) builder.setContentIntent(sourceIntent)
        val id = (sourcePackage + "|" + title + "|" + body).hashCode()
        manager.notify(id, builder.build())
    }
}
