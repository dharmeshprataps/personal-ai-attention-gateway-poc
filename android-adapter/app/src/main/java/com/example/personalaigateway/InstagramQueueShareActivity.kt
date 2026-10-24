package com.example.personalaigateway

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class InstagramQueueShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sharedText = intent?.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        if (!isInstagramMediaUrl(sharedText)) {
            Toast.makeText(this, "Share a public Instagram post or Reel link", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val queueUrl = PocConfig.instagramQueueUrl(this)
        if (queueUrl.isBlank()) {
            Toast.makeText(this, "Set the Instagram Queue URL in Personal AI Attention first", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }
        Thread {
            val result = submit(queueUrl, sharedText)
            runOnUiThread {
                Toast.makeText(this, result, Toast.LENGTH_LONG).show()
                finish()
            }
        }.start()
    }

    private fun submit(queueUrl: String, link: String): String = try {
        val body = "links=" + URLEncoder.encode(link, Charsets.UTF_8.name())
        val connection = (URL(queueUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 20_000
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
            setFixedLengthStreamingMode(body.toByteArray(Charsets.UTF_8).size)
        }
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val status = connection.responseCode
        connection.disconnect()
        if (status in 200..299) "Added to Instagram Media Queue" else "Queue rejected the link ($status)"
    } catch (_: Exception) {
        "Could not reach Instagram Media Queue"
    }

    private fun isInstagramMediaUrl(value: String): Boolean = try {
        val uri = Uri.parse(value)
        (uri.host == "instagram.com" || uri.host == "www.instagram.com") &&
            (uri.path.orEmpty().startsWith("/p/") || uri.path.orEmpty().startsWith("/reel/"))
    } catch (_: Exception) {
        false
    }
}
