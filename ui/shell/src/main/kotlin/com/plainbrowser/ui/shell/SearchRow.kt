package com.plainbrowser.ui.shell

import com.plainbrowser.core.browsercore.AddressBarSuggestion
import com.plainbrowser.core.browsercore.AddressBarSuggestions
import com.plainbrowser.core.browsercore.InlineCompletion
import com.plainbrowser.core.browsercore.OpenTabSearch
import com.plainbrowser.core.browsercore.OpenTabSuggestions
import java.util.UUID

/** What one row under the field offers. */
sealed interface SearchRow {
    /** What makes two rows the same from one list to the next (`SuggestionRow.identity`): a page's address, a tab, or a search in letters of any size. */
    val identity: String

    data class Suggested(val suggestion: AddressBarSuggestion) : SearchRow {
        override val identity = when (suggestion) {
            is AddressBarSuggestion.Page -> "page " + AddressBarSuggestions.addressKey(suggestion.url)
            is AddressBarSuggestion.Search -> "search " + suggestion.text.lowercase()
        }
    }

    data class OpenTab(val tab: OpenTabSearch.Candidate) : SearchRow {
        override val identity = "tab ${tab.id}"
    }

    /** The reminder to make Plain the default browser, and its answer. Both are one row, in one place. */
    data class DefaultBrowser(val isDone: Boolean) : SearchRow {
        override val identity get() = "default browser"
    }

    /**
     * A close that can be taken back.
     *
     * @property url of its first tab, as [title] is
     * @property count how many tabs it holds
     */
    data class Closed(val batch: UUID, val url: String?, val title: String?, val count: Int) : SearchRow {
        override val identity get() = "closed $batch"
        override fun toString() = "Closed"
    }

    /** Says what will stand here, while nothing does. It leads nowhere. */
    data class Hint(val isPrivate: Boolean) : SearchRow {
        override val identity get() = "hint"
    }
}

internal val SearchRow.address
    get() = when (this) {
        is SearchRow.DefaultBrowser, is SearchRow.Closed, is SearchRow.Hint -> null
        is SearchRow.OpenTab -> tab.url
        is SearchRow.Suggested -> (suggestion as? AddressBarSuggestion.Page)?.url
    }

/** What a window found for [typed]. */
class FoundRows(val typed: String, val tabs: List<OpenTabSearch.Match>, val suggestions: List<AddressBarSuggestion>) {
    override fun toString() = "FoundRows"

    /** The tabs first, then the suggestions once those took their places. The row of the completion, [leading] its address, goes nearest the field. */
    private fun rows(leading: String?): List<SearchRow> {
        val merged = OpenTabSuggestions.merge(tabs, suggestions)
        val rows = merged.tabs.map { SearchRow.OpenTab(it.candidate) } + merged.rest.map { SearchRow.Suggested(it) }
        val at = if (leading == null) -1 else rows.indexOfFirst { row -> row.address?.let(AddressBarSuggestions::addressKey) == leading }
        return if (at <= 0) rows else listOf(rows[at]) + rows.subList(0, at) + rows.subList(at + 1, rows.size)
    }

    /**
     * The rows, with the completion that they give the field (`queryChanged`): the row nearest the field and what Return opens are always the same page.
     *
     * @param isPrivate the field's: what stands in a private tab alone is never completed
     */
    fun rows(completions: InlineCompletionController, isPrivate: Boolean): List<SearchRow> {
        val pages = suggestions.mapNotNull { (it as? AddressBarSuggestion.Page)?.url }
        val found = InlineCompletion.make(typed, pages, if (isPrivate) emptyList() else tabs.map { it.candidate.url })
        val rows = rows(found?.key)
        // A tab kept in the page's place may have another scheme, or `www.`: that is not the page.
        val isSame = found != null && rows.firstOrNull()?.address?.substringBefore('#') == found.url.substringBefore('#')
        val shown = completions.offer(found.takeIf { isSame }, typed)
        return if (found == null || shown != null) rows else rows(null)
    }
}

/** Where the rows come from, and where they lead. The window does it. */
interface SearchSource {
    /** What stands under the field while nothing is typed. [BrowserScreen.untypedChanged] tells of another. */
    val untyped: List<SearchRow>
    /** They stand over [untyped], and change with it. */
    val favorites: List<AddressBarSuggestion.Page> get() = emptyList()
    fun editFavorites() = Unit
    /** The field opens, and [untyped] is asked for next. @param comesBack it was open when the view before this one went */
    fun opened(comesBack: Boolean)
    /** Another text stands in the field. It is answered with [BrowserScreen.found], also again when other tabs match it. */
    fun find(typed: String)
    /** Nothing is typed any more. */
    fun stop()
    /** The field listens. What [untyped] has for somebody with nothing to do goes. */
    fun listens() = Unit
    /** The field closed. */
    fun closed()
    /**
     * A row was taken, or the completion's page.
     *
     * @param typed what stood in the field; null when that was the page's own address
     * @return false: the field stays, because the row leads out of Plain or to what is not there any more
     */
    fun pick(row: SearchRow, typed: String?): Boolean
    /** A row's own Close was pressed. The field stays. */
    fun dismiss(row: SearchRow)
}
