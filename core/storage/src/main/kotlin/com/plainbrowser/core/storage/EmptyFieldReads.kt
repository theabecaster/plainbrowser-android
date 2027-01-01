package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.AddressBarSuggestions
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.sqlite.observe
import kotlinx.coroutines.flow.Flow

/** A page that a profile keeps, as the empty address field offers it. */
data class KeptPage(val url: String, val title: String?) {
    override fun toString() = "KeptPage"
}

/**
 * What a profile has for the address field before anything is typed (ShellUI/AddressBarData.swift, `FocusContent`).
 *
 * @property recent newest first, one for each address, and never a favorite: a page is in one place only. Of these the first [RECENT] are offered; by the others an open
 *   field knows what a delete left
 * @property unread of the Reading List, the last saved first
 */
data class EmptyFieldContent(val favorites: List<KeptPage>, val recent: List<KeptPage>, val unread: List<KeptPage>) {
    override fun toString() = "EmptyFieldContent"

    companion object {
        /** One more than it shows: the page on the screen is among them, and is left out. */
        const val RECENT = FixedChoices.focusRecentPages + 1
        const val READ = RECENT + FixedChoices.maxPageSuggestions
        val Empty = EmptyFieldContent(emptyList(), emptyList(), emptyList())
    }
}

/** All of it is read from one state of the database. Visits that are not written yet are missing. */
suspend fun AppDatabase.emptyFieldContent(): EmptyFieldContent = writer.read { db ->
    val favorites = Favorite.inOrder(db).map { KeptPage(it.url, it.title) }
    val keys = favorites.mapTo(HashSet()) { AddressBarSuggestions.addressKey(it.url) }
    EmptyFieldContent(
        favorites,
        recentPages(db, EmptyFieldContent.READ).filter { AddressBarSuggestions.addressKey(it.url) !in keys }
            .map { KeptPage(it.url, it.title) },
        newestSaved(db, FixedChoices.focusReadingList).filter { !it.isRead }.map { KeptPage(it.url, it.title) },
    )
}

/** Once at the start, then after each change that [emptyFieldContent] may show. */
fun AppDatabase.emptyFieldChanges(): Flow<Unit> = writer.observe(setOf("favorite", "historyVisit", "readingListItem")) {}
