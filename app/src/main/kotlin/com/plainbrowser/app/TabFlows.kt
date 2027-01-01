package com.plainbrowser.app

import com.plainbrowser.core.browsercore.ClosedTabBatch
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.TabWindow
import com.plainbrowser.core.browsercore.WindowID
import java.lang.ref.WeakReference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The one place that turns what `TabStore` tells into flows (docs/plan/01, 2.3). Each gives what is true now at once, then the newest after each change;
 * whoever stopped listening and begins again gets the newest. Main thread.
 */
class TabFlows(private var store: TabStore) {
    /** Whoever listens, or may again, holds its flow. One that nobody holds is made anew when it is asked for. */
    private val windows = HashMap<WindowID, WeakReference<MutableStateFlow<TabWindow?>>>()
    internal val count get() = windows.size
    private val closed = MutableStateFlow(store.recentlyClosed)
    private var stop = observe()

    /** Of all windows, the newest last. */
    val recentlyClosed: StateFlow<List<ClosedTabBatch>> get() = closed

    private fun observe() = store.observe { store, change ->
        for (window in change.windows) windows[window.id]?.get()?.value = store.window(window.id)
        if (change.recentlyClosedChanged) closed.value = store.recentlyClosed
        if (change.windows.any { it.after == null }) windows.values.removeAll { it.get() == null }
    }

    /** Another store has taken the place of this one: the flows go on with it. */
    fun follow(next: TabStore) {
        stop()
        store = next
        stop = observe()
        for ((id, flow) in windows) flow.get()?.value = next.window(id)
        closed.value = next.recentlyClosed
    }

    /** Null while there is no such window. */
    fun window(id: WindowID): StateFlow<TabWindow?> =
        windows[id]?.get() ?: MutableStateFlow(store.window(id)).also { windows[id] = WeakReference(it) }

    /** The window's list in its order. It says nothing when something else of the window changed. */
    fun tabIDs(window: WindowID, isPrivate: Boolean): Flow<List<TabID>> =
        window(window).map { (if (isPrivate) it?.privateTabIDs else it?.tabIDs).orEmpty() }.distinctUntilChanged()
}
