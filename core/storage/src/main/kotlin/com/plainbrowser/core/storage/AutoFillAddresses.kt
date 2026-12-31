package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.AutoFillAddress
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.StoredJson
import com.plainbrowser.core.browsercore.autoFillAddressLimit
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseType
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.sqlite.decode
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Why AutoFill's store did not do what it was asked (iOS: `AutoFillStoreError`). It has no text and no cause, for those may name what a person saved. */
class AutoFillFailure(val reason: Reason) : Exception(null, null) {
    enum class Reason {
        /** As many as Plain keeps. */
        Full,

        /** The person said no to the ask, or its window is gone. Nothing is said about it. */
        Cancelled,

        /** The ask had too many tries. */
        NotConfirmed,

        /** The phone has no screen lock, and cards need one. */
        NoLock,

        /** The card is gone, or it is not the one any more that was seen. */
        NotFound,

        /** The store cannot be read or written now. It is not empty, and nothing was changed. */
        Store,
    }
}

/**
 * The saved addresses (iOS: Storage/AutoFillStore.swift; docs/plan/04, D13). They belong to the phone and not to the Plain account, and a clear of the browsing
 * data leaves them.
 */
class AutoFillAddresses internal constructor(private val database: suspend () -> AppDatabase) {
    constructor(databases: Databases) : this(databases::main)

    /**
     * The first saved comes first. One that is damaged is left out and kept, and it counts for the limit.
     *
     * @throws AutoFillFailure also when there are some and none of them can be read
     */
    suspend fun all(): List<AutoFillAddress> = asked {
        val rows = database().writer.read { db ->
            db.fetchAll("SELECT id, fields FROM androidAddress ORDER BY rowid") { address(it.decode(DatabaseType.uuid, 0), it.text(1).orEmpty()) }
        }
        rows.filterNotNull().also { if (it.isEmpty() && rows.isNotEmpty()) throw AutoFillFailure(AutoFillFailure.Reason.Store) }
    }

    /**
     * Adds the address, or puts it in the place of the one with its id. It is finished also when the screen goes.
     *
     * @throws AutoFillFailure
     */
    suspend fun save(address: AutoFillAddress) = changed { db ->
        val isNew = db.fetchOne("SELECT 1 FROM androidAddress WHERE id = ?", arguments(address.id)) { true } == null
        val count = db.fetchOne("SELECT count(*) FROM androidAddress") { it.decode(DatabaseType.int, 0) }!!
        if (isNew && count >= FixedChoices.autoFillAddressLimit) throw AutoFillFailure(AutoFillFailure.Reason.Full)
        // An update and no replacement: it keeps the row's place in the list.
        db.execute(
            "INSERT INTO androidAddress (id, fields, changedAt) VALUES (?, ?, ?) ON CONFLICT (id) DO UPDATE SET fields = excluded.fields, changedAt = excluded.changedAt",
            arguments(address.id, StoredJson.fields(fields(address)), Clock.System.now()),
        )
    }

    /** @throws AutoFillFailure */
    suspend fun delete(id: UUID) = changed { it.execute("DELETE FROM androidAddress WHERE id = ?", arguments(id)) }

    private suspend fun changed(work: (Database) -> Unit) = withContext(NonCancellable) { asked { database().writer.write(work) } }

    private suspend fun <T> asked(work: suspend () -> T): T = Signposter.interval(Signposts.autoFillStore) {
        try {
            work()
        } catch (failure: AutoFillFailure) {
            throw failure
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            throw AutoFillFailure(AutoFillFailure.Reason.Store)
        }
    }
}

/** With the names that the iPhone's have. */
private fun fields(address: AutoFillAddress) = with(address) {
    linkedMapOf(
        "givenName" to givenName, "familyName" to familyName, "organization" to organization, "line1" to line1, "line2" to line2, "city" to city,
        "state" to state, "postalCode" to postalCode, "country" to country, "phone" to phone, "email" to email,
    )
}

/** Null when it is damaged. */
private fun address(id: UUID, json: String): AutoFillAddress? {
    val fields = StoredJson.fields(json) ?: return null
    fun text(name: String) = fields[name] as? String
    return AutoFillAddress(
        text("givenName") ?: return null, text("familyName") ?: return null, text("organization") ?: return null, text("line1") ?: return null,
        text("line2") ?: return null, text("city") ?: return null, text("state") ?: return null, text("postalCode") ?: return null,
        text("country") ?: return null, text("phone") ?: return null, text("email") ?: return null, id,
    )
}
