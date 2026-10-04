package com.example.personalaigateway

import android.content.Context
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

object GatewayClient {
    private fun connection(context: Context, path: String): HttpURLConnection {
        val baseUrl = PocConfig.baseUrl(context)
        require(baseUrl.startsWith("https://")) { "Gateway URL must be configured as HTTPS" }
        return (URL(baseUrl + path).openConnection() as HttpURLConnection).apply {
            connectTimeout = 2500
            readTimeout = 7000
            setRequestProperty("Accept", "application/json")
            val token = PocConfig.token(context)
            if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
        }
    }

    private fun readJson(connection: HttpURLConnection): JSONObject {
        return try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IllegalStateException("Gateway $code: $text")
            if (text.isBlank()) JSONObject() else JSONObject(text)
        } finally {
            connection.disconnect()
        }
    }

    private fun post(context: Context, path: String, body: JSONObject): JSONObject {
        val c = connection(context, path).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
        OutputStreamWriter(c.outputStream).use { it.write(body.toString()) }
        return readJson(c)
    }

    private fun get(context: Context, path: String): JSONObject {
        val c = connection(context, path).apply { requestMethod = "GET" }
        return readJson(c)
    }

    fun submitNotification(
        context: Context,
        notificationKey: String,
        packageName: String,
        senderName: String?,
        text: String?,
        conversationId: String?,
        supportsReply: Boolean,
        kind: String = "notification",
        policyContext: JSONObject? = null,
        captureId: String? = null
    ): JSONObject {
        val body = JSONObject()
            .put("notificationKey", notificationKey)
            .put("packageName", packageName)
            .put("deviceId", BuildConfig.DEVICE_ID)
            .put("channel", channelForPackage(packageName))
            .put("kind", kind)
            .put("supportsReply", supportsReply)
        if (!senderName.isNullOrBlank()) body.put("senderName", senderName)
        if (!text.isNullOrBlank()) body.put("text", text)
        if (!conversationId.isNullOrBlank()) body.put("conversationId", conversationId)
        if (policyContext != null) body.put("policyContext", policyContext)
        if (!captureId.isNullOrBlank()) body.put("captureId", captureId)
        return post(context, "/v1/adapters/android/notification", body)
    }

    fun captureNotification(
        context: Context,
        packageName: String,
        senderName: String?,
        text: String?,
        conversationId: String?,
        supportsReply: Boolean,
        kind: String,
        policyContext: JSONObject
    ): String {
        val body = JSONObject()
            .put("packageName", packageName)
            .put("deviceId", BuildConfig.DEVICE_ID)
            .put("channel", channelForPackage(packageName))
            .put("kind", kind)
            .put("supportsReply", supportsReply)
            .put("policyContext", policyContext)
        if (!senderName.isNullOrBlank()) body.put("senderName", senderName)
        if (!text.isNullOrBlank()) body.put("text", text)
        if (!conversationId.isNullOrBlank()) body.put("conversationId", conversationId)
        return post(context, "/v1/adapters/android/capture", body).getString("captureId")
    }

    fun recordCaptureOutcome(
        context: Context,
        captureId: String,
        action: String,
        status: String,
        detail: String? = null,
        eventId: String? = null
    ) {
        val body = JSONObject().put("action", action).put("status", status)
        if (!detail.isNullOrBlank()) body.put("detail", detail)
        if (!eventId.isNullOrBlank()) body.put("eventId", eventId)
        post(context, "/v1/adapters/android/capture/${captureId}/outcome", body)
    }

    fun getNotificationAction(context: Context, eventId: String): JSONObject =
        get(context, "/v1/adapters/android/notification/${eventId}/action")

    fun acknowledgeExecution(context: Context, eventId: String, status: String, nativeAction: String?, error: String? = null) {
        val body = JSONObject().put("status", status)
        if (!nativeAction.isNullOrBlank()) body.put("nativeAction", nativeAction)
        if (!error.isNullOrBlank()) body.put("error", error)
        post(context, "/v1/events/${eventId}/execution", body)
    }

    private fun channelForPackage(packageName: String): String = when (packageName) {
        "com.whatsapp", "com.whatsapp.w4b" -> "whatsapp"
        "org.telegram.messenger" -> "telegram"
        "com.Slack" -> "slack"
        "com.google.android.gm" -> "email"
        "com.google.android.apps.messaging", "com.samsung.android.messaging" -> "sms"
        else -> "notification"
    }
}
