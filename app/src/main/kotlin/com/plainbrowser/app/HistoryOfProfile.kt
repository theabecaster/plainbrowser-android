package com.plainbrowser.app

import com.plainbrowser.core.storage.AppDatabase
import com.plainbrowser.core.storage.HistoryVisit
import com.plainbrowser.core.storage.historyChanges
import com.plainbrowser.core.storage.visits
import com.plainbrowser.ui.feature.sheets.HistoryStore
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * One profile's history for its screen (`ShellHistoryStore` in ShellUI/FeatureSheets.swift). What the pages told is written first: else a page of a moment ago would be
 * missing, and one still on its way could land after a delete and come back.
 *
 * @param database null: the profile was deleted, and has no history
 */
internal class HistoryOfProfile(private val settle: suspend () -> Unit, private val database: suspend () -> AppDatabase?) : HistoryStore {
    override suspend fun visits(text: String, limit: Int): List<HistoryVisit> = settled()?.visits(text, limit).orEmpty()
    override suspend fun delete(url: String) { settled()?.history?.deleteHistory(url) }
    override suspend fun clear(start: Instant?) { settled()?.history?.clearHistory(start) }

    override fun changes(): Flow<Unit> = flow { database()?.let { emitAll(it.historyChanges()) } }

    private suspend fun settled(): AppDatabase? {
        settle()
        return database()
    }
}
