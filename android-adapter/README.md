# Android adapter — POC v0.9

This build is deliberately optimized for one-device dogfooding.

## Gate mode

When enabled for a tracked package:

1. `NotificationListenerService` captures title/body/tap intent and immediately cancels the source notification.
2. A message from a selected priority contact is re-posted immediately through the high-importance `AI-approved interruptions` channel.
3. A message containing the standalone word `Urgent` is also re-posted immediately.
4. For other messages with Android direct reply, the adapter sends the configured busy response. It sends at most one response per sender every 30 minutes.
5. Additional non-urgent messages from that sender stay silent during the cooldown.
6. Anything this bounded local rule cannot handle is submitted to the gateway and polled for an AI decision.
7. Timeout/network/reply failure re-posts the notification as a fail-open fallback.

The automatic response is:

> Hi, I am a little busy right now. If there is anything urgent you want to talk about, respond with Urgent and your request. I will get back to you shortly.

Use **Add person from contacts** in the app to build the priority list. Matching uses the contact display name and the notification sender name. Names are compared case-insensitively after ignoring punctuation and extra spaces. The list stays in private app storage on the phone.

Direct reply is capability-gated per notification. The adapter never advertises `AUTO_HANDLE` when the source notification has no free-form `RemoteInput`, and the gateway rejects an empty reply. Reply text remains transient in gateway memory and is not written to the subscription store.

The adapter ignores Android group-summary notifications, deduplicates identical notification content for 30 seconds, and polls each accepted event for a decision every five seconds. These limits prevent repeated WhatsApp notification updates from creating request storms.

## On-device event history

The app screen shows the most recent 200 accepted events, newest first. Each entry includes capture time, source package, sender, a short preview, optional gateway event ID, chosen action, and execution status. Locally routed priority, urgent, auto-replied, and cooldown events are labeled in the detail line. Use **Refresh log** while the app is open, or reopen the app to refresh automatically. **Clear log** removes the history from the phone after confirmation.

This history is stored only in the app's private on-device preferences. Android backups are disabled for the app. API tokens and generated reply text are not included in the log.

For a clean POC, manually set tracked source apps to **Silent** in Android before enabling Gate mode. Otherwise the source app may buzz before the listener cancels its notification.

The gateway URL and bearer token are entered in the app UI, so an ngrok URL can change without rebuilding the APK.
