package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.downloadProgressPause
import com.plainbrowser.core.browsercore.downloadsAtOnce
import com.plainbrowser.core.signposts.ReadSites
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.core.signposts.WriteFailures
import com.plainbrowser.core.signposts.WriteSite
import com.plainbrowser.core.signposts.WriteSites
import com.plainbrowser.core.storage.DownloadEntry
import com.plainbrowser.core.storage.DownloadPlace
import com.plainbrowser.core.storage.LaunchRead
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** One row of the Downloads list, as it is at a moment. */
data class Download(
    val id: UUID, val name: String,
    /** The tab whose page started it. Null for one of an earlier launch. */
    val tab: TabID?,
    /** Of a private tab: it is listed only while the private session lasts, and never kept. */
    val isPrivate: Boolean,
    val state: State = State.Running,
    /** So many are there, of [size] if that is known. */
    val bytes: Long = 0, val size: Long? = null,
    /** The file, in the phone's Downloads. */
    val file: DownloadEntry.SystemFile? = null,
    /** False when nobody could say which file it is: then only its row can go. */
    val canDeleteFile: Boolean = false,
    /** What the phone takes a finished file for. */
    val type: String? = null,
    /** Its tab is open still, and its address can be asked again. */
    val canRetry: Boolean = false,
) {
    enum class State {
        Running, Finished, Failed, Cancelled,
        /** A form may have brought it, and Plain can only ask by address. There is no Retry. */
        OnlyInPage,
    }

    /** Neither a name nor a site. */
    override fun toString() = "Download($state)"
}

/** What the shell says of downloads. Main thread. */
interface DownloadEvents {
    /** At once, maybe before it has its name and is in [Downloads.list]. */
    fun started(download: Download)
    fun ended(download: Download)
}

/** Where the list is kept: `AppDatabase`. */
interface DownloadStore {
    suspend fun entries(): List<DownloadEntry>
    suspend fun save(entry: DownloadEntry)
    suspend fun delete(ids: Collection<UUID>)
    suspend fun clear()
}

/**
 * Every download of the app, for all windows, and the list of them: the twin of the iPhone's `DownloadCoordinator`. A file is written in a [staging] folder of its own
 * under a random name, and comes to the phone's Downloads when it is whole. Finished ones of regular tabs are kept across launches while their file is there.
 *
 * Main thread. [scope] lives as long as the app.
 *
 * @param isOpen the tab is there still: its cookies and its profile are what a second try needs
 */
class Downloads(
    private val scope: CoroutineScope, private val store: DownloadStore, private val place: DownloadPlace, private val source: DownloadSource, private val staging: () -> File,
    private val work: UnseenWork, private val events: DownloadEvents, private val isOpen: (TabID) -> Boolean, private val clock: () -> Instant = Clock.System::now,
) {
    private class Running(val wish: DownloadWish, val bringing: DownloadSource.Bringing, val tab: TabID?, val session: Int) {
        lateinit var job: Job
        @Volatile var bytes = 0L
        @Volatile var isWanted = true
    }

    private val _list = MutableStateFlow(emptyList<Download>())

    /** Those of earlier launches first. The bytes of one that runs are told twice a second at most. */
    val list: StateFlow<List<Download>> = _list.asStateFlow()

    private val _running = MutableStateFlow<RunningDownloads?>(null)

    /** What runs, as the phone's notification may say it. */
    val runs: StateFlow<RunningDownloads?> = _running.asStateFlow()

    /** While they are, [list] has no private file. What runs goes on, and nothing is forgotten. */
    var privateTabsAreLocked = false
        set(value) {
            if (field == value) return
            field = value
            tell()
        }

    /** [list] and, each in its place, those that it does not show yet. */
    private var rows = emptyList<Download>()
        set(value) {
            field = value
            tell()
        }

    private fun isHidden(row: Download) = row.isPrivate && privateTabsAreLocked

    private fun tell() {
        val named = if (unnamed.isEmpty()) rows else rows.filter { it.id !in unnamed }
        val seen = if (named.any(::isHidden)) named.filterNot(::isHidden) else named
        _list.value = seen
        // Also of one that has no name yet: the person may leave Plain before it has, and Android begins no job after that.
        _running.value = RunningDownloads.of(seen, hasHidden = rows.any { it.state == Download.State.Running && (isHidden(it) || it.id in unnamed) })
    }

    /** Their page is being asked for the name of its link. They come already, and nobody sees a row whose name then changes. */
    private val unnamed = HashSet<UUID>()

    private val running = HashMap<UUID, Running>()

    /** The names in the staging folder that are in use. */
    private val staged = ConcurrentHashMap.newKeySet<String>()

    /** The rest waits in its order. */
    private val turns = Semaphore(FixedChoices.downloadsAtOnce)

    /** What Retry asks for. None holds a page, and none outlives its tab. */
    private val wishes = HashMap<UUID, DownloadWish>()
    private var ticker: Job? = null
    private val read = LaunchRead(ReadSites.downloads, scope)

    /** The writes of the list, one after another: a clear is not undone by a save that was on its way. */
    private val writes = Mutex()

    /** Goes up with each clear: what a read brings that began before is gone. */
    private var clears = 0
    private var loading: Job? = null
    private val _isRead = MutableStateFlow(false)

    /** A clear that an earlier process owes takes the rows of then, so nobody reads them before it has ended. */
    var untilItMayRead: suspend () -> Unit = {}

    /** False: nobody knows yet whether there is more than [list]. */
    val isRead: StateFlow<Boolean> = _isRead.asStateFlow()
    private var privateSession = 0

    /**
     * Reads the kept list, and takes away what an earlier launch left in the staging folder. Once: whoever asks again waits for the first. A read that failed goes again by itself, and at once for whoever
     * asks; the list stays unread until one has worked.
     */
    suspend fun load() {
        if (isRead.value) return
        (loading ?: scope.launch {
            withContext(Dispatchers.IO) { empty() }
            untilItMayRead()
            // The one that goes again by itself may have come first.
            if (isRead.value) return@launch
            val hasWorked = read.run {
                readList()
                _isRead.value = true
            }
            if (!hasWorked) loading = null
        }.also { if (!it.isCompleted) loading = it }).join()
    }

    /** Each name is in use before its file is there. */
    private fun empty() {
        place.clearLeft()
        for (file in staging().listFiles().orEmpty()) if (file.name !in staged) { val _ = file.delete() }
    }

    private suspend fun readList() {
        // All that is kept is of before this clear, also when it could not be written.
        if (clears != 0) return
        val entries = writes.withLock { store.entries() }
        val there = find(entries.mapNotNull { it.fileNumber })
        val types = withContext(Dispatchers.IO) { entries.associate { it.id to place.type(it.fileName) } }
        if (clears != 0) return
        val (kept, gone) = entries.partition { isThere(it, there) }
        remove(gone.map { it.id })
        val ids = rows.mapTo(HashSet()) { it.id }
        rows = kept.filter { it.id !in ids }.map { entry ->
            val file = entry.fileNumber?.let { DownloadEntry.SystemFile(it, place.owner, entry.fileName, entry.bytes) }
            Download(entry.id, entry.fileName, null, isPrivate = false, Download.State.Finished, entry.bytes, entry.bytes, file, canDeleteFile = file != null, types[entry.id])
        } + rows
    }

    /** Null when the phone does not say: then every row stays. */
    private suspend fun find(numbers: Collection<Long>): Map<Long, DownloadEntry.SystemFile>? =
        if (numbers.isEmpty()) emptyMap() else withContext(Dispatchers.IO) { try { place.find(numbers) } catch (_: IOException) { null } }

    /** One without a number cannot be looked for, and stays until the person takes it away. */
    private fun isThere(entry: DownloadEntry, there: Map<Long, DownloadEntry.SystemFile>?) =
        there == null || entry.fileNumber.let { it == null || entry.isFile(there[it], place.owner) }

    /** The list opens: rows go whose file was deleted or changed outside of Plain. */
    suspend fun look() {
        val files = rows.mapNotNull { it.file }
        val there = find(files.map { it.number }) ?: return
        val gone = rows.filter { row -> row.file.let { it != null && it in files && there[it.number] != it } }.map { it.id }
        take(gone)
    }

    /**
     * @param mayAsk false: a form may have brought the file ([FormRecord.mayAsk])
     * @param isPrivate read when the page asked, for its tab may be gone a moment later
     */
    fun start(wish: DownloadWish, tab: TabID?, isPrivate: Boolean, mayAsk: Boolean = true) {
        val id = UUID.randomUUID()
        val row = Download(id, DownloadNames.of(null, wish.name, wish.address, null) { null }, tab, isPrivate)
        if (wish.linkName != null) { val _ = unnamed.add(id) }
        if (!mayAsk) {
            rows += row.copy(state = Download.State.OnlyInPage)
            val _ = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                show(id, wish)
                rows.find { it.id == id }?.let(events::ended)
            }
            return
        }
        val run = Running(wish, source.accept(wish), tab, privateSession)
        running[id] = run
        if (wish.inPage == null) wishes[id] = wish
        val _ = staged.add(id.toString())
        rows += row
        work.begins(id)
        Signposter.event(Signposts.download, row.state)
        // At once as far as its first wait: a job that is cancelled before it has begun would never say that it ended.
        run.job = scope.launch(start = CoroutineStart.UNDISPATCHED) { bring(id, run) }
        if (ticker == null) ticker = scope.launch { tick() }
        events.started(row)
        val _ = scope.launch(start = CoroutineStart.UNDISPATCHED) { show(id, wish) }
    }

    /** The row is seen once the page has said the name of its link, or will not. */
    private suspend fun show(id: UUID, wish: DownloadWish) {
        val name = wish.linkName?.await()
        if (!unnamed.remove(id)) return
        change(id) { if (name == null) it else it.copy(name = DownloadNames.of(null, name, wish.address, null) { null }) }
    }

    private suspend fun bring(id: UUID, run: Running) {
        // Set where it is saved: what a cancelled wait would have returned is lost.
        var saved: DownloadEntry.SystemFile? = null
        var type: String? = null
        var head: DownloadHead? = null
        try {
            coroutineScope {
                // Before its turn comes the page may let go of it. One that is gone already waits for none.
                run.wish.inPage?.let { page -> launch(start = CoroutineStart.UNDISPATCHED) { if (page.open() == null) throw IOException("the page is gone") } }
                turns.withPermit {
                    withContext(Dispatchers.IO) {
                        val file = staging().apply { mkdirs() }.resolve(id.toString())
                        try {
                            run.bringing.bring(file, begun = { head = it; scope.launch { begun(id, run.wish, it) } }, moved = { run.bytes = it })
                            saved = place.keep(file, head?.name(run.wish.linkName?.await()) ?: "download", head?.type) { run.isWanted }.also { type = place.type(it.name) }
                        } finally { val _ = file.delete() }
                    }
                }
            }
        } catch (error: CancellationException) {
            if (run.isWanted) throw error
        } catch (_: Exception) {
            // A page chose all that went in: nothing of it ends the app.
        } catch (_: OutOfMemoryError) {
            // Nor does its size.
        }
        withContext(NonCancellable) {
            run.wish.inPage?.close()
            run.bringing.close()
            val _ = staged.remove(id.toString())
            // One that cannot be taken back is there, and has its row: else nobody could delete it.
            val file = saved?.takeUnless { !run.isWanted && withContext(Dispatchers.IO) { place.delete(it) } }
            show(id, run.wish)
            if (file == null) head?.let { begun(id, run.wish, it) }
            ended(id, run, if (file != null) Download.State.Finished else if (!run.isWanted) Download.State.Cancelled else Download.State.Failed, file, type)
        }
    }

    /** A file of this tab is on its way. */
    fun isRunning(tab: TabID): Boolean = running.values.any { it.tab == tab }

    /** Its page holds one of them. */
    fun isReadFrom(tab: TabID): Boolean = running.values.any { it.tab == tab && it.wish.inPage != null }

    /** What can be tried again may be a whole file, written into its address, and goes with its tab. */
    fun tabHasClosed(tab: TabID) {
        for (row in rows) if (row.tab == tab) { val _ = wishes.remove(row.id) }
        if (rows.any { it.tab == tab && it.canRetry }) rows = rows.map { if (it.tab == tab && it.canRetry) it.copy(canRetry = false) else it }
    }

    private suspend fun begun(id: UUID, wish: DownloadWish, head: DownloadHead) {
        show(id, wish)
        val name = withContext(Dispatchers.IO) { head.name(wish.linkName?.await()) }
        change(id) { if (it.state == Download.State.Running) it.copy(name = name, size = head.size) else it }
    }

    private fun ended(id: UUID, run: Running, state: Download.State, file: DownloadEntry.SystemFile?, type: String?) {
        val _ = running.remove(id)
        val row = rows.find { it.id == id }?.let {
            if (state == Download.State.Finished && file != null) it.copy(name = file.name, state = state, bytes = file.bytes, size = file.bytes, file = file, canDeleteFile = true, type = type)
            else it.copy(state = state, bytes = run.bytes).let { end -> end.copy(canRetry = canRetry(end)) }
        }
        // The private session that it began in is over: it is in no list any more.
        if (row?.isPrivate == true && run.session != privateSession) drop { it.id == id } else change(id) { row ?: it }
        if (row != null && state == Download.State.Finished && file != null) {
            val _ = wishes.remove(id)
            DownloadEntry.of(id, file.name, run.wish.address.takeUnless { it.startsWith("data:", ignoreCase = true) }, file.bytes, clock(), file.number, row.isPrivate, isHandedOff = false)?.let { entry ->
                write(WriteSites.downloadSave) { store.save(entry) }
            }
        }
        Signposter.event(Signposts.download, state)
        if (row != null) events.ended(row)
        work.ends(id)
    }

    fun cancelAll(): Unit = running.keys.toList().forEach(::cancel)

    /** One that is being put into the phone's Downloads is taken away again. */
    fun cancel(id: UUID) {
        val run = running[id] ?: return
        run.isWanted = false
        run.job.cancel()
    }

    fun canRetry(download: Download): Boolean =
        (download.state == Download.State.Failed || download.state == Download.State.Cancelled) && download.tab?.let(isOpen) == true &&
            wishes[download.id]?.address?.substringBefore(':')?.lowercase() in setOf("http", "https", "data")

    /** Asks again, and a new row takes the place of this one. */
    fun retry(id: UUID) {
        val row = list.value.find { it.id == id }?.takeIf(::canRetry) ?: return
        val wish = wishes.getValue(id)
        Signposter.event(Signposts.downloadRetry)
        drop { it.id == id }
        start(wish, row.tab, row.isPrivate)
    }

    /**
     * The row with its file, as the phone has it now: another app gets only such a one. Null when the file is gone or is another one, and then its row goes too.
     *
     * @throws IOException the phone does not say
     */
    suspend fun withFile(id: UUID): Download? {
        val file = list.value.find { it.id == id }?.file ?: return null
        val there = find(listOf(file.number)) ?: throw IOException("no answer")
        if (there[file.number] != file) take(listOf(id))
        return list.value.find { it.id == id && it.file == file }
    }

    /** The file goes, if it is the one that this row saved, and then the row. One that could not be deleted keeps its row. */
    fun deleteFile(id: UUID) {
        val row = list.value.find { it.id == id }?.takeIf { it.state == Download.State.Finished } ?: return
        Signposter.event(Signposts.downloadDelete)
        val _ = scope.launch {
            val file = row.file
            val isGone = file == null || withContext(Dispatchers.IO) { place.delete(file) }
            if (isGone) take(listOf(id))
        }
    }

    /** Clear List: every row that ended and is seen goes, the files stay, and what runs goes on. */
    fun clear() {
        Signposter.event(Signposts.downloadsClear)
        dropEnded(::isHidden)
        write(WriteSites.downloadClear) { store.clear() }
    }

    /**
     * Clear History and Data, after it has taken the kept rows: those that ended since go too, and one that ends from here on is kept.
     *
     * @throws Exception the store could not take them
     */
    suspend fun forget() {
        dropEnded()
        writes.withLock { store.clear() }
    }

    private fun dropEnded(stays: (Download) -> Boolean = { false }) {
        clears++
        drop { it.state != Download.State.Running && !stays(it) }
    }

    /** The last private tab is closed. The files stay where the person has put them; one that still runs goes on, and its row goes when it ends. */
    fun endPrivateSession() {
        privateSession++
        drop { it.isPrivate && it.state != Download.State.Running }
    }

    private fun take(ids: Collection<UUID>) {
        val kept = rows.filter { it.id in ids && !it.isPrivate }.map { it.id }
        drop { it.id in ids }
        remove(kept)
    }

    private fun remove(ids: Collection<UUID>) { if (ids.isNotEmpty()) write(WriteSites.downloadRemove) { store.delete(ids) } }

    private fun drop(which: (Download) -> Boolean) {
        val (gone, left) = rows.partition(which)
        for (row in gone) { val _ = wishes.remove(row.id) }
        rows = left
    }

    private fun change(id: UUID, how: (Download) -> Download) { rows = rows.map { if (it.id == id) how(it) else it } }

    private fun write(site: WriteSite, what: suspend () -> Unit) {
        val _ = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            writes.withLock { try { what() } catch (error: Exception) { if (!isActive) throw error; WriteFailures.note(site, error) } }
        }
    }

    private suspend fun tick() {
        while (running.isNotEmpty()) {
            delay(FixedChoices.downloadProgressPause)
            rows = rows.map { row -> running[row.id]?.takeIf { it.bytes != row.bytes }?.let { row.copy(bytes = it.bytes) } ?: row }
        }
        ticker = null
    }
}
