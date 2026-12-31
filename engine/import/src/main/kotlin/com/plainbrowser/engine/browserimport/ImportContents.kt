package com.plainbrowser.engine.browserimport

import com.plainbrowser.core.storage.ImportedFavorite
import com.plainbrowser.core.storage.ImportedPage
import com.plainbrowser.core.storage.ImportedReadingItem
import java.text.Normalizer

/** Why a file could not be imported. */
enum class ImportFailure {
    /** No file that Plain understands, or a damaged one. */
    Unreadable,

    /** Over Plain's limits (`importMaxEntryBytes`, `importMaxTotalBytes`, `importMaxKeptBytes`). */
    TooLarge,

    /** Read, but with nothing in it that Plain imports (passwords only, an empty export). */
    NothingToImport,
}

class ImportException(val failure: ImportFailure) : Exception(failure.name)

/** The history of one profile of the other browser: Safari exports one file for each. */
data class HistorySource(
    val id: Int,
    /** The other browser's profile, from the file's name; null for its default profile, or for a file with no name to go by. */
    val name: String?,
    val pages: List<ImportedPage>,
) {
    override fun toString() = "HistorySource"
}

/** What the picked files hold, ready to import. */
data class ImportContents(
    val favorites: List<ImportedFavorite> = emptyList(),
    val readingList: List<ImportedReadingItem> = emptyList(),
    /** One for each history file. With several the person picks one. */
    val historySources: List<HistorySource> = emptyList(),
) {
    override fun toString() = "ImportContents"

    val isEmpty: Boolean get() = favorites.isEmpty() && readingList.isEmpty() && historySources.all { it.pages.isEmpty() }

    /** The history to import when nobody picks: that of the profile with the name of Plain's own, else of the default profile, else the first. */
    fun defaultHistorySource(profileName: String?): Int? {
        val named = profileName?.let { wanted -> historySources.find { source -> source.name?.let(::spelling) == spelling(wanted) } }
        return (named ?: historySources.find { it.name == null } ?: historySources.firstOrNull())?.id
    }

    /** Without capitals and the wide letters of East Asian keyboards, as `localizedCaseInsensitiveCompare` compares. Accents count. */
    private fun spelling(name: String) = Normalizer.normalize(name, Normalizer.Form.NFKC).lowercase()

    fun history(source: Int?): List<ImportedPage> = historySources.find { it.id == source }?.pages.orEmpty()
}

/** What an import added; the rest of each kind was there already. */
data class ImportResult(
    val favorites: Int = 0,
    val historyPages: Int = 0,
    val readingList: Int = 0,
    /** How much the files held. */
    val offered: Int = 0,
    /** Ended early: the person stopped it, or history was deleted meanwhile ([historyCleared]). */
    val stopped: Boolean = false,
    val historyCleared: Boolean = false,
    /** New favorites that `importMaxFavorites` left out. */
    val overLimit: Int = 0,
) {
    val added: Int get() = favorites + historyPages + readingList
}
