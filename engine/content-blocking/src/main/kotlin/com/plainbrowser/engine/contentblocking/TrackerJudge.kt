package com.plainbrowser.engine.contentblocking

import com.plainbrowser.core.browsercore.BlockedTracker
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.signposts.MainThreadGuard
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import java.io.IOException

/** A load that the blocker stopped, as far as the Privacy Report counts it. */
class BlockedLoad private constructor(internal val address: String, internal val type: String?) {
    companion object {
        /**
         * Null for what the report leaves out, as the iPhone's does: a load that went through or that only the cookie list stopped, a page or a frame, a fetch, a
         * ping, a font. One that may be a script stays in, without a type.
         */
        fun of(address: String, kind: LoadKind, decision: BlockDecision): BlockedLoad? {
            if (decision != BlockDecision.NETWORK || address.length > FixedChoices.blockedLoadAddressLimit) return null
            val type = when (kind) {
                LoadKind.SCRIPT -> "script"
                LoadKind.STYLE -> "style-sheet"
                LoadKind.IMAGE -> "image"
                LoadKind.MEDIA -> "media"
                LoadKind.UNKNOWN, LoadKind.SCRIPT_OR_FETCH -> null
                else -> return null
            }
            return BlockedLoad(address, type)
        }
    }
}

/** Which trackers the Privacy Report counts among the loads that were blocked. It reads its files (3 MB in memory) when the first load asks, not at launch. */
class TrackerJudge(private val files: RuleFiles) {
    private val index by lazy {
        try {
            TrackerIndex(read(TRACKERS), read(EXCEPTIONS).decodeToString())
        } catch (_: IOException) {
            null // Nothing is counted. The blocker does not need these files.
        }
    }

    /** One for each load that counts. None on a page that nobody knows. Not on the main thread. */
    fun trackers(loads: List<BlockedLoad>, page: PageOrigin): List<BlockedTracker> {
        MainThreadGuard.check()
        val host = page.host ?: return emptyList()
        return Signposter.interval(Signposts.trackerMatch) {
            loads.mapNotNull { index?.tracker(it.address, it.type, host, pageIsSecure = page.address.startsWith("https:", ignoreCase = true)) }
        }
    }

    private fun read(name: String) = files.open(name).use { it.readBytes() }

    internal companion object {
        const val TRACKERS = "trackers.txt"
        const val EXCEPTIONS = "tracker-exceptions.json"
    }
}
