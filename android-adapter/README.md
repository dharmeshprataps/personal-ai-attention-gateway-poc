# Android adapter — POC v1.1

This build is deliberately optimized for one-device dogfooding.

## Attention profiles

The app supports **Available**, **Busy**, **Meeting**, **Sleeping**, and **Driving** modes. Each mode has its own editable automatic reply. Quiet hours automatically select Sleeping behavior, and optional read-only calendar access selects Meeting behavior while a busy event is active.

People, group chats, and each supported app can be assigned one of four rules:

- **Ask / let AI judge** — use semantic urgency, importance, and confidence scoring.
- **Always interrupt** — surface immediately without waiting for AI.
- **Silently defer** — keep it in the source app without alerting or replying.
- **Mute / drop** — suppress it completely from the attention workflow.

Three messages from the same direct sender inside five minutes escalate as a repeated-contact interruption when no explicit defer/mute rule overrides it. Group chats default to silent defer and do not receive an automatic reply under the default safety settings.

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

AI-approved notifications reuse the source app's inline Reply action when available. For saved contacts they also offer Call, and every sender alert offers Always allow and Mute policy shortcuts. Android may collapse extra actions depending on the phone's notification UI.

Direct reply is capability-gated per notification. The adapter never advertises `AUTO_HANDLE` when the source notification has no free-form `RemoteInput`, and the gateway rejects an empty reply. Reply text remains transient in gateway memory and is not written to the subscription store.

Turn off **Enable automatic replies** and save to guarantee that the adapter never offers or executes `AUTO_HANDLE`. Other routing features continue working.

Every captured adapter notification is also posted to the gateway's capture endpoint before routing. This includes locally interrupted, deferred, muted, learned, and AI-decided notifications. The gateway stores a `CAPTURED` and `OUTCOME` trail in its configured Mac text log.

The adapter ignores Android group-summary notifications, deduplicates identical notification content for 30 seconds, and polls each accepted event for a decision every five seconds. These limits prevent repeated WhatsApp notification updates from creating request storms.

## On-device event history

The app screen shows the most recent 200 accepted events, newest first. Each entry includes capture time, source package, sender, a short preview, optional gateway event ID, chosen action, and execution status. Locally routed priority, urgent, auto-replied, and cooldown events are labeled in the detail line. Use **Refresh log** while the app is open, or reopen the app to refresh automatically. **Clear log** removes the history from the phone after confirmation.

This history is stored only in the app's private on-device preferences. Android backups are disabled for the app. API tokens and generated reply text are not included in the log.

Use **Correct** on a recent event to record what should have happened. After two matching corrections for the same sender, INTERRUPT, DEFER, or DROP becomes a learned local preference. Automatic replying is deliberately not learned from corrections because replies have external side effects.

At the configured time, the app posts a daily on-device summary of interrupted, deferred, dropped, and auto-replied messages from the previous 24 hours. The schedule is restored after reboot.

For a clean POC, manually set tracked source apps to **Silent** in Android before enabling Gate mode. Otherwise the source app may buzz before the listener cancels its notification.

The gateway URL and bearer token are entered in the app UI, so an ngrok URL can change without rebuilding the APK.

## Instagram Queue sharing

In the app's **Instagram Media Queue** section, paste the private queue page URL once. Then, in Instagram or any browser on Android, use **Share** on a public post or Reel and select **Add to Instagram Media Queue**. The app sends only that URL to the private queue; the Mac mini downloads it on its next scheduled queue run.
