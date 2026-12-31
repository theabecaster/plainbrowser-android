package com.plainbrowser.core.sqlite

import com.plainbrowser.core.sqlitenative.SQLiteNative

/**
 * Hears of commits that changed one of its tables: once for each commit, after it, in their order, never for a rollback.
 * Called on the writer's view, so it must return at once; SQL it wants belongs in an operation of its own. What it throws
 * goes to the database's `onCallbackFailure`, which ends the app by default, as a trap in a callback does on iOS. Where that
 * returns, the other observers still hear. Registered twice, it still hears once, and one removal ends it.
 */
class ChangeObserver internal constructor(
    val tables: Set<String>,
    /** Called on the writer's view once the database closed, after the last commit. It is registered no more then. */
    internal val onClose: () -> Unit,
    internal val onChange: (commit: Long) -> Unit,
) {
    constructor(tables: Set<String>, onChange: (commit: Long) -> Unit) : this(tables, {}, onChange)
}

/**
 * What a writer's transactions changed, and who wants to know. The hooks themselves are in C and only set bits there, so
 * a changed row costs no call into Kotlin. Touched on the writer's view only.
 */
internal class ChangeRegistry(private val connection: Long) {
    class Callback(val registration: Long, val onCommit: (Database) -> Unit, val onRollback: (Database) -> Unit)

    /** A transaction that ended, taken out for its delivery. */
    class End(
        val isCommit: Boolean,
        val isRollback: Boolean,
        val outcome: Connection.Outcome,
        /** The slots it changed. */
        val dirty: Long,
        /** Slots that earlier transactions changed and that nobody heard of yet. */
        val kept: Long,
        /** Callbacks registered from here on wait for the next transaction. */
        val registrationLimit: Long,
    )

    private val slots = arrayOfNulls<String>(SLOTS)

    /** Bit n: slot n is one of its tables. The slots belong to this registration, not to the observer. */
    private val observers = LinkedHashMap<ChangeObserver, Long>()
    private val callbacks = ArrayDeque<Callback>()
    private var nextRegistration = 0L

    /** 0 none, 1 commit, 2 rollback, as the last hook reported. */
    private var ended = 0
    private var registrationsAtEnd = 0L

    /** Changes that a failed statement committed: they are reported with the next commit. */
    private var kept = 0L
    private var commits = 0L

    /** Ends that a callback's own statements caused, in order. */
    val deferred = ArrayDeque<End>()
    var isDelivering = false

    val hasUndeliveredEnd: Boolean get() = ended != 0
    val observedTableCount: Int get() = slots.count { it != null }

    fun note(transactionEnd: Int) {
        if (transactionEnd == 0) return
        ended = transactionEnd
        registrationsAtEnd = nextRegistration
    }

    fun add(onCommit: (Database) -> Unit, onRollback: (Database) -> Unit) {
        callbacks += Callback(nextRegistration++, onCommit, onRollback)
    }

    fun detachEnd(outcome: Connection.Outcome): End {
        val dirty = if (observers.isEmpty()) 0L else SQLiteNative.takeDirty(connection)
        val earlier = kept
        kept = 0
        // With no hook heard, a statement ended an empty transaction: that counts as a commit.
        val limit = if (ended == 0) nextRegistration else registrationsAtEnd
        return End(ended == 1, ended == 2, outcome, dirty, earlier, limit).also { ended = 0 }
    }

    /** Nobody hears of this end. What it committed is reported with the next commit; what it rolled back never happened. */
    fun keepForNext(end: End) {
        kept = kept or end.kept or if (end.isRollback) 0L else end.dirty
    }

    fun takeCallbacks(end: End): List<Callback> = buildList {
        while (callbacks.isNotEmpty() && callbacks.first().registration < end.registrationLimit) add(callbacks.removeFirst())
    }

    /** Numbers the commit and tells every observer of a table it changed. */
    fun tellObservers(end: End, reportingFailure: (() -> Unit) -> Unit) {
        val commit = ++commits
        val changed = end.dirty or end.kept
        observers.filterValues { it and changed != 0L }.keys.forEach { reportingFailure { it.onChange(commit) } }
    }

    /** Returns whether a table is observed that was not. */
    fun add(observer: ChangeObserver): Boolean {
        if (observer in observers) return false
        observer.tables.forEach { DatabaseException.refuseNUL(it, "the name of a table") }
        var isNew = false
        var mask = 0L
        try {
            for (table in observer.tables) {
                var slot = slots.indexOfFirst { it != null && it.equals(table, ignoreCase = true) }
                if (slot < 0) {
                    slot = slots.indexOf(null)
                    check(slot >= 0) { "too many observed tables" }
                    val code = SQLiteNative.setObservedTable(connection, slot, table)
                    if (code != ResultCode.OK) throw DatabaseException(code)
                    slots[slot] = table
                    kept = kept and (1L shl slot).inv()
                    isNew = true
                }
                mask = mask or (1L shl slot)
            }
        } catch (error: Throwable) {
            // The slots it took already serve nobody.
            val _ = freeSlots()
            throw error
        }
        observers[observer] = mask
        return isNew
    }

    /** Returns whether a table is no longer observed. */
    fun remove(observer: ChangeObserver): Boolean {
        observers -= observer
        return freeSlots()
    }

    /** The connection is closed. Returns who observed it. */
    fun close(): List<ChangeObserver> = observers.keys.toList().also {
        observers.clear()
        slots.fill(null)
    }

    private fun freeSlots(): Boolean {
        val used = observers.values.fold(0L, Long::or)
        val free = slots.indices.filter { slots[it] != null && used and (1L shl it) == 0L }
        for (slot in free) {
            slots[slot] = null
            SQLiteNative.setObservedTable(connection, slot, null)
        }
        return free.isNotEmpty()
    }

    private companion object {
        const val SLOTS = 64
    }
}
