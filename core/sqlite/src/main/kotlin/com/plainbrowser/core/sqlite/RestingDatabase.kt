package com.plainbrowser.core.sqlite

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.idleDatabaseClose
import com.plainbrowser.core.signposts.MainThreadGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * A database that is open only while it is used: that of a profile (docs/plan/04, D6). The first use opens it. It closes when it was
 * idle for a while: no operation runs or waits, nobody observes it, and nothing asks to keep it open.
 *
 * [open] runs for each new start, so its settings and functions are always the same.
 */
class RestingDatabase(
    /** Returns when the database was idle for long enough. */
    private val idle: suspend () -> Unit,
    /** Told after each opening, when whoever looks already finds it open. It must not use the database. */
    private val onOpened: () -> Unit = {},
    private val open: suspend () -> DatabaseWriter,
) : DatabaseWriter, Turns {
    constructor(open: suspend () -> DatabaseWriter) : this({ delay(FixedChoices.idleDatabaseClose) }, open = open)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Held while it opens or closes, so the file is never opened by a new start before the old one let go of it. */
    private val gate = Mutex()

    /** Guards what follows. */
    private val lock = Any()
    private var database: DatabaseWriter? = null

    /** The one that the idle close is at. Whoever waits for [gate] then waits for this one's turns. */
    private var closing: DatabaseWriter? = null
    private var isClosed = false

    /** Operations, from before they wait for their turn until they ended, and observers. */
    private var users = 0

    /** Those inside [whileOpen]. They hold the file, and do not count as its use. */
    private var guests = 0

    /** The number of the idle time that runs. Each use ends it, so an end that comes late is known as an earlier one's. */
    private var period = 0

    /** The idle time that ended while a guest was there. The last one to leave closes the file. */
    private var overdue: Int? = null

    private var timer: Job? = null
    private val observers = HashSet<ChangeObserver>()

    /** Held while an observer comes or goes, so [observers] and the database never disagree. */
    private val observing = Mutex()

    val isOpen: Boolean get() = synchronized(lock) { database != null }

    // MARK: Uses

    private fun held(): List<Turns> = synchronized(lock) { listOfNotNull(database as? Turns, closing as? Turns) }

    override fun refuseWaitForOneself() = held().forEach { it.refuseWaitForOneself() }

    override fun refuseToBlock() {
        // Here too: while it rests there is nobody to ask.
        MainThreadGuard.check()
        held().forEach { it.refuseToBlock() }
    }

    /** With the lock. */
    private fun beginUse() {
        users++
        period++
        timer?.cancel()
    }

    private suspend fun enter(): DatabaseWriter {
        refuseWaitForOneself()
        val present = synchronized(lock) {
            beginUse()
            database
        }
        if (present != null) return present
        try {
            return gate.withLock {
                val (opened, closed) = synchronized(lock) { database to isClosed }
                if (closed) throw DatabaseException.closed()
                opened ?: open().also {
                    synchronized(lock) { database = it }
                    onOpened()
                }
            }
        } catch (error: Throwable) {
            leave()
            throw error
        }
    }

    private fun leave() = synchronized(lock) {
        users--
        if (users == 0 && !isClosed) {
            val ends = period
            timer = scope.launch {
                idle()
                rest(ends)
            }
        }
    }

    /** The end of the idle time with the number [ends]. One that came too late to be cancelled finds another number here, and does nothing. */
    private suspend fun rest(ends: Int) = gate.withLock {
        val unused = synchronized(lock) {
            if (period != ends) return@withLock
            if (guests > 0) {
                overdue = ends
                return@withLock
            }
            database.also {
                database = null
                closing = it
            }
        }
        try {
            unused?.close()
        } finally {
            synchronized(lock) { closing = null }
        }
    }

    private suspend inline fun <T> use(body: (DatabaseWriter) -> T): T {
        val database = enter()
        try {
            return body(database)
        } finally {
            leave()
        }
    }

    private inline fun <T> useBlocking(body: (DatabaseWriter) -> T): T {
        refuseToBlock()
        val database = waitUninterruptibly { enter() }
        try {
            return body(database)
        } finally {
            leave()
        }
    }

    /** It stays open while [body] runs, between its operations too: for a pass of many. */
    suspend fun <T> keepOpen(body: suspend () -> T): T = use { body() }

    /**
     * Runs [body] on the database if it is open now, and does nothing if it rests. The look and the hold are one step. What [body] does is no use: the idle
     * time goes on, and when it ends meanwhile the file closes right after.
     */
    suspend fun whileOpen(body: suspend (DatabaseWriter) -> Unit) {
        refuseWaitForOneself()
        val present = synchronized(lock) { database?.also { guests++ } } ?: return
        try {
            body(present)
        } finally {
            synchronized(lock) {
                guests--
                if (guests == 0) overdue?.let { ends ->
                    overdue = null
                    val _ = scope.launch { rest(ends) }
                }
            }
        }
    }

    // MARK: DatabaseWriter

    override suspend fun <T> read(body: (Database) -> T): T = use { it.read(body) }

    override suspend fun <T> write(body: (Database) -> T): T = use { it.write(body) }

    override suspend fun <T> writeDurably(body: (Database) -> T): T = use { it.writeDurably(body) }

    override suspend fun <T> writeWithoutTransaction(body: (Database) -> T): T = use { it.writeWithoutTransaction(body) }

    override fun <T> bootstrapRead(body: (Database) -> T): T = useBlocking { it.bootstrapRead(body) }

    override fun <T> bootstrapWrite(body: (Database) -> T): T = useBlocking { it.bootstrapWrite(body) }

    override suspend fun makeDurable() = use { it.makeDurable() }

    override suspend fun addObserver(observer: ChangeObserver) {
        val database = enter()
        var isNew = false
        try {
            observing.withLock {
                database.addObserver(observer)
                isNew = synchronized(lock) { observers.add(observer) }
            }
        } finally {
            if (!isNew) leave()
        }
    }

    /** A cancel does not cut it short: the observer would stay, and keep the database open. */
    override suspend fun removeObserver(observer: ChangeObserver) {
        refuseWaitForOneself()
        withContext(NonCancellable) {
            observing.withLock {
                val database = synchronized(lock) { if (observers.remove(observer)) database else null } ?: return@withLock
                try {
                    database.removeObserver(observer)
                } finally {
                    leave()
                }
            }
        }
    }

    /** A closed database has no memory to give back, and stays closed. The look and the use are one step: [rest] cannot come between. */
    override suspend fun releaseMemory() {
        refuseWaitForOneself()
        val present = synchronized(lock) {
            database?.also { beginUse() }
        } ?: return
        try {
            present.releaseMemory()
        } finally {
            leave()
        }
    }

    /** For good. */
    override suspend fun close() {
        refuseWaitForOneself()
        withContext(NonCancellable) {
            gate.withLock {
                // First, since it can fail: then nothing has changed.
                synchronized(lock) { database }?.close()
                noteClosed()
            }
        }
    }

    override fun bootstrapClose() {
        refuseToBlock()
        waitUninterruptibly { gate.lock() }
        try {
            // On this thread: the lock may have been handed over on another one, in a turn that this waits for.
            synchronized(lock) { database }?.bootstrapClose()
            noteClosed()
        } finally {
            gate.unlock()
        }
    }

    private fun noteClosed() {
        synchronized(lock) {
            isClosed = true
            database = null
            timer?.cancel()
        }
        scope.cancel()
    }
}
