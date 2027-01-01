package com.plainbrowser.app

import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.storage.AppDatabase
import com.plainbrowser.core.storage.DownloadEntry
import com.plainbrowser.core.storage.clearDownloads
import com.plainbrowser.core.storage.deleteDownloads
import com.plainbrowser.core.storage.downloadEntries
import com.plainbrowser.core.storage.saveDownload
import com.plainbrowser.engine.web.Download
import com.plainbrowser.engine.web.DownloadEvents
import com.plainbrowser.engine.web.DownloadStore
import com.plainbrowser.engine.web.Downloads
import com.plainbrowser.engine.web.EnginePool
import com.plainbrowser.engine.web.UnseenWork
import com.plainbrowser.engine.web.WebDownloads
import com.plainbrowser.platform.android.SavedDownloads
import java.util.UUID
import kotlinx.coroutines.CoroutineScope

/** The kept list, in Personal's database for all profiles, as on the iPhone. */
private class StoredDownloads(private val main: suspend () -> AppDatabase) : DownloadStore {
    override suspend fun entries() = main().downloadEntries()
    override suspend fun save(entry: DownloadEntry) = main().saveDownload(entry)
    override suspend fun delete(ids: Collection<UUID>) = main().deleteDownloads(ids)
    override suspend fun clear() = main().clearDownloads()
}

/** @param pool hears what its tabs have on the way. The words for the person come with the list */
internal fun downloads(place: SavedDownloads, main: CoroutineScope, database: suspend () -> AppDatabase, source: WebDownloads, work: UnseenWork, isOpen: (TabID) -> Boolean, pool: EnginePool) = Downloads(
    main, StoredDownloads(database), place, source, place::staging, work,
    object : DownloadEvents {
        override fun started(download: Download) = pool.downloadsChanged()
        override fun ended(download: Download) {
            pool.downloadsChanged()
            if (download.state == Download.State.Finished) download.tab?.let(pool::fileCame)
        }
    }, isOpen,
)
