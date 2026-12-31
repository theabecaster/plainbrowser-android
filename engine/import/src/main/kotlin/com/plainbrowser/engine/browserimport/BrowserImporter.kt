package com.plainbrowser.engine.browserimport

import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.core.storage.AppDatabase
import com.plainbrowser.core.storage.ImportWrite
import com.plainbrowser.core.storage.importFavorites
import com.plainbrowser.core.storage.importGeneration
import com.plainbrowser.core.storage.importHistory
import com.plainbrowser.core.storage.importReadingList

/**
 * Writes [ImportContents] into one profile's database: favorites, the reading list, then history, which takes long and goes in batches (iOS:
 * BrowserImport/BrowserImporter.swift). Never into private tabs, which have no database.
 */
object BrowserImporter {
    /**
     * [historySource] is the history file to import ([ImportContents.defaultHistorySource]). [progress] hears the share that is done, 0 to 1, after each
     * batch. When [isStopped] says that the person stopped it, or history is deleted meanwhile, it ends early with what was written by then, which
     * the result tells. A cancel of the coroutine leaves the same behind and tells nobody. A failure of the database throws.
     */
    suspend fun run(
        contents: ImportContents, historySource: Int?, database: AppDatabase, isStopped: () -> Boolean = { false }, progress: (Double) -> Unit = {},
    ): ImportResult = Signposter.interval(Signposts.importWrite) {
        val history = contents.history(historySource)
        val offered = contents.favorites.size + contents.readingList.size + history.size
        fun tell(done: Int) = progress(done.toDouble() / maxOf(1, offered))
        // From the start: a delete while the favorites are written stops the history too.
        val generation = database.importGeneration()
        val nothing = ImportResult(offered = offered)
        if (isStopped()) return@interval nothing.stoppedBy(ImportWrite.Stop.CANCELLED)

        val favorites = database.importFavorites(contents.favorites)
        val withFavorites = nothing.copy(favorites = favorites.added, overLimit = favorites.overLimit)
        tell(contents.favorites.size)

        val readingList = database.importReadingList(contents.readingList, isStopped)
        val withReadingList = withFavorites.copy(readingList = readingList.added)
        readingList.stop?.let { return@interval withReadingList.stoppedBy(it) }
        val before = contents.favorites.size + contents.readingList.size
        tell(before)

        val pages = database.importHistory(history, generation, isStopped) { tell(before + it) }
        withReadingList.copy(historyPages = pages.added).stoppedBy(pages.stop)
    }.also { Signposter.event(Signposts.importDone) }

    private fun ImportResult.stoppedBy(stop: ImportWrite.Stop?) =
        copy(stopped = stop != null, historyCleared = stop == ImportWrite.Stop.HISTORY_CLEARED)
}
