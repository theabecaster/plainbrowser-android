package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.downloadFormGrace
import com.plainbrowser.core.browsercore.downloadFormsKept
import com.plainbrowser.engine.web.scripts.isOriginOf
import kotlin.time.ComparableTimeMark
import kotlin.time.TimeSource

/**
 * What the engine asked for that could lead to a page, so that a second request for a file names no more than the first one did. The oldest are forgotten. On any thread, in the
 * order of the requests.
 */
class PageRequests(private val clock: TimeSource.WithComparableMarks) {
    /** @property referrer as the engine named it, empty for none */
    class Asked(val referrer: String, val isMainFrame: Boolean, internal val isSecond: Boolean = false) {
        internal var until: ComparableTimeMark? = null
    }

    private val all = LinkedHashMap<String, Asked>()

    @Synchronized fun requested(address: String, referrer: String?, isMainFrame: Boolean) {
        val plain = FileAddresses.key(address)
        val isSecond = all.remove(plain)?.run { isMainFrame && until == null } == true
        all[plain] = Asked(referrer.orEmpty(), isMainFrame, isSecond)
        if (all.size > FixedChoices.downloadFormsKept) { val _ = all.remove(all.keys.first()) }
    }

    /** A frame has a document of [origin]. True: it may be one of these, and [frameHasNoFile] hears which. */
    @Synchronized fun mayBeAsked(origin: String): Boolean = all.any { !it.value.isMainFrame && isOriginOf(it.key, origin) }

    /** What a frame asked for there is a document, or came to an error. */
    @Synchronized fun frameHasNoFile(address: String) {
        val plain = FileAddresses.key(address)
        if (all[plain]?.isMainFrame == false) { val _ = all.remove(plain) }
    }

    /** The engine has a file from [address]. Null: nobody saw it being asked for, as with a link's `download`. */
    @Synchronized fun came(address: CharSequence): Asked? {
        if (!FileAddresses.hasServer(address)) return null
        return all.remove(FileAddresses.key(address))?.takeIf { it.until?.let { end -> clock.markNow() < end } != false }
    }

    /**
     * Another page is there, from [address]. What was asked for up to its own request says nothing of its files; what came after that is its own, for this word comes late. Where that request
     * is not known, or there were two, nobody can tell them apart: a frame's stays a frame's then, and names no page.
     */
    @Synchronized fun pageCame(address: String) {
        val plain = FileAddresses.key(address)
        if (all[plain]?.run { isMainFrame && !isSecond } == true) {
            for (old in all.keys.toList()) {
                val _ = all.remove(old)
                if (old == plain) return
            }
        }
        val _ = all.values.removeAll { it.isMainFrame }
        all.replaceAll { _, _ -> Asked("", isMainFrame = false) }
    }

    /** A load of the main frame is over, and the page before is still there. The engine may tell of a file in a moment. */
    @Synchronized fun endedWithoutPage() {
        for (asked in all.values) if (asked.isMainFrame && asked.until == null) asked.until = clock.markNow() + FixedChoices.downloadFormGrace
    }

    companion object {
        /** A frame asks for a document, and no script for an answer. [header]: the request's, by its name in any letters. */
        fun isOfADocument(header: (String) -> String?) = header("Upgrade-Insecure-Requests") == "1" && header("Accept")?.startsWith("text/html", ignoreCase = true) == true
    }
}
