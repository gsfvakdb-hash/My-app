package com.example.util

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

sealed class LinkOpenResult {
    data object OpenedInTelegram : LinkOpenResult()
    data object OpenedInBrowser : LinkOpenResult()
    data class Failed(val reason: String) : LinkOpenResult()
}

/**
 * Safely opens external HTTPS URLs (e.g., https://t.me/SXNumberhub).
 * Prefers Telegram app when installed, falls back cleanly to browser, and never fakes in-app content.
 */
object ExternalLinkHelper {
    fun openTelegramOrBrowser(context: Context, url: String): LinkOpenResult {
        val trimmed = url.trim()
        if (!trimmed.startsWith("https://")) {
            return LinkOpenResult.Failed("invalid_scheme")
        }
        val uri = Uri.parse(trimmed)

        if (uri.host?.equals("t.me", ignoreCase = true) == true) {
            val tgIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage("org.telegram.messenger")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(tgIntent)
                return LinkOpenResult.OpenedInTelegram
            } catch (_: ActivityNotFoundException) {
                // Fall through to browser
            } catch (_: Exception) {
                // Fall through to browser
            }
        }

        val browserIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(browserIntent)
            LinkOpenResult.OpenedInBrowser
        } catch (exc: Exception) {
            LinkOpenResult.Failed(exc.message ?: "no_handler")
        }
    }
}
