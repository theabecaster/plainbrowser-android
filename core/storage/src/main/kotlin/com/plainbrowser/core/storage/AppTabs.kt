package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PrivateTabsPicture
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.TabChange
import com.plainbrowser.core.browsercore.TabEntry
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabPersistence
import com.plainbrowser.core.browsercore.TabSession
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.WindowTable
import com.plainbrowser.core.browsercore.joining
import com.plainbrowser.core.signposts.ReadFailures
import com.plainbrowser.core.signposts.ReadSites
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The tabs of every window from the first moment on, stored or not (docs/plan/03, 2.3 item 7; docs/plan/04, D8 and D15; iOS: ShellUI/AppTabs.swift).
 * `WindowRegistry` tells it what happens to Activities and tasks and calls [look]; [WindowTable] decides, and this carries it out on the [store].
 *
 * Until the stored session is read, windows work on a store in memory. A read that fails writes nothing: the next [load], at each return to the
 * front, or [flush], on leaving, reads again. When it works, [store] is another one that holds both, and [onLoaded] says so. No window closes or joins
 * another before that. The private tabs are written with the windows ([PrivateTabsFiles]), so from then on every window with some is known, whether their
 * files open or not. What is closed is written at once.
 *
 * All of it belongs to the thread of [scope], the main one. Nothing here reads or writes there.
 *
 * @param phoneStart as in [TabSessionWriter.load]; asked once, off the main thread, by the first read. It never throws
 * @param tasks Plain's open tasks as Android names them now
 * @param now the time since the phone started
 * @param newWindowID an id for a window that is new
 * @param makeStore makes each store; the first one's persistence writes no session
 */
class AppTabs(
    private val scope: CoroutineScope,
    private val database: suspend () -> AppDatabase,
    private val phoneStart: suspend () -> String,
    private val tasks: () -> List<WindowTable.Task>,
    private val now: () -> Duration,
    private val newWindowID: () -> WindowID,
    private val makeStore: (TabSession, TabPersistence?) -> TabStore,
) {
    private val table = WindowTable()
    private var writer: TabSessionWriter? = null
    private var reading: Job? = null

    /** The part of [reading] that waits for no key. */
    private var readingSession: Job? = null
    private var hasFailed = false

    /** One answer for this process, also when a read is tried again: with another the tasks' ids would count for nothing. */
    private var start: String? = null
    private var owedDeletions = emptySet<ProfileID>()

    /** Writes the private tabs. It waits for the Keystore, and nothing waits for it but [flush]. */
    private var writing: Job? = null

    /** The private tabs' file does not hold what the store does. */
    private var owesFile = false

    /** Files may lie there that no row names. */
    private var owesDelete = false

    /** The private tabs' files have been asked once. What opens after that is late. */
    private var hasAsked = false

    /** Windows closed before the session was in: the tabs of this process, which close. Nobody has seen the stored ones. */
    private val closedEarly = HashMap<WindowID, Set<TabID>>()

    /** Before the session is in nothing of it is written. Only what was kept for a tab ends with the tab, as soon as there is a writer. */
    private val early = object : TabPersistence {
        private val ends = HashSet<TabID>()
        var writer: TabSessionWriter? = null
            set(value) {
                field = value
                enqueue(emptyList(), emptySet())
            }

        override fun enqueue(changes: List<TabChange>, ended: Set<TabID>) {
            ends += ended
            val writer = writer ?: return
            if (ends.isNotEmpty()) writer.enqueue(emptyList(), ends.toSet())
            ends.clear()
        }

        override suspend fun flush() = Unit
    }

    var store: TabStore = makeStore(TabSession.empty, early)
        private set

    /** The empty window that is nobody's, because a store always has one: the first, or the last one closed. It goes with the next claim. */
    private var placeholder: WindowID? = store.windows[0].id

    val isLoaded: Boolean get() = writer != null

    /** Windows with tabs and no task, for the list of windows. */
    val withoutTask: Set<WindowID> get() = table.withoutTask

    /** The one that an Activity claimed last, and that the person has not closed. There is always one. */
    val lastWindow: WindowID get() = table.tasks.keys.lastOrNull { store.window(it) != null && !table.isClosing(it) } ?: store.windows[0].id

    /** When [look] is due by itself. */
    val nextLook: Duration? get() = table.nextLook

    /** [store] is a new one: whoever observes it, or answers its questions (`isTabInUse`), has to do so there. */
    var onLoaded: (TabStore) -> Unit = {}

    /** Where the private tabs are kept. Set right after this is made; without it they are in memory alone. */
    var privateTabs: PrivateTabsFiles? = null
        set(value) {
            field = value
            value?.shown = { PrivateTabsPicture(privateTabsNow(), store.windows.flatMap { it.splits }) }
            value?.stored = { writer?.safePrivateRows() }
            follow(store)
        }

    private var unfollow: () -> Unit = {}
    private var isRestoring = false

    /** Tells the files of tabs that open and close. */
    private fun follow(store: TabStore) {
        unfollow()
        val files = privateTabs ?: return
        unfollow = store.observe { _, change ->
            if (!isRestoring) for (tab in change.tabs) {
                if (tab.closed && tab.before?.isPrivate == true && files.tabClosed(tab.id)) owesDelete = true
                if (tab.opened && files.isOpenAgain(tab.id, tab.after?.isPrivate == true)) {
                    // The rows that went with the store's own write still had it where it was.
                    this.store.save()
                    owesDelete = true
                    privateTabsChanged()
                }
            }
        }
    }

    /**
     * Private tabs come back into the store in `restore`. The lock closes before that, so that nothing shows them or their number. False: not now, and it did
     * not call it; only where `isLate`, for tabs of a file that opened after the start.
     */
    var restorePrivate: (isLate: Boolean, restore: () -> Unit) -> Boolean = { _, restore ->
        restore()
        true
    }

    // Windows

    /** An Activity is created. As `WindowTable.claim`; the window is in the store when this returns. */
    fun claim(saved: WindowID?, isNewWindow: Boolean, task: Int): WindowID {
        val window = table.claim(saved, isNewWindow, task, fresh = newWindowID())
        closedEarly -= window
        look(claimed = window)
        return window
    }

    /** A task for [window] was asked for. */
    fun launching(window: WindowID) = table.launching(window, now())

    /** An Activity was destroyed. As `WindowTable.destroyed`. */
    fun destroyed(window: WindowID, isFinishing: Boolean, byApp: Boolean) {
        table.destroyed(window, isFinishing, byApp)
        look()
    }

    /** At each `onStart`, and at [nextLook]. Closes and joins what is due, and writes what is owed. */
    fun look() = look(claimed = null)

    private fun look(claimed: WindowID?) {
        val changes = table.look(tasks(), now())
        table.commit(changes)
        for ((window, stored) in changes.takes) {
            privateTabs?.moved(stored, window)
            store.renameWindow(stored, window)
        }
        if (claimed != null) {
            if (store.window(claimed) == null) store.addWindow(claimed)
            placeholder?.let { store.mergeWindow(it, claimed) }
            placeholder = null
        }
        // Of one closed before the session was in, the stored tabs stay.
        for (window in changes.closes) closedEarly.remove(window)?.let { tabs -> store.close(tabs.filter { store.windowID(it) == window }) } ?: close(window)
        for (window in changes.joins) checkNotNull(changes.into).let { into ->
            privateTabs?.moved(window, into)
            store.mergeWindow(window, into)
        }
        store.noteTasks(table.tasks, table.withoutTask)
        if (changes.closes.isNotEmpty()) writeNow()
        write()
    }

    /** What the person closed is not to be there again, so it does not wait for the writer's delay. */
    private fun writeNow() { val _ = scope.launch { store.flush() } }

    /** Private tabs have changed: they are written, once their files have been asked. */
    fun savePrivateTabs() {
        owesFile = true
        look()
    }

    /** The same, for changes that come one after another: written a moment later, or on leaving. */
    fun privateTabsChanged() {
        owesFile = true
        if (saving?.isActive == true) return
        saving = scope.launch {
            delay(FixedChoices.privateTabsSaveDelay)
            look()
        }
    }

    private var saving: Job? = null

    /** Close All Private Tabs. It is meant for all of them, so those that nobody can see now go too. */
    fun closeAllPrivateTabs(window: WindowID) {
        if (privateTabs?.endUnseen() == true) owesDelete = true
        store.closeAllTabs(window, isPrivate = true)
        store.save()
        writeNow()
        savePrivateTabs()
    }

    private fun write() {
        val files = privateTabs
        if (files == null || !isLoaded || !owesFile && !owesDelete || writing?.isActive == true) return
        writing = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            do {
                val isSaved = !owesFile || save(files)
                // What closes from here on owes it anew: the rows may be written without that.
                val owed = owesDelete
                owesDelete = false
                store.flush()
                val isDeleted = !owed || delete(files)
                // What changed meanwhile: whoever waits for this waits for that too.
            } while (isSaved && owesFile || isDeleted && owesDelete)
        }
    }

    private suspend fun save(files: PrivateTabsFiles): Boolean {
        owesFile = false
        val isSaved = files.save()
        if (isSaved) store.save()
        owesFile = owesFile || !isSaved || files.needsSave
        owesDelete = owesDelete || isSaved
        return isSaved
    }

    private suspend fun delete(files: PrivateTabsFiles) = files.deleteOthers().also { if (!it) owesDelete = true }

    private fun close(window: WindowID) {
        if (privateTabs?.closed(window) == true) owesDelete = true
        store.closeWindow(window)
        if (store.window(window) != null) placeholder = window
    }

    private fun privateTabsNow(): Map<WindowID, List<TabEntry>> =
        store.windows.filter { it.privateTabIDs.isNotEmpty() }.associateTo(LinkedHashMap()) { it.id to it.privateTabIDs.map(store.tabs::getValue) }

    // The stored session and the private tabs' file

    /** Reads what is not in yet. While a read is on its way it waits for that one. Also at each return to the front. */
    suspend fun load() {
        if (isLoaded && hasAsked && privateTabs?.hasUnseen != true) return
        startReading().join()
    }

    private fun startReading(): Job = reading?.takeIf { it.isActive } ?: scope.launch(start = CoroutineStart.UNDISPATCHED) {
        val session = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (!isLoaded) { val _ = readSession() }
        }
        readingSession = session
        session.join()
        if (isLoaded) readPrivateTabs()
    }.also { reading = it }

    /**
     * Writes everything done so far, and reads the session first where that is still to do. For leaving: a caller that is cancelled, because its
     * time is over, stops waiting, and the write goes on. What needs no key is written first.
     */
    suspend fun flush() = scope.launch {
        val read = scope.launch(start = CoroutineStart.UNDISPATCHED) { load() }
        readingSession?.join()
        if (!read.isCompleted) {
            look()
            store.flush()
            read.join()
        }
        look()
        store.flush()
        // One that began before this may have failed by then, so what is owed after it is tried once more.
        writing?.join()
        look()
        writing?.join()
    }.join()

    /**
     * [flush], for whoever ends the process by itself: false if that would cost a tab, because the stored session could not be read or something could not be written.
     * What it answers is true until the caller's thread does something else.
     */
    suspend fun writeAll(): Boolean {
        flush()
        return isAllWritten
    }

    /** As of now. False while the stored session is not read. */
    val isAllWritten: Boolean get() = !owesFile && writer?.isDone == true

    /** Each private tab goes back to the window of its row. Files that do not open are asked again at the next [load]. */
    private suspend fun readPrivateTabs() {
        val files = privateTabs
        val isLate = hasAsked
        if (files != null && files.hasUnseen) {
            val answers = files.ask()
            val read = files.standing(answers)
            isRestoring = true
            val areIn = try { read.windows.isEmpty() || restorePrivate(isLate) { restore(read) } } finally { isRestoring = false }
            if (files.took(answers, areIn)) {
                store.save()
                owesDelete = true
            }
            if (files.needsSave) owesFile = true
        }
        hasAsked = true
        // The process before this one may have left some.
        if (!isLate) owesDelete = true
        look()
    }

    private fun restore(saved: PrivateTabsPicture) {
        for ((window, tabs) in saved.windows) {
            if (store.window(window) == null) store.addWindow(window)
            store.restorePrivateTabs(tabs, window)
        }
        for (split in saved.splits) {
            val window = split.tabs.firstOrNull()?.let(store::windowID) ?: continue
            if (split.tabs.size == 2) { val _ = store.pair(split.tabs[0], split.tabs[1], split.focused, window, show = false, id = split.id) }
        }
    }

    private suspend fun readSession(): Boolean {
        if (hasFailed) check(table.retryRead())
        val tabs: TabSessionWriter
        val saved = try {
            val start = start ?: withContext(Dispatchers.IO) { phoneStart() }.also { start = it }
            tabs = database().tabs.also { early.writer = it }
            tabs.load(start)
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            ReadFailures.note(ReadSites.tabSession, error)
            table.readFailed()
            hasFailed = true
            return false
        }
        join(saved, tabs)
        // Now, because no change may follow: the app may leave right after this.
        store.save()
        tabs.forgetLostMarks()
        return true
    }

    private fun join(saved: TabSession, tabs: TabSessionWriter) {
        val early = store
        val stored = saved.windows.mapTo(HashSet()) { it.id }
        // Nobody has seen what is stored of them. The rest closes whole.
        for (window in early.windows) if (window.id in stored && table.isClosing(window.id)) closedEarly[window.id] = (window.tabIDs + window.privateTabIDs).toSet()
        table.readDone(saved.windows.map { WindowTable.Stored(it.id, it.task) })
        val files = privateTabs
        files?.found(tabs.storedPrivate.orEmpty())
        if (files != null) tabs.privateRows = files::rows
        val changes = table.look(tasks(), now())
        for ((window, from) in changes.takes) files?.moved(from, window)
        store = early.joining(saved, changes.takes) { makeStore(it, tabs) }
        follow(store)
        writer = tabs
        owedDeletions = early.deletedProfileIDs
        // Read before any window came: the empty one the store began with is nobody's beside the stored ones.
        saved.windows.firstOrNull()?.id?.let { first -> placeholder?.let { store.mergeWindow(it, first) }.also { placeholder = null } }
        store.noteTasks(table.tasks, table.withoutTask)
        onLoaded(store)
    }

    /**
     * Once: the profiles deleted before the session was in. Their data goes as after any deletion, once that is written. While the session is unread
     * there is none, because the deletion could not be written.
     */
    fun takeOwedDeletions(): Set<ProfileID> {
        if (!isLoaded) return emptySet()
        return owedDeletions.also { owedDeletions = emptySet() }
    }
}
