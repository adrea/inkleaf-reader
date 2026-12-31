package com.inkleaf.reader

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat

/**
 * Parsed external file open/share request delivered to [MainActivity].
 */
sealed interface ExternalBookRequest {
    data class OpenFile(
        val uri: Uri,
        val mimeType: String?
    ) : ExternalBookRequest

    data class Unsupported(val message: String) : ExternalBookRequest
}

/**
 * Extracts and consumes external VIEW / SEND intents carrying local TXT or EPUB files.
 */
object ExternalBookIntentParser {

    fun parse(intent: Intent?): ExternalBookRequest? {
        if (intent == null) return null
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) {
            return null
        }

        return when (intent.action) {
            Intent.ACTION_VIEW -> {
                val uri = intent.data ?: extractFirstClipUri(intent)
                if (uri != null) {
                    ExternalBookRequest.OpenFile(uri = uri, mimeType = intent.type)
                } else {
                    null
                }
            }

            Intent.ACTION_SEND -> {
                val streamUri = IntentCompat.getParcelableExtra(
                    intent,
                    Intent.EXTRA_STREAM,
                    Uri::class.java
                ) ?: extractFirstClipUri(intent)

                if (streamUri != null) {
                    ExternalBookRequest.OpenFile(uri = streamUri, mimeType = intent.type)
                } else {
                    ExternalBookRequest.Unsupported("仅支持分享 TXT、EPUB 或 CBZ / ZIP 漫画文件")
                }
            }

            else -> null
        }
    }

    fun consume(intent: Intent?) {
        if (intent == null) return
        if (intent.action == Intent.ACTION_VIEW || intent.action == Intent.ACTION_SEND) {
            intent.action = null
            intent.data = null
            intent.clipData = null
            intent.removeExtra(Intent.EXTRA_STREAM)
        }
    }

    private fun extractFirstClipUri(intent: Intent): Uri? {
        val clipData = intent.clipData ?: return null
        for (i in 0 until clipData.itemCount) {
            val uri = clipData.getItemAt(i)?.uri
            if (uri != null) return uri
        }
        return null
    }
}
