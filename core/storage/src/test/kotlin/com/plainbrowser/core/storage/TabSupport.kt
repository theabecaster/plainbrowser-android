package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.BackgroundWork
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabPersistence
import com.plainbrowser.core.browsercore.TabSession
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.WindowTable.Task
import com.plainbrowser.core.browsercore.deleteTree
import com.plainbrowser.core.sqlite.Database
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue

// What the tests of the stored tabs share.

internal const val THIS_START = "start 7"

/** The moment of a store in a test, moved by hand. */
internal class Clock {
    var now: Instant = Instant.fromEpochSeconds(1_778_307_200)
        private set

    fun advance(by: Duration) {
        now += by
    }
}

/** Runs [body] on one thread that plays the main one: a store belongs to it, and what blocks there is refused. */
internal fun onMain(body: suspend CoroutineScope.() -> Unit) = Isolated.onMainThread { runBlocking { body() } }

/** With an empty database in memory. */
internal fun withTabs(body: suspend CoroutineScope.(AppDatabase) -> Unit) = onMain {
    val database = AppDatabase.inMemory()
    try {
        body(database)
    } finally {
        database.end()
    }
}

/** With a database in a file, and its folder. */
internal fun withTabFile(body: suspend CoroutineScope.(AppDatabase, File) -> Unit) = onMain {
    val folder = Isolated.folder()
    val database = AppDatabase.open(folder.resolve("a/plain.sqlite"))
    try {
        body(database, folder)
    } finally {
        database.end()
        folder.deleteTree()
    }
}

/** Closed, and nothing of it waits for a write any more: that would fail during another test, and be in its log. */
internal suspend fun AppDatabase.end() {
    close()
    tabs.flush()
}

internal fun page(name: String) = "https://$name.example/"

internal suspend fun AppDatabase.session(phoneStart: String = THIS_START) = tabs.load(phoneStart)

internal suspend fun AppDatabase.store(clock: Clock = Clock()) =
    TabStore(session(), tabs, now = { clock.now }, background = BackgroundWork.InPlace)

internal suspend fun <T> AppDatabase.rows(read: (Database) -> T): T = writer.read(read)

internal suspend fun AppDatabase.sql(text: String) = writer.write { it.execute(text) }

/** Every write of a window fails from now on. */
internal suspend fun AppDatabase.refuse(event: String = "INSERT ON tabWindow") =
    sql("CREATE TRIGGER refused BEFORE $event BEGIN SELECT RAISE(ABORT, 'refused'); END")

internal suspend fun AppDatabase.accept() = sql("DROP TRIGGER refused")

/** A row that the read of the session cannot take: it fails, and all rows are still there. */
internal suspend fun AppDatabase.makeUnreadable() = sql("INSERT INTO profile (id, name, position) VALUES ('unreadable', 'X', 99)")

internal suspend fun AppDatabase.makeReadable() = sql("DELETE FROM profile WHERE id = 'unreadable'")

/** The windows without a task. */
internal suspend fun AppDatabase.marks() = rows { it.texts("SELECT windowID FROM androidWindowWithoutTask ORDER BY windowID") }

/** Which private tabs a start would find now if every key worked, and where: the rows of the database, and what the files have of them. */
internal suspend fun AppDatabase.kept(file: PrivateFile): Map<WindowID, List<TabID>> {
    val rows = rows(::readPrivateRows)
    val found = file.files.entries.sortedBy { it.key }.flatMap { (number, kept) -> kept.tabs.map { it.id }.filter { rows[it]?.file == number } }
    return found.groupBy { rows.getValue(it).window }
}

/** The disk of the private tabs in memory. It outlives the processes of a test. The real one: `PrivateTabsStoredTests`. */
internal class PrivateFile : PrivateTabsDisk {
    enum class Step { Read, Write, Delete }

    val files = HashMap<Int, KeptPrivateTabs>()

    /** These do not open, though the Keystore works. */
    val refused = HashSet<Int>()

    /** The Keystore has no key for these any more. */
    val lost = HashSet<Int>()

    /** Nothing can be written. */
    var isFull = false

    /** The Keystore does nothing for anybody. */
    var isLocked = false

    /** Runs before each step. It may wait, throw or look. */
    var before: suspend (Step) -> Unit = {}

    /** Hears that a file did not open although the Keystore works, and that one was written. */
    var refuses: (Int) -> Unit = {}
    var wrote: () -> Unit = {}

    /** As a death leaves it. */
    fun copy() = PrivateFile().also {
        it.files += files
        it.refused += refused
        it.lost += lost
    }

    override suspend fun read(number: Int): SealedFiles.Answer<KeptPrivateTabs> {
        try {
            before(Step.Read)
        } catch (_: IOException) {
            return SealedFiles.Answer.NotNow
        }
        val kept = files[number] ?: return SealedFiles.Answer.Absent
        return if (number in lost) SealedFiles.Answer.Lost else if (isLocked) SealedFiles.Answer.NotNow else if (number in refused) SealedFiles.Answer.Refused.also { refuses(number) } else SealedFiles.Answer.Present(kept)
    }

    /** One that is on its way. A death may find it whole. */
    var onItsWay: Pair<Int, KeptPrivateTabs>? = null
        private set

    override suspend fun write(number: Int, kept: KeptPrivateTabs) {
        onItsWay = number to kept
        before(Step.Write)
        onItsWay = null
        if (isLocked) throw KeyRefusal(KeyRefusal.Reason.NotNow)
        if (isFull) throw IOException("full")
        files[number] = kept
        wrote()
    }

    override suspend fun numbers() = files.keys.toSet()

    override suspend fun delete(number: Int) {
        before(Step.Delete)
        files -= number
        lost -= number
    }

    override suspend fun prepare() = Unit
    override suspend fun tidy() = Unit
}

/**
 * One process of the app: its tabs, the tasks that Android names, and a clock. [CoroutineScope] is that of the test, whose thread is the main one.
 */
internal class AppProcess(
    test: CoroutineScope, private val database: suspend () -> AppDatabase, phoneStart: String = THIS_START, val file: PrivateFile = PrivateFile(),
) {
    constructor(test: CoroutineScope, database: AppDatabase, phoneStart: String = THIS_START, file: PrivateFile = PrivateFile()) :
        this(test, { database }, phoneStart, file)

    val scope = CoroutineScope(test.coroutineContext + SupervisorJob())
    var tasks = emptyList<Task>()
    var time = 100.seconds
    private val clock = Clock()

    /** The shell reads it from a small file. */
    var askStart: suspend () -> String = { phoneStart }

    val app = AppTabs(scope, { database() }, { askStart() }, { tasks }, { time }, UUID::randomUUID, { session: TabSession, writer: TabPersistence? ->
        TabStore(session, writer, now = { clock.now })
    })
    val store get() = app.store

    init {
        app.privateTabs = PrivateTabsFiles(file)
    }

    /** An Activity in [task], which is open from now on. */
    fun claim(task: Int, saved: WindowID? = null, isNewWindow: Boolean = false, intent: WindowID? = null): WindowID {
        if (tasks.none { it.id == task }) tasks = tasks + Task(task, intent)
        return app.claim(saved, isNewWindow, task)
    }

    /** The person closes the window of [task], and the proof is whole. */
    fun close(task: Int, window: WindowID) {
        tasks = tasks.filter { it.id != task }
        app.destroyed(window, isFinishing = true, byApp = false)
        time += 1.seconds
        app.look()
    }

    /** The task goes without a word. */
    fun lose(task: Int, window: WindowID) {
        tasks = tasks.filter { it.id != task }
        app.destroyed(window, isFinishing = false, byApp = false)
    }

    /** What is not written by now is lost. */
    fun end() = scope.cancel()

    fun openTabs() = store.windows.flatMap { it.tabIDs + it.privateTabIDs }
}

/** A session of an earlier process with one tab, in a window that Task 1 had. */
internal suspend fun CoroutineScope.savedTab(database: AppDatabase): TabID {
    val earlier = AppProcess(this, database)
    val window = earlier.claim(1)
    earlier.app.load()
    val tab = earlier.store.open(page("saved"), window = window)
    earlier.app.flush()
    earlier.end()
    assertEquals(listOf(tab), database.session().tabs.map { it.id })
    return tab
}

/**
 * What the phone would hold if the process had died before each statement of the writes that [body] makes: the database, and what [copy] takes at that moment into
 * a folder of its own. The database's own folder is [live], and the copies go into [folder].
 */
internal suspend fun <T> AppDatabase.deaths(folder: File, live: File, copy: (File) -> T, body: suspend () -> Unit): List<Pair<File, T>> {
    val deaths = ArrayList<Pair<File, T>>()
    fun die() {
        val place = folder.resolve("death-${deaths.size}")
        assertTrue(live.copyRecursively(place))
        deaths += place.resolve("plain.sqlite") to copy(place.resolve("phone"))
    }
    die()
    writer.writeWithoutTransaction { db -> db.trace { die() } }
    body()
    writer.writeWithoutTransaction { db -> db.trace(null) }
    die()
    return deaths
}
