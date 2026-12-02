package de.tapshare

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat

/** Extracts file Uris from ACTION_SEND / ACTION_SEND_MULTIPLE intents (Android share sheet). */
object SharedFiles {

    fun isShareIntent(intent: Intent?): Boolean =
        intent?.action == Intent.ACTION_SEND || intent?.action == Intent.ACTION_SEND_MULTIPLE

    fun urisFrom(intent: Intent?): List<Uri> {
        if (intent == null || !isShareIntent(intent)) return emptyList()
        val fromExtras = when (intent.action) {
            Intent.ACTION_SEND ->
                listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            else ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    .orEmpty()
        }
        val fromClip = intent.clipData?.let { clip ->
            (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
        }.orEmpty()
        return (fromExtras + fromClip).distinct()
    }
}
