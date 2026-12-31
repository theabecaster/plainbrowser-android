package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.AutoFillAddress
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.autoFillAddressLimit
import com.plainbrowser.core.sqlite.arguments
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** What iOS's `AutoFillStoreTests` ask of addresses, and what a table adds (docs/plan/04, D13). */
class AutoFillAddressesTests {
    private val ada = AutoFillAddress(
        "Ada", "Lovelace", "Engines \"Ltd\" \\ Sons", "1 Example Street", "Suite 4\n東 😀", "Testville", "CA", "00000", "US", "555-0100", "ada@example.com",
    )

    private fun numbered(number: Int) = AutoFillAddress(givenName = "Person $number")
    private suspend fun refusal(work: suspend () -> Unit) = assertThrowsSuspending<AutoFillFailure> { work() }

    /** A refusal where there should be none is a wrong answer, and no crash of the test. */
    private suspend fun <T> works(work: suspend () -> T): T = try { work() } catch (failure: AutoFillFailure) { throw AssertionError("refused: ${failure.reason}") }
    private suspend fun AppDatabase.damage(id: UUID, fields: String = "{") = writer.write { it.execute("UPDATE androidAddress SET fields = ? WHERE id = ?", arguments(fields, id)) }
    private suspend fun AppDatabase.rows() = writer.read { it.long("SELECT count(*) FROM androidAddress") }

    @Test fun anAddressComesBackWithEveryField() = inMemory { database ->
        val store = AutoFillAddresses { database }
        assertEquals(emptyList<AutoFillAddress>(), store.all())
        store.save(ada)
        assertEquals(listOf(true), store.all().map { it == ada })
        val names = database.writer.read { it.texts("SELECT key FROM androidAddress, json_each(fields)") }
        assertEquals(listOf("givenName", "familyName", "organization", "line1", "line2", "city", "state", "postalCode", "country", "phone", "email"), names)
    }

    @Test fun savingAgainReplacesInItsPlaceAndTheListHasALimit() = inMemory { database ->
        val store = AutoFillAddresses { database }
        val all = List(FixedChoices.autoFillAddressLimit) { numbered(it) }
        for (one in all) store.save(one)
        val changed = all.first().copy(city = "Testville")
        works { store.save(changed) }
        assertEquals(true, listOf(changed) + all.drop(1) == store.all(), "the first is still the first, also when the list is full")
        assertEquals(AutoFillFailure.Reason.Full, refusal { store.save(ada) }.reason)
        assertEquals(true, listOf(changed) + all.drop(1) == store.all())
        store.delete(all[4].id)
        works { store.save(ada) }
        assertEquals(true, listOf(changed) + all.drop(1) - all[4] + ada == store.all())
    }

    /** One that is damaged is no reason to hide the others, and nothing is written over it. */
    @Test fun aDamagedAddressIsLeftOutAndKept() = inMemory { database ->
        val store = AutoFillAddresses { database }
        val all = List(FixedChoices.autoFillAddressLimit) { numbered(it) }
        for (one in all) store.save(one)
        for ((place, fields) in listOf("{", "[]", """{"givenName":"A"}""", """{"givenName":3}""").withIndex()) database.damage(all[place].id, fields)
        assertEquals(true, all.drop(4) == works { store.all() })
        assertEquals(AutoFillFailure.Reason.Full, refusal { store.save(ada) }.reason, "it counts")
        assertEquals(10, database.rows())
        store.delete(all[0].id)
        works { store.save(ada) }
        assertEquals(true, all.drop(4) + ada == store.all())
        assertEquals("[]", database.writer.read { db -> db.fetchOne("SELECT fields FROM androidAddress WHERE id = ?", arguments(all[1].id)) { it.text(0) } })
    }

    @Test fun anAddressWithoutOneOfItsFieldsIsDamaged() = inMemory { database ->
        val store = AutoFillAddresses { database }
        store.save(ada)
        val whole = database.writer.read { it.texts("SELECT fields FROM androidAddress") }.single()
        for (name in database.writer.read { it.texts("SELECT key FROM androidAddress, json_each(fields)") }) {
            database.writer.write { it.execute("UPDATE androidAddress SET fields = json_remove(?, ?)", arguments(whole, "$.$name")) }
            assertEquals(AutoFillFailure.Reason.Store, runCatching { store.all() }.exceptionOrNull().let { (it as? AutoFillFailure)?.reason }, name)
        }
    }

    @Test fun anUnreadableStoreIsNoEmptyOne() = inMemory { database ->
        val store = AutoFillAddresses { database }
        store.save(ada)
        database.damage(ada.id)
        assertEquals(AutoFillFailure.Reason.Store, refusal { val _ = store.all() }.reason)
        assertEquals(1, database.rows())

        val closed = AutoFillAddresses { throw IOException(ada.line1) }
        for (work in listOf<suspend () -> Unit>({ val _ = closed.all() }, { closed.save(ada) }, { closed.delete(ada.id) })) {
            val failure = refusal(work)
            assertEquals(AutoFillFailure.Reason.Store, failure.reason)
            assertNull(failure.message, "its text could go to a log")
            assertNull(failure.cause)
        }
    }

    @Test fun aSaveIsFinishedWhenItsScreenGoes() = inMemory { database ->
        val began = Signal()
        val goOn = Signal()
        val store = AutoFillAddresses {
            began.fire()
            goOn.await()
            database
        }
        val screen = launch { store.save(ada) }
        began.await()
        screen.cancel()
        goOn.fire()
        screen.cancelAndJoin()
        assertEquals(1, database.rows())
    }

    @Test fun aReadThatWasGivenUpIsNoFailure() = inMemory {
        val _ = assertThrowsSuspending<CancellationException> { val _ = AutoFillAddresses { throw CancellationException() }.all() }
    }

    @Test fun aClearAndTheDailyPassLeaveAddresses() = inMemory { database ->
        val store = AutoFillAddresses { database }
        store.save(ada)
        val _ = database.runDailyMaintenanceIfDue { t0 }
        database.clearBrowsingData(null)
        assertEquals(listOf(true), store.all().map { it == ada })
    }
}
