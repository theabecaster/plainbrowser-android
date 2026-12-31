package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.Bytes32
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.ResultCode
import com.plainbrowser.core.sqlite.Row

/** What a store of Messages has for the account's history that has not gone up, as it lies there. [key]: the account's key that this phone trusts, if the store knows one. */
internal class UnsentRows(val account: ID16, val key: Bytes32?, val forgets: List<ID16>, val records: List<Record>) {
    /** The [plain] record is not sealed yet. */
    class Record(val id: ID16, val plain: ByteArray, val createdAt: Long) { override fun toString() = "Record" }

    override fun toString() = "UnsentRows"

    companion object {
        /**
         * Each table by itself: of a damaged one what comes before the damage counts, and one that has not the columns that are asked for gives nothing. So nothing is asked of SQLite that needs the
         * whole table first, such as an order.
         *
         * @param signedIn who is signed in, or null when nobody can say. A store of somebody else gives nothing.
         * @throws DatabaseException it may be read later
         */
        fun of(db: Database, signedIn: ID16?): UnsentRows? {
            /** False: not all of it could be read, and it never can. */
            fun rows(sql: String, read: (Row) -> Unit): Boolean = try {
                val _ = db.fetchAll(sql, read = read)
                true
            } catch (error: DatabaseException) {
                if (mayHeal(error)) throw error
                false
            }
            var named: ID16? = null
            var isNonsense = false
            val isRead = rows("SELECT account_id FROM account WHERE id = 1") { row -> named = row.text(0)?.let(ID16::parse); isNonsense = named == null }
            // Its own row may be what is damaged.
            val account = named ?: signedIn.takeIf { isNonsense || !isRead } ?: return null
            if (signedIn != null && signedIn != account) return null
            var key: Bytes32? = null
            var contact: Long? = null
            val _ = rows("SELECT self_contact_id FROM account WHERE id = 1") { contact = it.long(0) }
            contact?.let { id -> val _ = rows("SELECT account_key FROM contact WHERE id = $id") { key = it.blob(0)?.let(Bytes32::of) } }
            val forgets = ArrayList<ID16>()
            val _ = rows("SELECT record_id FROM history_forget") { row -> row.blob(0)?.let(ID16::of)?.let { forgets += it } }
            val records = ArrayList<Record>()
            val _ = rows("SELECT record_id, record, created_at FROM history_out") { row ->
                row.blob(0)?.let(ID16::of)?.let { records += Record(it, row.blob(1) ?: ByteArray(0), row.long(2)) }
            }
            return UnsentRows(account, key, forgets, records.sortedBy { it.createdAt })
        }

        /** False for damage, and for what SQLite says of a form of the file that it does not know, and of a table or a column that is not there: no waiting changes that. */
        fun mayHeal(error: DatabaseException) = !StoreDamage.isDamage(error) && error.resultCode != ResultCode.ERROR
    }
}
