package com.example.personalaigateway

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.util.Calendar

object SummaryScheduler {
    private const val REQUEST_CODE = 7301

    fun schedule(context: Context) {
        val parts = PocConfig.summaryTime(context).split(':')
        val hour = parts.getOrNull(0)?.toIntOrNull() ?: 19
        val minute = parts.getOrNull(1)?.toIntOrNull() ?: 0
        val next = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
        }
        val intent = PendingIntent.getBroadcast(
            context, REQUEST_CODE, Intent(context, DailySummaryReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        manager.setInexactRepeating(AlarmManager.RTC_WAKEUP, next.timeInMillis, AlarmManager.INTERVAL_DAY, intent)
    }
}

class DailySummaryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val counts = EventLogStore.summarySince(context, System.currentTimeMillis() - 24 * 60 * 60 * 1000L)
        if (counts.total == 0) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(NotificationChannel("personal_ai_summary", "Daily attention summary", NotificationManager.IMPORTANCE_DEFAULT))
        val body = "${counts.deferred} deferred • ${counts.replied} auto-replied • ${counts.dropped} dropped • ${counts.interrupted} interrupted"
        val open = PendingIntent.getActivity(
            context, 7302, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        manager.notify(7303, Notification.Builder(context, "personal_ai_summary")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Your daily attention summary")
            .setContentText(body).setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(open).setAutoCancel(true).build())
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        SummaryScheduler.schedule(context)
    }
}
