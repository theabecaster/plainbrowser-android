package com.plainbrowser.app

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.os.StrictMode
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.downloadQuestionDelay
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.core.storage.DownloadEntry.SystemFile
import com.plainbrowser.engine.web.Download
import com.plainbrowser.engine.web.DownloadEvents
import com.plainbrowser.engine.web.Downloads
import com.plainbrowser.engine.web.EnginePool
import com.plainbrowser.platform.android.SavedDownloads
import com.plainbrowser.platform.android.SystemAccess
import com.plainbrowser.ui.designsystem.Haptics
import com.plainbrowser.ui.feature.sheets.DownloadActions
import com.plainbrowser.ui.feature.sheets.DownloadLine
import com.plainbrowser.ui.feature.sheets.DownloadList
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.launch

/** Tells of each download where it was begun: its tab may be closed when it ends. */
internal class DownloadNews(
    private val pool: EnginePool, private val main: CoroutineScope, private val windowOf: (TabID) -> WindowID?, up: WindowsUp, access: () -> SystemAccess, private val live: (WindowID) -> BrowserActivity?,
) : DownloadEvents {
    private val running = HashMap<UUID, WindowID?>()
    private val notices = NoticesQuestion(main, up, { live(it)?.noticesState(access()) }) { live(it)?.askForNotices(access()) }

    override fun started(download: Download) {
        pool.downloadsChanged()
        val window = download.tab?.let(windowOf)
        running[download.id] = window
        // A small file ends first. Its end is then all that is felt, and a question about notices would lie over the word of it.
        val _ = main.launch {
            delay(FixedChoices.hapticDownloadStartDelay)
            if (download.id in running) Haptics.play(HapticKind.Tap)
        }
        val _ = main.launch {
            delay(FixedChoices.downloadQuestionDelay)
            if (download.id in running) window?.let(notices::wantedIn)
        }
    }

    override fun ended(download: Download) {
        pool.downloadsChanged()
        val window = if (download.id in running) running.remove(download.id) else download.tab?.let(windowOf)
        window?.takeIf { it !in running.values }?.let(notices::doneIn)
        if (download.state == Download.State.Finished) download.tab?.let(pool::fileCame)
        window?.let(live)?.says(download)
    }
}

/** Whether a screen may still tell of the end of [download], which its row is there for. A private one is named on a private screen alone. */
internal fun List<Download>.mayName(download: Download, isPrivateScreen: Boolean) = (isPrivateScreen || !download.isPrivate) && any { it.id == download.id }

/** The app's downloads as their screen sees them. @param showsPrivate true once one of a private tab is among them, and false when the screen has gone: a row that goes is still drawn for a moment */
internal class ListOfDownloads(private val downloads: Downloads, private val showsPrivate: (Boolean) -> Unit) : DownloadList {
    /** A row that did not change has the line of before: then the screen draws only the one that did. */
    private var known = emptyMap<UUID, Pair<Download, DownloadLine>>()

    override val lines: Flow<List<DownloadLine>?> = combine(downloads.list, downloads.isRead) { list, isRead ->
        if (list.any { it.isPrivate }) showsPrivate(true)
        if (isRead || list.isNotEmpty()) lines(list) else null
    }.onCompletion { showsPrivate(false) }

    private fun lines(list: List<Download>): List<DownloadLine> {
        val now = list.map { row -> known[row.id]?.takeIf { it.first === row } ?: (row to line(row)) }
        known = now.associateBy { it.first.id }
        return now.map { it.second }
    }

    private fun line(row: Download) = DownloadLine(
        row.id, row.name, when (row.state) {
            Download.State.Running -> DownloadLine.State.Running
            Download.State.Finished -> DownloadLine.State.Finished
            Download.State.Failed -> DownloadLine.State.Failed
            Download.State.Cancelled -> DownloadLine.State.Cancelled
            Download.State.OnlyInPage -> DownloadLine.State.OnlyInPage
        }, row.bytes, row.size, canOpen = row.file != null, row.canDeleteFile, row.canRetry, row.type,
    )

    override suspend fun look() {
        downloads.load()
        downloads.look()
    }

    override fun clear() = downloads.clear()
    override fun cancel(id: UUID) = downloads.cancel(id)
    override fun retry(id: UUID) = downloads.retry(id)
    override fun deleteFile(id: UUID) = downloads.deleteFile(id)
}

/** What a file of the list leads to: another app, by an address that only that app may read, and only for this. @param closes takes the list away @param ourSheetOpens Android's own sheet comes over the window @param isLocked the locked screen stands: nothing chosen before it opens over it */
internal class FilesOfDownloads(private val window: ComponentActivity, private val downloads: Downloads, private val closes: () -> Unit, private val ourSheetOpens: () -> Unit, private val isLocked: () -> Boolean) : DownloadActions {
    private val place = SavedDownloads(window)

    /** As the phone has it now: a file that somebody replaced is not handed on. Null: there is nothing to hand on, or nobody is here any more. */
    private suspend fun file(id: UUID): Pair<SystemFile, String>? {
        val row = try { downloads.withFile(id) } catch (_: IOException) {
            if (isHere) showInFiles()
            return null
        }
        return row?.file?.takeIf { isHere }?.let { it to (row.type ?: "application/octet-stream") }
    }

    private val isHere get() = window.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && !isLocked()

    /** A row that has gone meanwhile opens nothing, and that is no fault of the phone's apps. */
    override suspend fun open(id: UUID): Boolean {
        val (file, type) = file(id) ?: return true
        // Plain installs nothing, and Android shows nothing when Plain asks it to. The phone's file manager may.
        if (type == APP) return true.also { showInFiles() }
        return starts(Intent(Intent.ACTION_VIEW).setDataAndType(place.address(file.number), type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override suspend fun share(id: UUID) {
        val (file, type) = file(id) ?: return
        Signposter.event(Signposts.share, From.Download)
        val address = place.address(file.number)
        val send = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, address).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // Android's sheet may read the file by this, for its preview.
        send.clipData = ClipData.newRawUri(null, address)
        ourSheetOpens()
        val _ = starts(Intent.createChooser(send, null))
    }

    override fun showInFiles() {
        val folder = Intent(Intent.ACTION_VIEW).setDataAndType(place.folder, DocumentsContract.Document.MIME_TYPE_DIR).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // Not every phone's file manager takes a folder.
        val _ = starts(folder) || starts(place.viewOfAll.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun done() = closes()

    private enum class From { Download }

    /** Android asks the owner of the file within this call, who reads a database, and StrictMode counts that as a read of ours. */
    private fun starts(intent: Intent): Boolean {
        val guards = StrictMode.allowThreadDiskReads()
        return try {
            window.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) { false } catch (_: SecurityException) { false } finally { StrictMode.setThreadPolicy(guards) }
    }

    private companion object { const val APP = "application/vnd.android.package-archive" }
}
