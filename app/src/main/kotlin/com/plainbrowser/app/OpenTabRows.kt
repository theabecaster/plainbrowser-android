package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.OpenTabSearch
import com.plainbrowser.core.browsercore.TabEntry
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.WindowID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The open tabs that match what is typed in one window's field (iOS: `BrowserViewController+TabFind`). On the main thread. A key only compares words: those of a new or
 * changed tab are folded on [folding], and [changed] tells when other tabs match than those last answered.
 */
class OpenTabRows(
    private val store: TabStore, private val window: WindowID, private val scope: CoroutineScope, private val folding: CoroutineDispatcher = Dispatchers.Default,
    private val changed: () -> Unit,
) {
    private class Field(val isPrivate: Boolean) {
        val index = OpenTabSearch.Index()
        var typed = ""
        var shown = emptyList<OpenTabSearch.Candidate>()
        var folding: Job? = null
    }

    private var field: Field? = null

    /** The field opens: its words are folded ahead of the first key. */
    fun open(isPrivate: Boolean) {
        field = Field(isPrivate)
        fold()
    }

    /** With it go the words, a private tab's too. */
    fun close() {
        field?.folding?.cancel()
        field = null
    }

    fun matches(typed: String): List<OpenTabSearch.Match> {
        val field = field ?: return emptyList()
        field.typed = typed
        val found = found(field)
        field.shown = found.map { it.candidate }
        fold()
        return found
    }

    /** A tab opened, closed, or has another title or address. */
    fun tabsChanged() {
        tellIfOthers()
        fold()
    }

    /** Null when that tab closed or moved out of reach since its row was shown. */
    fun stillOffered(tab: OpenTabSearch.Candidate): OpenTabSearch.Candidate? = field?.let { candidates(it.isPrivate) }?.find { it.id == tab.id }

    private fun found(field: Field) =
        field.index.matches(OpenTabSearch.Query(field.typed), candidates(field.isPrivate), FixedChoices.maxTabSuggestions, foldsMissing = false)

    private fun tellIfOthers() {
        val field = field ?: return
        if (field.typed.isNotEmpty() && found(field).map { it.candidate } != field.shown) changed()
    }

    /** One at a time; what changed meanwhile is folded right after. */
    private fun fold() {
        val field = field ?: return
        if (field.folding?.isActive == true) return
        val stale = field.index.stale(candidates(field.isPrivate))
        if (stale.isEmpty()) return
        field.folding = scope.launch {
            val warmed = withContext(folding) { OpenTabSearch.Index.warmed(stale) }
            field.index.adopt(warmed, candidates(field.isPrivate))
            field.folding = null
            tellIfOthers()
            fold()
        }
    }

    /** A private field finds the private tabs of its own window alone, a regular one those of its profile in every window, and none that is on the screen here. */
    private fun candidates(isPrivate: Boolean): List<OpenTabSearch.Candidate> {
        val here = store.window(window) ?: return emptyList()
        fun of(tabs: List<TabEntry>, isElsewhere: Boolean) = tabs.mapNotNull { tab ->
            val url = tab.url
            if (url == null || tab.id in here.panes) null else OpenTabSearch.Candidate(tab.id, url, tab.title, tab.lastActiveAt, isElsewhere)
        }
        if (isPrivate) return of(store.tabs(window, isPrivate = true), isElsewhere = false)
        return of(store.tabs(window), isElsewhere = false) +
            store.windows.filter { it.id != window && it.profileID == here.profileID }.flatMap { of(store.tabs(it.id), isElsewhere = true) }
    }
}
