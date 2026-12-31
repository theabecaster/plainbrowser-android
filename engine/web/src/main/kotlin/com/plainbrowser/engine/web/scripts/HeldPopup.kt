package com.plainbrowser.engine.web.scripts

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.popupMaxURLLength

/**
 * A window the browser refused, as the page asked for it (`HeldPopup` on iOS). Its name is not kept: Plain opens it as a new one. Of its features
 * only `noopener` and `noreferrer` are kept. Which page asked is the [FrameDocument] it came with, never something the page said.
 */
data class HeldPopup(val url: String, val features: String) {
    companion object {
        /** The longest text of features that is searched; a longer one keeps both protections. The script tool reads this number. */
        const val FEATURES_READ_LIMIT = 16_384

        /** Null for an address that is no web page's (or a blob the page made), or one too long. */
        fun read(url: String, features: String): HeldPopup? {
            if (url.length > FixedChoices.popupMaxURLLength) return null
            val scheme = url.substringBefore(':', "").lowercase()
            val isFit = when (scheme) {
                "blob" -> true
                "http", "https" -> HOST.containsMatchIn(url)
                else -> false
            }
            return if (isFit) HeldPopup(url, protections(features)) else null
        }

        /**
         * A plain search, as on iOS: `noopener` or `noreferrer` anywhere, in any case, opens without an opener, and `noreferrer` without a referrer
         * too. A window opened later can so never lose a protection that the page asked for.
         */
        fun protections(features: String): String {
            if (features.length > FEATURES_READ_LIMIT) return "noopener,noreferrer"
            val referrer = features.contains("noreferrer", ignoreCase = true)
            return listOfNotNull("noopener".takeIf { referrer || features.contains("noopener", ignoreCase = true) }, "noreferrer".takeIf { referrer }).joinToString(",")
        }

        /** The script sends what `URL` wrote, so a web address has its host right behind the two slashes. */
        private val HOST = Regex("^https?://(?:[^/?#@]*@)?[^/?#@:]", RegexOption.IGNORE_CASE)
    }
}
