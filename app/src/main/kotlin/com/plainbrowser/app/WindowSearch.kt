package com.plainbrowser.app

import com.plainbrowser.core.browsercore.AddressBarSuggestion
import com.plainbrowser.core.browsercore.OpenTabSearch
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.core.storage.AddressBarCandidates
import com.plainbrowser.ui.shell.FoundRows
import com.plainbrowser.ui.shell.SearchRow
import com.plainbrowser.ui.shell.SearchSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** What a row does to the window. */
internal interface SearchPlaces {
    /** Goes to [address]. @param learned the text that it was picked for; null teaches the field nothing */
    fun load(address: String, learned: String?)
    /** Goes to the results of the chosen engine. */
    fun search(words: String)
    /** Nothing is in the tab, and nothing is on its way to it. */
    fun isEmpty(tab: TabID): Boolean
    /** Brings that window to the front. False: it has no Activity. */
    fun comeForward(window: WindowID): Boolean
    fun nothingThere()
    /** The other window is not there. */
    fun windowIsGone()
}

/**
 * What one window's field finds on this phone, and where its rows lead (iOS: `queryChanged` and `BrowserViewController+TabFind`). On the main thread.
 *
 * @param readAhead makes a profile's pages quick to find; nobody waits for it
 */
internal class WindowSearch(
    private val window: WindowID, private val isPrivate: () -> Boolean, private val store: () -> TabStore, private val scope: CoroutineScope,
    read: suspend (ProfileID, String) -> AddressBarCandidates?, private val readAhead: suspend (ProfileID) -> Unit, private val places: SearchPlaces,
    private val folding: CoroutineDispatcher = Dispatchers.Default, private val reminder: ReminderRow? = null,
    private val answer: (FoundRows) -> Unit,
) : SearchSource {
    private val local = LocalPages(scope, read)
    private var tabs: OpenTabRows? = null
    private var leave: (() -> Unit)? = null
    private var ahead: Job? = null

    private var typed: String? = null
    private var matches = emptyList<OpenTabSearch.Match>()
    /** Null: the answer for [typed] is on its way. */
    private var pages: List<AddressBarSuggestion>? = null

    override val untyped get() = listOfNotNull(reminder?.row) + untypedOfBuild()

    override fun opened(comesBack: Boolean) {
        hasLeft = false
        follow()
        reminder?.opened(comesBack)
        val profile = store().profileID(window)
        ahead?.cancel()
        ahead = scope.launch {
            // A database that cannot be read has no pages: the search says so.
            try { readAhead(profile) } catch (stopped: CancellationException) { throw stopped } catch (_: Exception) { }
        }
    }

    /** The stored tabs were read, and another store has them. */
    fun storeChanged() {
        if (tabs == null) return
        follow()
        typed?.let(::find)
    }

    private fun follow() {
        leave?.invoke()
        tabs?.close()
        val store = store()
        val rows = OpenTabRows(store, window, scope, folding, ::tabsTurned)
        tabs = rows
        rows.open(isPrivate())
        leave = store.observe { _, _ -> rows.tabsChanged() }
    }

    override fun find(typed: String) {
        reminder?.over()
        this.typed = typed
        pages = null
        matches = Signposter.interval(Signposts.tabSearchMatch) { tabs?.matches(typed).orEmpty() }
        local.ask(typed, store().profileID(window)) {
            pages = it
            tell()
        }
    }

    private fun tabsTurned() {
        matches = tabs?.matches(typed ?: return).orEmpty()
        tell()
    }

    private fun tell() { answer(FoundRows(typed ?: return, matches, pages ?: return)) }

    override fun stop() {
        typed = null
        pages = null
        matches = emptyList()
        local.stop()
        // It listens for the last text else.
        val _ = tabs?.matches("")
    }

    override fun closed() {
        // The view tells of its field only once the next one may have it.
        if (!hasLeft) reminder?.fieldClosed()
        stopAll()
    }

    private var hasLeft = false

    /** The window's view goes, with its Activity or for another one in it, and its field may come back in another one. */
    fun end() {
        hasLeft = true
        stopAll()
    }

    private fun stopAll() {
        stop()
        ahead?.cancel()
        ahead = null
        tabs?.close()
        tabs = null
        leave?.invoke()
        leave = null
    }

    override fun pick(row: SearchRow, typed: String?): Boolean {
        when (row) {
            // The field waits for the way back.
            is SearchRow.DefaultBrowser -> {
                reminder?.picked()
                return false
            }
            is SearchRow.OpenTab -> return switchTo(row.tab)
            is SearchRow.Suggested -> when (val it = row.suggestion) {
                // A private tab teaches the field nothing.
                is AddressBarSuggestion.Page -> places.load(it.url, typed.takeIf { !isPrivate() })
                is AddressBarSuggestion.Search -> places.search(it.text)
            }
        }
        return true
    }

    override fun dismiss(row: SearchRow) { if (row is SearchRow.DefaultBrowser) reminder?.dismissed() }

    private enum class Switched { Gone, Here, Window }

    /** Looked for once more: it may have closed, or gone to another list, since its row was shown. */
    private fun switchTo(tab: OpenTabSearch.Candidate): Boolean {
        val store = store()
        val now = tabs?.stillOffered(tab)
        val home = now?.let { store.windowID(it.id) }
        if (now == null || home == null) {
            Signposter.event(Signposts.tabSearchSwitch, Switched.Gone)
            places.nothingThere()
            return false
        }
        if (now.isInOtherWindow) {
            Signposter.event(Signposts.tabSearchSwitch, Switched.Window)
            store.select(now.id)
            if (!places.comeForward(home)) places.windowIsGone()
            return true
        }
        Signposter.event(Signposts.tabSearchSwitch, Switched.Here)
        // A new tab that nothing came into goes. The empty half of a split stays with its split.
        val left = store.selectedTabID(window)?.takeIf { places.isEmpty(it) && store.window(window)?.split(it) == null && it !in store.emptyHalfTabIDs }
        store.select(now.id)
        if (left != null && store.selectedTabID(window) == now.id && !store.isOnScreen(left)) store.discard(left)
        return true
    }
}
