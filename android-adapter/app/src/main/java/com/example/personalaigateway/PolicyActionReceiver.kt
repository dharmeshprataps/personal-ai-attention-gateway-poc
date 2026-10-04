package com.example.personalaigateway

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class PolicyActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val sender = intent?.getStringExtra("sender")?.trim().orEmpty()
        if (sender.isBlank()) return
        val existing = PocConfig.personPolicy(context, sender)
        val rule = when (intent?.action) {
            ACTION_ALWAYS_ALLOW -> RoutingRule.ALWAYS_INTERRUPT
            ACTION_MUTE -> RoutingRule.MUTE
            else -> return
        }
        PocConfig.upsertPerson(context, PersonPolicy(sender, existing?.phone.orEmpty(), rule))
    }

    companion object {
        const val ACTION_ALWAYS_ALLOW = "com.example.personalaigateway.ALWAYS_ALLOW"
        const val ACTION_MUTE = "com.example.personalaigateway.MUTE_SENDER"
    }
}
