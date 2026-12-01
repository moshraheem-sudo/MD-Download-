package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity

/**
 * ShareReceiverActivity: Handles ACTION_SEND, ACTION_SEND_MULTIPLE, and ACTION_VIEW
 * intents from external apps such as Telegram, WhatsApp, Browser, etc.,
 * and cleanly forwards them to MainActivity to play with full features and add to library.
 */
class ShareReceiverActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        forwardToMainActivity(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        forwardToMainActivity(intent)
    }

    private fun forwardToMainActivity(sourceIntent: Intent?) {
        if (sourceIntent != null) {
            val forwardIntent = Intent(this, MainActivity::class.java).apply {
                action = sourceIntent.action ?: Intent.ACTION_VIEW
                type = sourceIntent.type
                data = sourceIntent.data
                clipData = sourceIntent.clipData
                sourceIntent.extras?.let { putExtras(it) }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(forwardIntent)
        }
        finish()
    }
}

