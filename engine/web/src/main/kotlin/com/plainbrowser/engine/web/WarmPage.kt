package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.rewarmDelay
import com.plainbrowser.core.browsercore.rewarmRetries
import com.plainbrowser.core.browsercore.rewarmRetry
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts

/** The one view that is made ahead, so that the next new tab has it at once. It belongs to the regular tabs of the first profile. */
internal class WarmPage(private val later: Later, private val isFront: () -> Boolean, private val isMoving: () -> Boolean, private val make: () -> PageSlot) {
    private var slot: PageSlot? = null
    private var wait: Later.Cancel? = null

    val isThere get() = slot != null
    val page get() = slot?.page

    /** Not while another app is in front. */
    fun warmUp() {
        if (slot != null || !isFront()) return
        slot = Signposter.interval(Signposts.webViewWarmUp) { make() }
    }

    /** The warm view, if there is one. The next is made in a while, when nothing moves. */
    fun take(): PageSlot? {
        if (wait == null) again(0)
        return slot.also { slot = null }
    }

    private fun again(tries: Int) {
        wait = later.after(if (tries == 0) FixedChoices.rewarmDelay else FixedChoices.rewarmRetry) {
            wait = null
            if (isMoving() && tries < FixedChoices.rewarmRetries) again(tries + 1) else warmUp()
        }
    }

    /** Memory is short, or its process died. The next one is made after a tab took a view, not before. */
    fun drop() {
        wait?.cancel()
        wait = null
        slot?.close()
        slot = null
    }

    fun isOf(page: PageSlot) = page === slot
}
