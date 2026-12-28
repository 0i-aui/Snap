package com.snap.downloader.share

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import com.snap.downloader.MainActivity

/**
 * Receives ACTION_SEND from other apps, pulls the first link out of the shared text and hands
 * it to the main screen, which opens the quality sheet for it.
 */
class ShareActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        val url = extractUrl(text)
        if (url != null) {
            val forward = Intent(this, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_SHARED_URL, url)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            startActivity(forward)
        }
        finish()
    }

    private fun extractUrl(text: String): String? {
        if (text.isBlank()) return null
        val match = Regex("https?://\\S+").find(text) ?: return null
        return match.value.trimEnd('.', ',', ')', ']', '"', '\'')
    }
}
