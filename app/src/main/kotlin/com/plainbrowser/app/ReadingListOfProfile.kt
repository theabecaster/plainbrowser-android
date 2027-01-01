package com.plainbrowser.app

import com.plainbrowser.core.storage.AppDatabase
import com.plainbrowser.core.storage.ReadingListItem
import com.plainbrowser.core.storage.markReadingListRead
import com.plainbrowser.core.storage.readingList
import com.plainbrowser.core.storage.readingListChanges
import com.plainbrowser.core.storage.removeReadingListItem
import com.plainbrowser.core.storage.setReadingListItemRead
import com.plainbrowser.ui.feature.sheets.ReadingListStore
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/** @param database null: the profile was deleted, and has no list */
internal class ReadingListOfProfile(private val database: suspend () -> AppDatabase?) : ReadingListStore {
    override suspend fun items(text: String, limit: Int): List<ReadingListItem> = database()?.readingList(text, limit).orEmpty()
    override suspend fun opened(url: String, date: Instant) { database()?.markReadingListRead(url, date) }
    override suspend fun setRead(id: Long, date: Instant?) { database()?.setReadingListItemRead(id, date) }
    override suspend fun remove(id: Long) { database()?.removeReadingListItem(id) }
    override fun changes(): Flow<Unit> = flow { database()?.let { emitAll(it.readingListChanges()) } }
}
