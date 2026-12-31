package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.PrivateLock
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.TabStoreChange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Joins the private tabs' files and their lock to [app] (iOS: `PrivateTabsKeeper`, and `AppStores`' part in it). Made right after [app], before its first read,
 * on the main thread. From then on every change of a private tab is written, and what comes back is behind the lock before anybody hears of it.
 */
class PrivateTabsKeeper(private val scope: CoroutineScope, private val app: AppTabs, private val files: PrivateTabsFiles, private val lock: PrivateLock) {
    private var watched: TabStore? = null
    private var unwatch: () -> Unit = {}

    /** What only comes back is on the disk already. */
    private var isRestoring = false

    init {
        app.privateTabs = files
        app.restorePrivate = { isLate, restore ->
            val may = !isLate || lock.mayRestoreLate
            if (may) {
                isRestoring = true
                try { lock.restoring(restore) } finally { isRestoring = false }
            }
            may
        }
        watch(app.store)
    }

    /** At each `AppTabs.onLoaded`: the store is another one then. */
    fun watch(store: TabStore) {
        if (store === watched) return
        unwatch()
        watched = store
        unwatch = store.observe { _, change ->
            if (isRestoring || !change.touchesPrivate) return@observe
            // While somebody is in a private tab the phone is unlocked. A moment later it may not be.
            val _ = scope.launch { files.prepare() }
            app.privateTabsChanged()
        }
    }
}

/** What the file holds of them is another now. A window that comes or goes without private tabs says nothing about them, and asks for no key. */
private val TabStoreChange.touchesPrivate: Boolean
    get() = tabs.any { (it.after ?: it.before)?.isPrivate == true && (it.opened || it.closed || it.pageChanged) } ||
        windows.any { window ->
            (window.privateTabsChanged || window.splitsChanged) && listOf(window.before, window.after).any { it?.privateTabIDs.orEmpty().isNotEmpty() }
        }

/** Whether any private tab has an address. One that shows an address before its page is there the engine knows of. */
val TabStore.hasPrivatePages: Boolean get() = windows.any { window -> window.privateTabIDs.any { tabs[it]?.url != null } }
