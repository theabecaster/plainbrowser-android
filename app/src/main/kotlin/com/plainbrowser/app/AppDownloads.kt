package com.plainbrowser.app

import android.content.Context
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.storage.AppDatabase
import com.plainbrowser.core.storage.DownloadEntry
import com.plainbrowser.core.storage.clearDownloads
import com.plainbrowser.core.storage.deleteDownloads
import com.plainbrowser.core.storage.downloadEntries
import com.plainbrowser.core.storage.saveDownload
import com.plainbrowser.engine.web.DownloadEvents
import com.plainbrowser.engine.web.DownloadStore
import com.plainbrowser.engine.web.Downloads
import com.plainbrowser.engine.web.RunningDownloads
import com.plainbrowser.engine.web.UnseenWork
import com.plainbrowser.engine.web.WebDownloads
import com.plainbrowser.platform.android.DownloadJobs
import com.plainbrowser.platform.android.DownloadNotice
import com.plainbrowser.platform.android.SavedDownloads
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.R as Glyphs
import com.plainbrowser.ui.feature.sheets.downloadProgress
import java.util.UUID
import kotlinx.coroutines.CoroutineScope

/** The notification while files come, and the job that keeps Plain at work for them. */
internal suspend fun Downloads.tellPhone(context: Context, jobs: DownloadJobs) { runs.collect { jobs.show(it?.notice(context)) } }

internal fun Downloads.jobs(context: Context) = DownloadJobs(context, context.getString(Words.string.s_downloads_d5fdc1af), Glyphs.drawable.glyph_downloads, { it.forEach(::cancel) }, ::cancelAll)

private fun RunningDownloads.notice(context: Context): DownloadNotice {
    val cancel = when (files.size) {
        // What the list hides is nobody's to cancel from here.
        0 -> null
        1 -> Words.string.s_cancel_download_c0c05b34
        else -> Words.string.s_cancel_19766ed6
    }
    return DownloadNotice(name ?: context.getString(Words.string.s_downloads_d5fdc1af), bytes?.let { context.downloadProgress(it, size) }, percent, cancel?.let(context::getString), files)
}

/** The kept list, in Personal's database for all profiles, as on the iPhone. */
private class StoredDownloads(private val main: suspend () -> AppDatabase) : DownloadStore {
    override suspend fun entries() = main().downloadEntries()
    override suspend fun save(entry: DownloadEntry) = main().saveDownload(entry)
    override suspend fun delete(ids: Collection<UUID>) = main().deleteDownloads(ids)
    override suspend fun clear() = main().clearDownloads()
}

internal fun downloads(
    place: SavedDownloads, main: CoroutineScope, database: suspend () -> AppDatabase, source: WebDownloads, work: UnseenWork, isOpen: (TabID) -> Boolean, events: DownloadEvents,
) = Downloads(
    main, StoredDownloads(database), place, source, place::staging, work, events, isOpen,
)
