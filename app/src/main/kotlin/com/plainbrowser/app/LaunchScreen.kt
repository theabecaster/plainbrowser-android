package com.plainbrowser.app

import com.plainbrowser.core.browsercore.EarlyResult
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.LaunchHint
import com.plainbrowser.core.browsercore.LaunchRules
import com.plainbrowser.core.browsercore.OpeningScreen
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.signposts.LaunchIntervals
import com.plainbrowser.core.signposts.LaunchLabel
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.core.storage.LaunchMemory
import com.plainbrowser.core.storage.LaunchRecord
import java.io.File
import kotlin.concurrent.thread
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * What the first window of a process shows before anything is read from the store (docs/plan/01, 2.3, "First frame"), and when its launch is over. Android's own
 * splash stands until this window has drawn. Main thread.
 *
 * @param P a picture that can be drawn at once
 * @param saved what Android kept of the window. Of one that showed private tabs nothing is read, not even whether there is something
 * @param run gives the reading to another thread
 */
internal class LaunchScreen<P : Any>(
    private val intervals: LaunchIntervals, window: WindowID?, private val isPrivate: Boolean, memory: () -> LaunchMemory, decode: (File) -> P?,
    now: Instant = Clock.System.now(), run: (() -> Unit) -> Unit = { val _ = thread(name = "launch", block = it) },
) {
    private val record = EarlyResult<LaunchRecord>()
    private val decoded = EarlyResult<P>()
    private var isDrawn = false
    private var isSettled = false
    private var hasKeys = false
    private var awaitsKeys = true

    init {
        if (isPrivate) {
            record.give(LaunchRecord.Private)
            decoded.give(null)
        } else run {
            var found: P? = null
            try {
                val kept = memory()
                val said = kept.read(window)
                record.give(said)
                if (said is LaunchRecord.LastTab) found = kept.picture(said.hint)?.let { file -> Signposter.interval(Signposts.launchPictureDecode) { decode(file) } }
            } catch (_: Exception) {
                // A memory that cannot be read is none.
            }
            // Whoever waits gets an answer. After the first one these change nothing.
            record.give(LaunchRecord.Search)
            decoded.give(found)
        }
    }

    private val read: LaunchRecord? = record.take(FixedChoices.launchPictureWait)
    private val said = read ?: LaunchRecord.Search

    /** The first frame went without something that was still being read. Only tests ask: they cannot tell it from a frame that is wrong. */
    @Volatile var isLate = read == null
        private set

    /** Bare Coal: private tabs were here. Whether they still are is known once the stored tabs are. */
    val isCoal get() = said == LaunchRecord.Private

    /** The tab whose place the picture takes. */
    val hint: LaunchHint? = (said as? LaunchRecord.LastTab)?.hint

    private val opening = LaunchRules.opening(hint, now)

    /** The field gets the keys before anything is drawn. Not on Coal: nobody types into a window whose mode is not known. */
    val opensToSearch get() = opening != OpeningScreen.LastTab && !isCoal

    /** Right before the first frame: the picture, if it is there or comes in time. A later one goes to [late], on the thread that decoded it. */
    fun picture(late: (P) -> Unit): P? {
        val shown = decoded.take(FixedChoices.launchPictureWait)
        if (shown == null) decoded.whenThere {
            if (it == null) return@whenThere
            isLate = true
            late(it)
        }
        return shown
    }

    // --- The end of the launch ---

    fun firstFrame() {
        intervals.firstFrame()
        isDrawn = true
        look()
    }

    /** The search is shown. @param opens opens the field, and says whether it is open: a sheet that comes back keeps it closed, and then nobody waits for its keys. */
    fun search(opens: () -> Boolean) {
        awaitsKeys = opens()
        look()
    }

    /** Whether the field has the keys, in a window that has them. */
    fun keys(hasThem: Boolean) {
        hasKeys = hasThem
        look()
    }

    /** The stored tabs are read, or cannot be. [selected] is this window's tab. */
    fun settled() {
        isSettled = true
        look()
    }

    private fun look() {
        if (!isDrawn) return
        val isTyping = hasKeys || !awaitsKeys
        val isReady = if (isCoal) isSettled && isTyping else !opensToSearch || isTyping
        if (isReady) intervals.ready(opening.launchLabel)
    }

    /** Whether the picture still stands for the page on the screen. */
    fun isOf(tab: TabID?) = hint != null && hint.tabID == tab
}

private val OpeningScreen.launchLabel get() = when (this) {
    OpeningScreen.Search -> LaunchLabel.search
    OpeningScreen.LastTab -> LaunchLabel.lastTab
    OpeningScreen.SearchOverLastTab -> LaunchLabel.searchOverLastTab
}
