package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.arguments
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The process ends before any statement of any write. What the next start finds is what a write left whole, never a part of one. */
class StoreKillTests {
    private val ana = ID16(1u, 1u)
    private val key = ByteArray(32) { 7 }
    private val end = 1_000_000L
    private val words = "jasperomark"

    private class Step(val name: String, val kind: Write, val body: (Database) -> Unit)

    private val steps = listOf(
        Step("enrolled", Write.LASTING) { db ->
            enroll(db, newDevice(ana, key), 0) {}
        },
        Step("named", Write.LASTING) { db ->
            db.execute("INSERT INTO friend VALUES (?, 'h')", arguments(words))
            db.execute("INSERT INTO friend VALUES ('other', 'h')")
        },
        Step("a row is wanted", Write.LASTING) { db -> val _ = RowLedger(db, 1).intend("a", RowPlace(3, RowStage.WORDS), byteArrayOf(1), true, 0) },
        Step("a row is shown", Write.LIGHT) { db -> RowLedger(db, 1).confirm("a", RowPlace(3, RowStage.WORDS)) },
        Step("a countdown runs", Write.LASTING) { db ->
            val _ = CountdownLines(db, 1).want(CountdownChange("k", 0, CountdownPhase.RUNNING, end, CountdownCard.RUNNING), end, 0)
        },
        Step("it rings", Write.LASTING) { db -> val _ = CountdownLines(db, 1).ring("k", CountdownTimes(end, end), false, 0) },
        Step("it is extended", Write.LASTING) { db ->
            val _ = CountdownLines(db, 1).want(CountdownChange("k", 1, CountdownPhase.RUNNING, end + 5, CountdownCard.RUNNING), end + 5, 0)
        },
        Step("it is cancelled", Write.LASTING) { db ->
            val _ = CountdownLines(db, 1).want(CountdownChange("k", 10, CountdownPhase.CANCELLED, end, CountdownCard.NONE), null, 0)
        },
        Step("a message is unsent", Write.WIPING) { db ->
            val _ = RowLedger(db, 1).removeMessage("a", 3, 0)
            db.execute("DELETE FROM friend")
        },
        Step("swept", Write.LIGHT) { db -> RowLedger(db, 1).confirm("a", null); RowLedger(db, 1).sweep(emptySet(), Long.MAX_VALUE / 2) },
    )

    /** Everything that the steps write, as text. */
    private fun state(db: Database) = listOf("account", "contact", "friend", "android_row", "android_row_gone", "android_countdown", "android_deadline").associateWith { table ->
        db.fetchAll("SELECT * FROM $table") { row -> (0 until row.columnCount).joinToString { if (row.isNull(it)) "-" else row.blob(it)!!.decodeToString() } }
    }

    private fun found(folder: File) = folder.walk().filter { it.isFile }.any { words in it.readText(Charsets.ISO_8859_1) }

    @Test fun aKillBeforeAnyStatementLeavesTheStateBeforeOrAfter() = withStoreFolder { folder ->
        val copies = ArrayList<Triple<Int, String, File>>()
        fun copy(step: Int, why: String) {
            copies += Triple(step, why, copyPhone(folder, folder.resolveSibling("kill-${copies.size}")))
        }
        val messages = phone(folder)
        val session = messages.signIn(ana)
        messages.beginEnrollment(session, ID16(9u, 9u), "attempt")
        val store = messages.openToEnroll(session, "attempt")
        val states = arrayListOf(store.read(::state))
        for ((index, step) in steps.withIndex()) {
            store.write(step.kind) { db ->
                copy(index, "${step.name}: begun")
                // Also before the COMMIT, which comes after the body.
                db.trace { copy(index, "${step.name}: ${it.sql}") }
                step.body(db)
            }
            store.write { it.trace(null) }
            states += store.read(::state)
            copy(index + 1, "${step.name}: done")
        }
        assertTrue(copies.size > 60, "${copies.size}")
        assertEquals(states.size, states.distinct().size, "every step changes something")
        for ((step, why, place) in copies) {
            val again = phone(place)
            val sameSession = again.signedIn()!!
            val after = again.openToEnroll(sameSession, "attempt").read(::state)
            assertTrue(after == states[step] || step < steps.size && after == states[step + 1], "$why: $after")
            // What had returned is there.
            if (why.endsWith(": done")) assertEquals(states[step], after, why)
            // An unsent text is gone from every file, wherever the end came, once a store that no longer has it is open.
            assertEquals(after.getValue("friend").isNotEmpty(), found(place), why)
            again.signOut(sameSession)
            assertEquals(emptyList<String>(), place.list().orEmpty().toList(), why)
        }
    }
}
