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
class RestingDatabase internal constructor(
    /** Returns when the database was idle for long enough. */
    private val idle: suspend () -> Unit,
    private val open: suspend () -> DatabaseWriter,
) : DatabaseWriter, Turns {
    constructor(open: suspend () -> DatabaseWriter) : this({ delay(FixedChoices.idleDatabaseClose) }, open)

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

    private suspend fun enter(): DatabaseWriter {
        refuseWaitForOneself()
        val present = synchronized(lock) {
            users++
            timer?.cancel()
            database
        }
        if (present != null) return present
        try {
            return gate.withLock {
                val (opened, closed) = synchronized(lock) { database to isClosed }
                if (closed) throw DatabaseException.closed()
                opened ?: open().also { synchronized(lock) { database = it } }
            }
        } catch (error: Throwable) {
            leave()
            throw error
        }
    }

    private fun leave() = synchronized(lock) {
        users--
        if (users == 0 && !isClosed) {
            timer = scope.launch {
                idle()
                rest()
            }
        }
    }

    /** A timer that ended just before a use could cancel it finds the user here. */
    private suspend fun rest() = gate.withLock {
        val unused = synchronized(lock) {
            if (users > 0) return@withLock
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
            database?.also {
                users++
                timer?.cancel()
            }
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
