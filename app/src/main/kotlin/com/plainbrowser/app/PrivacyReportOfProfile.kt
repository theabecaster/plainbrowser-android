package com.plainbrowser.app

import com.plainbrowser.core.browsercore.PrivacyReportSummary
import com.plainbrowser.core.storage.AppDatabase
import com.plainbrowser.core.storage.privacyReport
import com.plainbrowser.ui.feature.sheets.PrivacyReportStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * One profile's Privacy Report for its screen. What the pages told is written first: the page that the person looks at is in it.
 *
 * @param database null: the profile was deleted, and has no report
 */
internal class PrivacyReportOfProfile(private val settle: suspend () -> Unit, private val database: suspend () -> AppDatabase?) : PrivacyReportStore {
    override suspend fun report(): PrivacyReportSummary {
        settle()
        return database()?.privacyReport() ?: PrivacyReportSummary.empty
    }

    override fun changes(): Flow<Int> = flow { database()?.history?.let { emitAll(combine(it.deletes, it.trackerWrites) { deletes, _ -> deletes }) } ?: emit(0) }
}
