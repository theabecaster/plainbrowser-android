package com.plainbrowser.core.browsercore

/**
 * What the focused field means while it opened on a page's address (docs/decisions.md of the iPhone app, "The page's address in the field").
 *
 * The field opens with the address, all selected, and the first change decides: one that replaces the whole address is a new query, one that
 * changes part of it edits this page. Both load in the same tab; the intent decides only whether Copy and the field's hint still stand for the
 * page. Later, a change over the whole text is a new query again.
 */
enum class AddressFieldIntent {
    /** The field holds the page's address as it opened. Copy shows inside it; Return loads it again. */
    PageAddress,
    /** A new query replaced the address. */
    NewQuery,
    /** Part of the address changed. */
    EditAddress;

    /**
     * The intent after one change: [start] until [end] of a text of [length] was replaced, which made [result]. [pageAddress] is the address the
     * field opened with. Places are counted in UTF-16 units, as Kotlin counts them.
     */
    fun after(start: Int, end: Int, length: Int, result: String, pageAddress: String): AddressFieldIntent = when {
        // Cleared: what comes next is new.
        result.isEmpty() -> NewQuery
        // Back to the address exactly (an undo): untouched again.
        sameText(result, pageAddress) -> PageAddress
        start <= 0 && end >= length -> NewQuery
        this == PageAddress -> EditAddress
        else -> this
    }
}
