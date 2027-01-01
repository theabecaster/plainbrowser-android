package com.plainbrowser.app

import com.plainbrowser.core.browsercore.ChromeState
import com.plainbrowser.core.browsercore.LaunchHint
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.showsPrivate
import com.plainbrowser.core.storage.LaunchMemory
import com.plainbrowser.core.storage.LaunchRecord
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.completeWith

/**
 * Writes what each window shows, for the next start of the process (ShellUI/LaunchMemory.swift). One for the process: a write outlives its window. Main thread.
 *
 * @param memory made where [run] works, for it reads the disk
 * @param run gives the work to another thread, one after the other
 */
internal class LaunchRecords(memory: () -> LaunchMemory, private val run: (() -> Unit) -> Unit) {
    private val memory by lazy(memory)
    private var stop: (() -> Unit)? = null

    fun left(window: WindowID, record: LaunchRecord) = run { memory.write(window, record) }

    /** For Clear History and Data (`ClearedElsewhere.clearLaunchRecords`): behind every write that was asked for before. Throws when something is left. */
    suspend fun clear() {
        val done = CompletableDeferred<Unit>()
        run { val _ = done.completeWith(runCatching { memory.clear() }) }
        done.await()
    }

    /**
     * A page that is closed, or that private tabs took the place of, goes at once: the window may never be left. A store that takes another one's place has the
     * stored tabs, and says which pages were closed without a word here. What is written after this is newer, and stays.
     */
    fun follow(store: TabStore) {
        stop?.invoke()
        if (stop != null) {
            val open = store.tabs.keys.toSet()
            run { memory.forget { it !in open } }
        }
        stop = store.observe { _, change ->
            val closed = change.tabs.mapNotNullTo(HashSet()) { tab -> tab.id.takeIf { tab.closed && tab.before?.isPrivate == false && tab.before?.url != null } }
            if (closed.isNotEmpty()) run { memory.forget { it in closed } }
            for (window in change.windows) if (window.after?.showsPrivate == true && window.before?.showsPrivate != true) run { memory.turnedPrivate(window.id) }
        }
    }
}

/**
 * What the window shows as it is left. A split and the reader come back otherwise than a page looks, so they leave the search. Null: the stored tabs are not read yet, and what was written before still holds.
 *
 * @param isPrivate the mode of its screen, which stays private for a moment after the last private tab
 */
internal fun TabStore.launchRecord(window: WindowID, isLoaded: Boolean, isPrivate: Boolean, bar: ChromeState, isNotSecure: Boolean, now: Instant): LaunchRecord? {
    val tab = selectedTabID(window)?.let { tabs[it] }
    if (tab == null && !isLoaded) return null
    if (isPrivate || tab?.isPrivate == true) return LaunchRecord.Private
    val url = tab?.url?.takeIf { !bar.isReaderOpen && window(window)?.split(tab.id) == null } ?: return LaunchRecord.Search
    return LaunchRecord.LastTab(LaunchHint(tab.id, window, url = url, leftAt = now, canGoBack = bar.canGoBack, canGoForward = bar.canGoForward, others = bar.others, notSecure = isNotSecure))
}
