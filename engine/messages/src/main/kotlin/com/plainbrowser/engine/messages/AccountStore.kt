package com.plainbrowser.engine.messages

import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseException

/**
 * The store in the hands of one session of an account. Each read and write asks inside its own transaction whether the session is still on, so that work
 * begun before Sign Out never writes after it, however long it waited for its turn (docs/plan/05, MS-622). [StoreFolder] hands it out, and the next one ends it.
 */
class AccountStore internal constructor(private val store: MessagesStore, private val onDamage: () -> Unit = {}) {
    @Volatile private var isOver = false

    internal val beginning get() = store.beginning

    private fun check() { if (isOver) throw StoreRetired() }

    /** A store that was closed under a session that is over says what it is. */
    private inline fun <T> told(work: () -> T): T = try { work() } catch (error: DatabaseException) {
        check()
        if (StoreDamage.isDamage(error)) onDamage()
        throw error
    }

    suspend fun <T> read(body: (Database) -> T): T = told { store.read { db -> check(); body(db).also { check() } } }

    /** As [MessagesStore.write]. The session may end while [body] runs: then nothing of it stays. */
    suspend fun <T> write(kind: Write = Write.LASTING, body: (Database) -> T): T = told { store.write(kind) { db -> check(); body(db).also { check() } } }

    /** As the other [MessagesStore.write]. */
    suspend fun <T> write(wipes: (T) -> Boolean, body: (Database) -> T): T = told { store.write(wipes) { db -> check(); body(db).also { check() } } }

    /** Ends it, in the writer's turn ([MessagesStore.inTurn]): then no write of it is under way, and none will come. */
    internal fun end() { isOver = true }

    /** Ends it for good. When this returns, no write of this session is under way, and none will come. */
    suspend fun retire() {
        isOver = true
        // The writer has one turn at a time: this one comes after a write that asked just before.
        val _ = runCatching { store.inTurn { } }
    }
}
