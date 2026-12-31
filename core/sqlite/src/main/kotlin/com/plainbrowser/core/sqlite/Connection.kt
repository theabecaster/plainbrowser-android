package com.plainbrowser.core.sqlite

import com.plainbrowser.core.sqlitenative.EndedResult
import com.plainbrowser.core.sqlitenative.NativeFailure
import com.plainbrowser.core.sqlitenative.NativeFunction
import com.plainbrowser.core.sqlitenative.NativeTrace
import com.plainbrowser.core.sqlitenative.SQLiteNative
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration

internal enum class ConnectionRole {
    WRITER,
    READER,
    MEMORY,

    /** Reads a file that a stranger made ([readStrangersFile]). */
    STRANGER,

    /** Reads a file that nobody has open, and leaves it and all beside it as it is ([readAtRest]). */
    AT_REST,
}

/** What a connection does around the body of an operation. */
internal enum class OperationKind {
    /** `BEGIN IMMEDIATE`, the body, `COMMIT`. */
    WRITE,

    /** The same between `PRAGMA synchronous = FULL` and `NORMAL`: the log is synced at the commit (https://www.sqlite.org/pragma.html#pragma_synchronous). */
    WRITE_DURABLY,

    /** The body alone. */
    WRITE_WITHOUT_TRANSACTION,

    /** `BEGIN DEFERRED`, the schema check, the body, `COMMIT`. */
    READ,

    /** The same between `PRAGMA query_only = 1` and `0`, on the one connection of a database in memory. */
    READ_IN_MEMORY,
}

/** How long a reader waits for a lock (iOS's value). */
internal const val READER_BUSY_MILLISECONDS = 10_000

/**
 * How long the writer waits for the WAL's write lock before its write fails as busy (iOS's value). It is the only one that
 * writes, but a reader takes that lock for a moment when it finds the WAL's index half written.
 */
internal const val WRITER_BUSY_MILLISECONDS = 5_000

/**
 * One SQLite connection: its setup, statements and their cache, transactions, and what happens after a commit. The twin of
 * iOS's `NativeConnection`. Not safe for threads: [SerialConnection] lets one operation at a time touch it.
 */
internal class Connection private constructor(
    val handle: Long,
    private val role: ConnectionRole,
    private val path: String,
    private val busyMilliseconds: Int,
    private val onCallbackFailure: (Throwable) -> Unit,
) {
    private val database = Database(this)

    /**
     * The thread of the operation, or of the setup, that runs now. Another thread may see an old value, but never itself:
     * only a thread that has the operation writes itself here, and it takes itself out again.
     */
    private var owner: Thread? = null

    /** Whether the caller is inside the operation that runs now. */
    val isLive: Boolean get() = owner === Thread.currentThread()

    /** Numbers the operations. */
    var operation = 1L
        private set
    var isClosed = false
        private set

    /** Kept from the results of ended statements, so asking costs no call. */
    var isInsideTransaction = false
        private set

    private var cancellation: OperationCancellation? = null

    /** Stepped since their last reset, in order. */
    private val active = ArrayList<Statement>()

    /** Statements outside the caches. What is left of them is closed when the operation ends. */
    private val loose = LinkedHashSet<Statement>()
    private val publicCache = HashMap<String, Statement>()
    private val internalCache = HashMap<String, Statement>()
    private val prepared = LongArray(3)

    private var schemaVersion: Long? = null
    private var schemaTables: List<String>? = null
    private val tablesOfSchema = HashMap<String, Set<String>>()

    private var queryOnlyDepth = 0
    private var isInTransactionBlock = false

    /** The callback that runs now, 0 for none, and how many ran. */
    private var callback = 0L
    private var callbacks = 0L

    /** While a block runs whose transaction this class began and will end. */
    private var isTransactionManaged = false
    private val isReader = role == ConnectionRole.READER || role == ConnectionRole.STRANGER || role == ConnectionRole.AT_REST
    private val isReadOnly: Boolean get() = isReader || queryOnlyDepth > 0

    val changes: ChangeRegistry? = if (isReader) null else ChangeRegistry(handle)

    // MARK: Setup

    private fun setUp(prepare: (Database) -> Unit) {
        owner = Thread.currentThread()
        try {
            if (busyMilliseconds > 0) SQLiteNative.busyTimeout(handle, busyMilliseconds)
            executeUncached("PRAGMA foreign_keys = ON")
            if (role == ConnectionRole.STRANGER) distrust()
            if (role == ConnectionRole.AT_REST) {
                SQLiteNative.keepLog(handle)
                // Before the first look: so SQLite has the index of the log in memory, and makes no file for it (https://www.sqlite.org/wal.html#noshm).
                executeUncached("PRAGMA locking_mode = EXCLUSIVE")
            }
            prepare(database)
            // Fail early on a file that is not a database.
            makeStatement("SELECT * FROM sqlite_master LIMIT 1", isPersistent = false).use { it.step() }
            if (role == ConnectionRole.WRITER) setUpWAL()
        } finally {
            finishStatements()
            operation++
            owner = null
        }
    }

    private fun distrust() {
        val code = SQLiteNative.distrust(handle, LONGEST_OF_A_STRANGER, LONGEST_SCHEMA_OF_A_STRANGER, TURNS_FOR_A_SCHEMA)
        if (code != ResultCode.OK) throw DatabaseException(code, detail = errorMessage(code))
        executeUncached("PRAGMA query_only = ON")
        // SQLite would build one in memory, as large as the table, when the file has none that fits.
        executeUncached("PRAGMA automatic_index = OFF")
        // SQLite's own advice for such files: a page that is damaged is found before it is used.
        executeUncached("PRAGMA cell_size_check = ON")
    }

    /** What a stranger's file may cost from now on, in work of the calling thread. Its schema has been read: that had a smaller limit. */
    fun allow(time: Duration) = SQLiteNative.allowTime(handle, time.inWholeNanoseconds)

    private fun setUpWAL() {
        val mode = database.fetchOne("PRAGMA journal_mode = WAL") { it.text(0) }
        if (mode != "wal") throw DatabaseException("could not activate WAL Mode")
        executeUncached("PRAGMA synchronous = NORMAL")
        // A reader cannot open the file while there is no WAL. GRDB's way to make one, kept with its table name.
        if (File("$path-wal").length() == 0L) {
            inTransaction(isImmediate = true) {
                executeUncached("CREATE TABLE grdb_issue_102 (id INTEGER PRIMARY KEY)")
                executeUncached("DROP TABLE grdb_issue_102")
            }
        }
    }

    /** Runs on the connection's view. The second call does nothing. */
    fun close() {
        if (isClosed) return
        finishStatements()
        (publicCache.values + internalCache.values).forEach(Statement::finalizeNow)
        publicCache.clear()
        internalCache.clear()
        val code = SQLiteNative.close(handle)
        if (code != ResultCode.OK) throw DatabaseException(code, SQLiteNative.errorMessage(handle))
        isClosed = true
        changes?.close()?.forEach { observer ->
            runCatching(observer.onClose).exceptionOrNull()?.let { report(listOf(it)) }
        }
    }

    // MARK: Operations

    fun <T> perform(kind: OperationKind, cancellation: OperationCancellation, body: (Database) -> T): T {
        this.cancellation = cancellation
        owner = Thread.currentThread()
        val result = runCatching {
            when (kind) {
                OperationKind.WRITE -> inTransaction(isImmediate = true) { body(database) }
                OperationKind.WRITE_DURABLY -> durably { inTransaction(isImmediate = true) { body(database) } }
                OperationKind.WRITE_WITHOUT_TRANSACTION -> {
                    val value = runCatching { body(database) }
                    if (isInsideTransaction) {
                        rollback()
                        // The block's own error says more.
                        value.exceptionOrNull()?.let { throw it }
                        error("a transaction was left open at the end of a database access")
                    }
                    value.getOrThrow()
                }
                OperationKind.READ -> read(body)
                OperationKind.READ_IN_MEMORY -> readOnly { inTransaction(isImmediate = false) { body(database) } }
            }
        }
        val failure = endOperation()
        // The block's own error comes first.
        if (failure != null && result.isSuccess) throw failure
        return result.getOrThrow()
    }

    /** A block inside its transaction, which it can neither end nor begin again. */
    private inline fun <T> managed(body: () -> T): T {
        val before = isTransactionManaged
        isTransactionManaged = true
        try {
            return body()
        } finally {
            isTransactionManaged = before
        }
    }

    private fun <T> read(body: (Database) -> T): T {
        executeUncached("BEGIN DEFERRED TRANSACTION")
        try {
            clearSchemaCacheIfNeeded()
            return managed { body(database) }
        } finally {
            // Whatever happens, leave the transaction. Nothing is lost when a read's COMMIT fails.
            val _ = runCatching { executeUncached("COMMIT TRANSACTION") }.onFailure { val _ = runCatching { rollback() } }
        }
    }

    /** Returns the first error of a statement that the block left on a row, which ends only now. */
    private fun endOperation(): Exception? {
        var failure: Exception? = null
        // A reset can end a statement's own transaction (an INSERT … RETURNING read to its first row commits there), and a
        // callback that hears of it can leave another one. So go on until nothing is left to deliver.
        do {
            while (active.isNotEmpty()) resetReturningError(active.last()).let { failure = failure ?: it }
            deliverIfNeeded(wasInTransaction = false, Outcome.SUCCEEDED)
            deliverDeferred()
        } while (active.isNotEmpty() || (!isInsideTransaction && changes?.hasUndeliveredEnd == true))
        finishStatements()
        cancellation = null
        operation++
        owner = null
        return failure
    }

    private fun finishStatements() {
        resetActiveStatements()
        loose.forEach(Statement::finalizeNow)
        loose.clear()
    }

    /** Where nothing is left that an error could change: the connection closes, or its transaction is rolled back. */
    private fun resetActiveStatements() {
        while (active.isNotEmpty()) {
            val _ = resetReturningError(active.last())
        }
    }

    private inline fun <T> inTransaction(isImmediate: Boolean, body: () -> T): T {
        executeUncached(if (isImmediate) "BEGIN IMMEDIATE TRANSACTION" else "BEGIN DEFERRED TRANSACTION")
        val wasInBlock = isInTransactionBlock
        isInTransactionBlock = true
        try {
            val value = managed(body)
            // Tell a transaction that SQLite rolled back by itself from one that COMMIT does not find.
            checkForAbortedTransaction(null)
            isInTransactionBlock = wasInBlock
            executeUncached("COMMIT TRANSACTION")
            return value
        } catch (error: Throwable) {
            isInTransactionBlock = wasInBlock
            val _ = runCatching { rollback() }
            throw error
        }
    }

    /** SQLite changes this outside a transaction only. Were it left on, every later commit would be slower, and as right. */
    private inline fun <T> durably(body: () -> T): T {
        executeUncached("PRAGMA synchronous = FULL")
        try {
            return body()
        } finally {
            val _ = runCatching { ignoringInterruption { executeUncached("PRAGMA synchronous = NORMAL") } }
        }
    }

    /** The same for a migration, which runs outside [OperationKind.WRITE]. */
    fun <T> transaction(body: () -> T): T = inTransaction(isImmediate = true, body)

    private fun rollback() {
        if (isInsideTransaction) ignoringInterruption { executeUncached("ROLLBACK TRANSACTION") }
    }

    private inline fun <T> readOnly(body: () -> T): T {
        if (queryOnlyDepth == 0) {
            // SQLite applies this pragma when it compiles it. An interrupt in its step would throw and leave it on, and
            // every later write would fail. The cancel still stops the read, at its next statement.
            val cancellation = cancellation
            if (cancellation == null) executeUncached("PRAGMA query_only = 1")
            else cancellation.suppressing { executeUncached("PRAGMA query_only = 1") }
        }
        queryOnlyDepth++
        val result = runCatching(body)
        queryOnlyDepth--
        if (queryOnlyDepth == 0) {
            val _ = runCatching { ignoringInterruption { executeUncached("PRAGMA query_only = 0") } }
                .onFailure { if (result.isSuccess) throw it }
        }
        return result.getOrThrow()
    }

    /** After an interrupt: resets every statement and tries once more, out of the cancel's reach. */
    private fun ignoringInterruption(body: () -> Unit) {
        try {
            body()
        } catch (error: Exception) {
            if (!isInterruption(error)) throw error
            resetActiveStatements()
            cancellation?.suppressing(body) ?: body()
        }
    }

    private fun isInterruption(error: Exception) = error is CancellationException ||
        (error is DatabaseException && (error.resultCode == ResultCode.INTERRUPT || error.resultCode == ResultCode.ABORT))

    private fun checkForAbortedTransaction(sql: String?) {
        if (isInTransactionBlock && !isInsideTransaction) throw DatabaseException(ResultCode.ABORT, "Transaction was aborted", sql)
    }

    // MARK: Making statements

    /** SQLite's text for the error that a call just returned. */
    fun errorMessage(code: Int): String? = if (code and 0xFF == ResultCode.MISUSE) null else SQLiteNative.errorMessage(handle)

    /** Compiles the first statement at [offset]. Null when only white space and comments are left. */
    private fun compile(text: ByteArray, offset: Int, isPersistent: Boolean, isCached: Boolean = false): Statement? {
        val code = prepare(text, offset, isPersistent)
        if (code != ResultCode.OK) throw failure(code, String(text, offset, text.size - offset, Charsets.UTF_8))
        if (prepared[0] == 0L) return null
        val sql = String(text, offset, prepared[1].toInt() - offset, Charsets.UTF_8).trim { it.isWhitespace() || it == ';' }
        return Statement(this, prepared[0], sql, prepared[2].toInt(), isCached).also { if (!isCached) loose += it }
    }

    /** Into [prepared], which holds nothing of an earlier call when this one fails. */
    private fun prepare(text: ByteArray, offset: Int, isPersistent: Boolean): Int {
        prepared.fill(0)
        return SQLiteNative.prepare(handle, text, offset, isPersistent, prepared)
    }

    /** What to throw for [code]: a cancel that reached SQLite as an interrupt is a cancellation. */
    private fun failure(code: Int, sql: String): Exception =
        if (isInterruptCode(code) && cancellation?.interruptsNow == true) CancellationException("cancelled")
        else DatabaseException(code, sql = sql, detail = errorMessage(code))

    fun makeStatement(sql: String, isPersistent: Boolean, isCached: Boolean = false): Statement {
        DatabaseException.refuseNUL(sql, "SQL")
        val text = sql.encodeToByteArray()
        val statement = compile(text, 0, isPersistent, isCached) ?: throw DatabaseException(ResultCode.ERROR, "empty statement", sql)
        var next = prepared[1].toInt()
        while (next < text.size) {
            val start = next
            val code = prepare(text, start, isPersistent = false)
            if (code != ResultCode.OK && code and 0xFF != ResultCode.ERROR) {
                throw failure(code, sql).also { finalize(statement) }
            }
            // One that compiles, or text that does not.
            if (code != ResultCode.OK || prepared[0] != 0L) {
                if (code == ResultCode.OK) SQLiteNative.finalizeStatement(prepared[0])
                finalize(statement)
                throw DatabaseException(
                    ResultCode.MISUSE,
                    "Multiple statements found. To execute multiple statements, use Database.execute(sql) instead.",
                    sql,
                )
            }
            next = prepared[1].toInt()
            if (next == start) break
        }
        return statement
    }

    fun cachedStatement(sql: String) = cached(publicCache, sql)

    fun recordStatement(sql: String) = cached(internalCache, sql)

    private fun cached(cache: HashMap<String, Statement>, sql: String): Statement {
        val kept = cache[sql] ?: return makeStatement(sql, isPersistent = true, isCached = true).also { cache[sql] = it }
        // A caller further out reads its rows. To start it here would start that read again.
        return if (kept.leasedIn == operation) makeStatement(sql, isPersistent = false) else kept
    }

    fun finalize(statement: Statement) {
        loose -= statement
        statement.finalizeNow()
    }

    fun execute(sql: String, arguments: StatementArguments) {
        DatabaseException.refuseNUL(sql, "SQL")
        val text = sql.encodeToByteArray()
        var next = 0
        var used = 0
        while (next < text.size) {
            val statement = compile(text, next, isPersistent = false)
            val end = prepared[1].toInt()
            statement?.use {
                used += it.start(arguments, from = used, allowsRemaining = true)
                while (it.step()) {}
            }
            if (end == next) break
            next = end
        }
        if (used < arguments.values.size) {
            throw DatabaseException(ResultCode.MISUSE, "wrong number of statement arguments: ${arguments.values.size}")
        }
    }

    /** Transaction control and pragmas, which are not worth keeping prepared on every connection. */
    private fun executeUncached(sql: String) = makeStatement(sql, isPersistent = false).use { while (it.step()) {} }

    // MARK: Running statements

    fun checkLive() = check(isLive) { "a statement was used outside its operation, or on another thread" }

    fun checkUse(statement: Statement) {
        checkLive()
        check(statement.handle != 0L) { "the statement is closed" }
    }

    fun step(statement: Statement): Boolean {
        if (!statement.isActive) willStart(statement)
        val result = SQLiteNative.step(handle, statement.handle)
        if (result == ResultCode.ROW) return true
        didEnd(statement, result)
        return false
    }

    private fun willStart(statement: Statement) {
        checkUse(statement)
        if (isTransactionManaged && statement.controlsTransaction) {
            throw DatabaseException(ResultCode.MISUSE, "a block cannot begin or end the transaction it runs in", statement.sql)
        }
        checkForAbortedTransaction(statement.sql)
        if (cancellation?.interruptsNow == true && !statement.runsWhenCancelled(isReadOnly)) throw CancellationException("cancelled")
        statement.isActive = true
        statement.wasInTransaction = isInsideTransaction
        statement.callback = callback
        active += statement
    }

    /** The step returned no row: an end or an error. */
    private fun didEnd(statement: Statement, result: Int) {
        val code = EndedResult.code(result)
        // The message first: the reset clears it.
        val error = if (code == ResultCode.DONE) null else failure(code, statement.sql)
        note(result)
        // Its code says the step's error again, which is on its way.
        note(end(statement))
        if (error == null) {
            if (statement.invalidatesSchema) clearSchemaCache()
        } else {
            // SQLite may not restore a statement that failed, so a cache does not use it again.
            evict(statement)
        }
        deliverIfNeeded(
            statement.wasInTransaction,
            outcome(error),
        )
        if (error != null) throw error
    }

    private fun outcome(error: Exception?) = when (error) {
        null -> Outcome.SUCCEEDED
        is CancellationException -> Outcome.CANCELLED
        else -> Outcome.FAILED
    }

    /** Resets a statement that stands on a row, and raises what that ran into. */
    fun reset(statement: Statement) {
        resetReturningError(statement)?.let { throw it }
    }

    /**
     * The same where an error is on its way already. A statement that writes and was not read to its end (INSERT …
     * RETURNING) commits in its reset, outside a transaction. So a reset can find the disk full or a key broken.
     */
    fun resetReturningError(statement: Statement): Exception? {
        val result = end(statement)
        val code = EndedResult.code(result)
        val error = if (code == ResultCode.OK) null else failure(code, statement.sql)
        note(result)
        if (error != null) {
            evict(statement)
            deliverIfNeeded(statement.wasInTransaction, outcome(error))
        }
        return error
    }

    private fun end(statement: Statement): Int {
        statement.isActive = false
        statement.leasedIn = 0
        statement.generation++
        val index = active.lastIndexOf(statement)
        if (index >= 0) active.removeAt(index)
        return SQLiteNative.reset(handle, statement.handle)
    }

    private fun note(result: Int) {
        isInsideTransaction = !EndedResult.isAutocommit(result)
        changes?.note(EndedResult.transactionEnd(result))
    }

    private fun isInterruptCode(code: Int) = code and 0xFF == ResultCode.INTERRUPT || code and 0xFF == ResultCode.ABORT

    // MARK: After a transaction

    /** How the statement that ended a transaction ended itself. */
    enum class Outcome { SUCCEEDED, FAILED, CANCELLED }

    private fun deliverIfNeeded(wasInTransaction: Boolean, outcome: Outcome) {
        val changes = changes ?: return
        if (isInsideTransaction) return
        if (!wasInTransaction && !changes.hasUndeliveredEnd) return
        val end = changes.detachEnd(outcome)
        if (end.isRollback) forgetSchema()
        // A callback's own statement ended this one: it is reported once the callbacks that run now have run.
        if (changes.isDelivering) {
            changes.deferred += end
        } else {
            deliver(end, changes)
            deliverDeferred()
        }
    }

    private fun deliver(end: ChangeRegistry.End, changes: ChangeRegistry) {
        // A statement that failed and took its transaction with it is not reported: callbacks wait for the next one. A
        // cancelled statement's rollback is, so that a later write's commit never runs a cancelled write's callbacks.
        if (end.outcome == Outcome.FAILED || (end.outcome == Outcome.CANCELLED && !end.isRollback)) {
            changes.keepForNext(end)
            return
        }
        // A read is not reported. What an earlier failed statement left waits for the next transaction.
        if (queryOnlyDepth > 0) {
            changes.keepForNext(end)
            return
        }
        if (end.isRollback) changes.keepForNext(end)
        val callbacks = changes.takeCallbacks(end)
        val deliver = {
            if (!end.isRollback) changes.tellObservers(end, ::runCallback)
            callbacks.forEach { runCallback { if (end.isRollback) it.onRollback(database) else it.onCommit(database) } }
        }
        changes.isDelivering = true
        try {
            cancellation?.suppressing(deliver) ?: deliver()
        } finally {
            changes.isDelivering = false
        }
    }

    /**
     * The boundary around every callback. The transaction it hears of is over, so nothing it does may change that write's
     * result or reach the next callback: what it throws, the statements it leaves on a row and the transaction it leaves open
     * are its own failures. They are cleared away here and go to [onCallbackFailure].
     */
    private fun runCallback(body: () -> Unit) {
        val failures = ArrayList<Throwable>()
        val outer = callback
        val own = ++callbacks
        callback = own
        try {
            runCatching(body).exceptionOrNull()?.let { failures += it }
            // The block around it may still read rows of its own: those stay.
            while (true) {
                val left = active.lastOrNull { it.callback == own } ?: break
                resetReturningError(left)?.let { failures += it }
                // It may have committed. That is an end of its own, before the rollback below.
                deliverIfNeeded(wasInTransaction = false, Outcome.SUCCEEDED)
            }
            if (isInsideTransaction) {
                failures += IllegalStateException("a callback left a transaction open")
                runCatching { rollback() }.exceptionOrNull()?.let { failures += it }
            }
        } finally {
            callback = outer
        }
        report(failures)
    }

    /** What the app's own code hears in the middle of the connection's work. It is refused the database. */
    private inline fun <T> withoutDatabase(body: () -> T): T {
        val before = owner
        owner = null
        try {
            return body()
        } finally {
            owner = before
        }
    }

    private fun report(failures: List<Throwable>) = failures.forEach { error ->
        withoutDatabase { val _ = runCatching { onCallbackFailure(error) } }
    }

    private fun deliverDeferred() {
        val changes = changes ?: return
        if (changes.isDelivering) return
        while (changes.deferred.isNotEmpty()) deliver(changes.deferred.removeFirst(), changes)
    }

    fun afterNextTransaction(onCommit: (Database) -> Unit, onRollback: (Database) -> Unit) {
        check(!isReadOnly) { "a read-only transaction is not reported" }
        changes!!.add(onCommit, onRollback)
    }

    fun observe(observer: ChangeObserver) {
        if (isClosed) throw DatabaseException.closed()
        // A statement compiled before its table was observed may empty the table in one go, unseen by the hook.
        if (changes!!.add(observer)) clearStatementCaches()
    }

    fun stopObserving(observer: ChangeObserver) {
        if (!isClosed && changes!!.remove(observer)) clearStatementCaches()
    }

    // MARK: Schema

    fun tableExists(name: String): Boolean {
        val wanted = name.lowercase()
        return schemaTableNames().any { wanted in tables(it) }
    }

    /** Temp first, since it hides the others, then main and what is attached. */
    private fun schemaTableNames(): List<String> = schemaTables ?: database.fetchAll("PRAGMA database_list") { row ->
        when (val schema = row.text(1)) {
            "main" -> "sqlite_master"
            "temp" -> "sqlite_temp_master"
            else -> "$schema.sqlite_master"
        }
    }.sortedByDescending { it == "sqlite_temp_master" }.also { schemaTables = it }

    private fun tables(schemaTable: String): Set<String> = tablesOfSchema.getOrPut(schemaTable) {
        database.fetchAll("SELECT type, name, tbl_name, sql FROM $schemaTable") { row ->
            row.text(1)?.lowercase().takeIf { row.text(0) == "table" }
        }.filterNotNull().toSet()
    }

    /** A reader sees a table that the writer changed: the version is compared at the start of each read. */
    private fun clearSchemaCacheIfNeeded() {
        val version = cached(internalCache, "PRAGMA schema_version").fetchOne { it.long(0) }
        if (version != schemaVersion) {
            schemaVersion = version
            clearSchemaCache()
        }
    }

    private fun forgetSchema() {
        schemaTables = null
        tablesOfSchema.clear()
    }

    private fun clearSchemaCache() {
        forgetSchema()
        clearStatementCaches()
    }

    /** A block may still hold one of these, so they are closed when the operation ends. */
    private fun clearStatementCaches() {
        for (cache in listOf(publicCache, internalCache)) {
            cache.values.forEach(::loosen)
            cache.clear()
        }
        if (!isLive) finishStatements()
    }

    private fun loosen(statement: Statement) {
        statement.isCached = false
        loose += statement
    }

    private fun evict(statement: Statement) {
        if (!statement.isCached) return
        if (publicCache.values.remove(statement) || internalCache.values.remove(statement)) loosen(statement)
    }

    // MARK: Memory, functions, checkpoint, trace

    /** Outside any operation. After [close] it does nothing. */
    fun releaseMemory() {
        if (isClosed) return
        clearSchemaCache()
        schemaVersion = null
        SQLiteNative.releaseMemory(handle)
    }

    fun add(function: DatabaseFunction) {
        DatabaseException.refuseNUL(function.name, "the name of a function")
        // In the middle of a step, where the statement that runs this must not be touched: neither by the function, nor by what turns its
        // exception into words, which is the exception's own code.
        val bridge = NativeFunction { arguments -> withoutDatabase { answer(function, arguments) } }
        val code = SQLiteNative.createFunction(handle, function.name, function.argumentCount, function.isPure, bridge)
        if (code != ResultCode.OK) throw DatabaseException(code, detail = errorMessage(code))
    }

    /** Nothing may be thrown through SQLite's own code. */
    private fun answer(function: DatabaseFunction, arguments: Array<Any?>): Any? = try {
        when (val value = DatabaseValue.of(function.body(arguments.map(DatabaseValue::of)))) {
            DatabaseValue.Null -> null
            is DatabaseValue.Integer -> value.value
            is DatabaseValue.Real -> value.value
            is DatabaseValue.Text -> value.value
            is DatabaseValue.Blob -> value.bytes
        }
    } catch (error: DatabaseException) {
        NativeFailure(error.extendedResultCode, error.detail ?: error.message)
    } catch (error: Throwable) {
        NativeFailure(ResultCode.ERROR, runCatching { error.toString() }.getOrElse { error.javaClass.name })
    }

    fun checkpoint(mode: CheckpointMode, waitMilliseconds: Int) {
        // Not the writer's own timeout: a checkpoint must not hold up the writer while a long read ends.
        SQLiteNative.busyTimeout(handle, waitMilliseconds)
        try {
            val code = SQLiteNative.checkpoint(handle, mode.ordinal)
            if (code != ResultCode.OK) throw DatabaseException(code, detail = errorMessage(code))
        } finally {
            SQLiteNative.busyTimeout(handle, busyMilliseconds)
        }
    }

    fun trace(body: ((TraceEvent) -> Unit)?) {
        SQLiteNative.setTrace(
            handle,
            body?.let { hear ->
                // In the middle of a step. Without the database nothing can be left behind, so failures are all there is.
                NativeTrace { sql, expandedSQL ->
                    withoutDatabase<Unit> {
                        runCatching { hear(TraceEvent(trimmed(sql), trimmed(expandedSQL))) }.exceptionOrNull()?.let { report(listOf(it)) }
                    }
                }
            },
        )
    }

    private fun trimmed(sql: String) = sql.trim { it.isWhitespace() || it == ';' }

    companion object {
        private const val READ_ONLY = 1
        private const val READ_WRITE_CREATE = 2 or 4
        private const val URI = 0x40

        /** Bytes. No address and no title is a tenth of it, and a row that claims more is not read into memory. */
        private const val LONGEST_OF_A_STRANGER = 1024 * 1024

        /** Bytes. The longest statement of Firefox's schema has 751. What SQLite makes of one in memory is many times as large. */
        private const val LONGEST_SCHEMA_OF_A_STRANGER = 10_000

        /** Hundreds of steps. A schema takes about eight for each table and index; Firefox has 52 of them, and this is enough for several hundred. */
        private const val TURNS_FOR_A_SCHEMA = 50

        /** `File.length()` says 0 also of a log that cannot be asked, and without it the last commits would seem never to have been. */
        private fun logSize(path: String): Long = try { Files.size(File("$path-wal").toPath()) } catch (_: NoSuchFileException) { 0L } catch (_: IOException) {
            throw DatabaseException(ResultCode.CANTOPEN)
        }

        /** [prepare] runs before any other statement of Plain's. [busyMilliseconds] replaces the role's own, for tests. */
        fun open(
            path: String,
            role: ConnectionRole,
            busyMilliseconds: Int? = null,
            onCallbackFailure: (Throwable) -> Unit,
            prepare: (Database) -> Unit,
        ): Connection {
            DatabaseException.refuseNUL(path, "the path of a database")
            val out = LongArray(1)
            val isStranger = role == ConnectionRole.STRANGER
            val isAtRest = role == ConnectionRole.AT_REST
            val isReader = role == ConnectionRole.READER || isStranger || isAtRest
            val flags = if (isStranger || isAtRest) READ_ONLY or URI else if (isReader) READ_ONLY else READ_WRITE_CREATE
            // Nobody writes the copy, so SQLite needs no lock and no log: a file of Firefox says that it has one. The same of one at rest without a log. With one the log is
            // read too, which needs a lock that a file opened to be read cannot have: so it goes without locks.
            val way = if (isAtRest && logSize(path) > 0L) "vfs=unix-none" else "immutable=1"
            val name = if (isStranger || isAtRest) File(path).absoluteFile.toURI().rawPath.let { "file:$it?mode=ro&$way" } else path
            val code = SQLiteNative.open(name, flags, !isReader, out)
            if (code != ResultCode.OK) {
                val message = if (out[0] == 0L) null else SQLiteNative.errorMessage(out[0]).also { SQLiteNative.close(out[0]) }
                throw DatabaseException(code, detail = message)
            }
            val wait = busyMilliseconds ?: when (role) {
                ConnectionRole.READER, ConnectionRole.STRANGER, ConnectionRole.AT_REST -> READER_BUSY_MILLISECONDS
                ConnectionRole.WRITER -> WRITER_BUSY_MILLISECONDS
                ConnectionRole.MEMORY -> 0
            }
            val connection = Connection(out[0], role, path, wait, onCallbackFailure)
            try {
                connection.setUp(prepare)
            } catch (error: Throwable) {
                // Who refuses a file leaves it as it is: a close would write the log into the database.
                if (role == ConnectionRole.WRITER && File("$path-wal").length() > 0L) SQLiteNative.keepLog(out[0])
                val _ = runCatching { connection.close() }
                throw error
            }
            return connection
        }
    }
}
