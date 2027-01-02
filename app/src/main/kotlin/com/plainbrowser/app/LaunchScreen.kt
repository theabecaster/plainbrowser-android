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
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * What a window shows before anything is read from the store (docs/plan/01, 2.3, "First frame"), and when its launch is over. Android's own
 * splash stands until the first window has drawn. Main thread.
 *
 * @param P a picture that can be drawn at once
 * @param saved what Android kept of the window. Of one that showed private tabs nothing is read, not even whether there is something
 * @param besideSearch what else a start that opens the search reads, on a thread of its own: neither the picture nor the first frame waits for it
 * @param run gives each of the two readings to another thread
 */
internal class LaunchScreen<P : Any>(
    private val intervals: LaunchIntervals, window: WindowID?, private val isPrivate: Boolean, memory: () -> LaunchMemory, decode: (File) -> P?,
    now: Instant = Clock.System.now(), besideSearch: () -> Unit = {}, run: (() -> Unit) -> Unit = { val _ = thread(name = "launch", block = it) },
) {
    private val record = EarlyResult<LaunchRecord>()
    private val decoded = EarlyResult<P>()
    private var isDrawn = false
    private var isSettled = false
    private var hasKeys = false
    private var awaitsKeys = true
    /** The search was opened. An Activity made anew does not open it once more: the person may have closed it. */
    var hasOpenedSearch = false
        private set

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
                val hint = (said as? LaunchRecord.LastTab)?.hint
                if (said != LaunchRecord.Private && LaunchRules.opening(hint, now) != OpeningScreen.LastTab) run {
                    // Without it the search opens all the same.
                    try { besideSearch() } catch (_: Exception) { }
                }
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

    /** What was typed comes back into the field. A search over a page is a new one: it begins empty. */
    val keepsWords get() = said == LaunchRecord.Search

    /** Right before the first frame: the picture, if it is there or comes in time. A later one goes to [late], on the thread that decoded it. */
    fun picture(wait: Duration = FixedChoices.launchPictureWait, late: (P) -> Unit): P? {
        val shown = decoded.take(wait)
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
        hasOpenedSearch = true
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

/**
 * The launch of each window, decided once: the first time that this process makes its Activity, and the same one for an Activity made anew before it is over.
 * Only the first window of the process is measured.
 *
 * @param measured the launch of the process
 */
internal class LaunchScreens<P : Any>(private val measured: LaunchIntervals, private val make: (LaunchIntervals, saved: WindowID?, isPrivate: Boolean) -> LaunchScreen<P>) {
    private val decided = HashSet<WindowID>()
    private val underWay = HashMap<WindowID, LaunchScreen<P>>()

    /**
     * Null: the window has no launch, or none any more.
     *
     * @param kept nothing: only the first window of the process is taken for the one that was left last. Another window's: this one is new, and has no record
     * @param hasCommand a link opens its own page: the last tab, its picture or the field would only flash before it
     */
    fun of(window: WindowID, kept: Kept, isPrivate: Boolean, hasCommand: Boolean): LaunchScreen<P>? {
        val isFirst = decided.isEmpty()
        val isNew = decided.add(window)
        if (hasCommand) {
            underWay -= window
            if (isFirst) measured.withoutWindow()
            return null
        }
        if (!isNew) return underWay[window]
        if (kept == Kept.Anothers || !isFirst && kept == Kept.Nothing) {
            if (isFirst) measured.withoutWindow()
            return null
        }
        if (isFirst) measured.windowComes()
        return make(if (isFirst) measured else LaunchIntervals().apply { withoutWindow() }, window.takeIf { kept == Kept.Own }, isPrivate).also { underWay[window] = it }
    }

    fun ended(window: WindowID) { underWay -= window }
}

private val OpeningScreen.launchLabel get() = when (this) {
    OpeningScreen.Search -> LaunchLabel.search
    OpeningScreen.LastTab -> LaunchLabel.lastTab
    OpeningScreen.SearchOverLastTab -> LaunchLabel.searchOverLastTab
}
