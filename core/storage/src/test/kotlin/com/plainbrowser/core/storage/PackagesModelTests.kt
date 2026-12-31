package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.packageReceivedKeep
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** iOS's `PackagesModelTests`, and the order of what runs at the same time. */
class PackagesModelTests {
    /** A model over a database that refuses what the test says. All on one thread, as in the app. */
    private class Phone(val stored: AppDatabase) {
        /** Taken by the next one who asks for the database. */
        var answer: (suspend () -> AppDatabase)? = null
        var isGone = false
        var now = t0
        val model = PackagesModel({ if (isGone) throw java.io.IOException("no") else answer?.also { answer = null }?.invoke() ?: stored }, { now })

        val names get() = model.packages.value.map { it.name }

        suspend fun refuse(vararg what: String) = stored.writer.write { db ->
            for (one in what) db.execute("CREATE TRIGGER \"refuses $one\" BEFORE $one ON package BEGIN SELECT RAISE(ABORT, 'no'); END")
        }
        suspend fun allow() = stored.writer.write { db ->
            for (name in db.texts("SELECT name FROM sqlite_master WHERE name LIKE 'refuses %'")) db.execute("DROP TRIGGER \"$name\"")
        }

        suspend fun save(name: String, key: String = PACKAGE_KEY) = model.save(packageCode(key), name, "UPS")
        suspend fun saved(name: String) = save(name)!!
    }

    private fun phone(body: suspend CoroutineScope.(Phone) -> Unit) = inMemory { database ->
        withContext(Dispatchers.Default.limitedParallelism(1)) { body(Phone(database)) }
    }

    private val noDatabase: suspend () -> AppDatabase = { throw java.io.IOException("no") }

    @Test fun savingFillsAtOnceAndKeepsTheName() = phone { phone ->
        val model = phone.model
        model.reload()
        assertTrue(model.isLoaded.value && model.packages.value.isEmpty())
        val gate = CompletableDeferred<Unit>()
        phone.answer = { gate.await(); phone.stored }
        val saving = launch(start = CoroutineStart.UNDISPATCHED) { phone.save("Speakers") }
        val atOnce = model.savedKeys.value
        gate.complete(Unit)
        saving.join()
        assertEquals(setOf(PACKAGE_KEY), atOnce, "before it is written")
        assertEquals(listOf(Triple(PACKAGE_KEY, "Speakers", t0)), model.packages.value.map { Triple(it.key, it.name, it.savedAt) })
        phone.save("Shoes")
        assertEquals(listOf("Shoes"), phone.names)
    }

    @Test fun aSaveThatFailsSaysSo() = phone { phone ->
        // The read after it fails too: nothing else puts the glyph right.
        phone.isGone = true
        assertNull(phone.save("Speakers"))
        assertEquals(emptySet<String>(), phone.model.savedKeys.value)
        phone.isGone = false
        // The glyph of a saved package stays filled.
        phone.save("Speakers")
        phone.isGone = true
        assertNull(phone.save("Shoes"))
        assertEquals(setOf(PACKAGE_KEY), phone.model.savedKeys.value)
        assertEquals(listOf("Speakers"), phone.names)
    }

    @Test fun receivedAndRemovedPackages() = phone { phone ->
        val saved = phone.saved("Speakers")
        phone.now += 5.seconds
        phone.model.setReceived(saved.id, true)
        assertEquals(t0 + 5.seconds, phone.model.packages.value.single().receivedAt)
        phone.model.setReceived(saved.id, false)
        assertFalse(phone.model.packages.value.single().isReceived)

        val gate = CompletableDeferred<Unit>()
        phone.answer = { gate.await(); phone.stored }
        val removing = launch(start = CoroutineStart.UNDISPATCHED) { phone.model.remove(saved) }
        val atOnce = phone.names to phone.model.savedKeys.value
        gate.complete(Unit)
        removing.join()
        assertEquals(emptyList<String>() to emptySet<String>(), atOnce, "gone at once")
        assertEquals(0, phone.stored.count("package"))
    }

    /** `packageReceivedKeep` is 30 days. */
    @Test fun aReadDropsWhatWasReceivedLongAgo() = phone { phone ->
        phone.model.setReceived(phone.saved("Speakers").id, true)
        phone.now += 30.days
        phone.model.reload()
        assertEquals(listOf("Speakers"), phone.names)
        phone.now += 1.milliseconds
        phone.refuse("DELETE")
        phone.stored.savePackage(packageCode("NEW"), "Lamp", "UPS")
        phone.model.reload()
        assertEquals(listOf("Lamp", "Speakers"), phone.names, "the list is read also when the clean-up fails")
        assertFalse(phone.model.loadFailed.value)
        phone.allow()
        phone.model.reload()
        assertEquals(listOf("Lamp"), phone.names)
        assertEquals(1, phone.stored.count("package"))
    }

    @Test fun aFailedFirstReadSaysSoAndALaterOneKeepsTheList() = phone { phone ->
        val model = phone.model
        phone.answer = noDatabase
        model.reload()
        assertEquals(listOf(true, false), listOf(model.loadFailed.value, model.isLoaded.value))
        phone.save("Speakers")
        assertEquals(listOf(false, true), listOf(model.loadFailed.value, model.isLoaded.value))
        phone.answer = noDatabase
        model.reload()
        assertFalse(model.loadFailed.value)
        assertEquals(listOf("Speakers"), phone.names)
    }

    @Test fun aNameThatIsRefusedStaysUntilItIsWrittenOrGivenUp() = phone { phone ->
        val saved = phone.saved("Speakers")
        phone.refuse("UPDATE OF name")
        phone.model.rename(saved.id, "Shoes")
        assertEquals(listOf("Shoes"), phone.names)
        assertEquals(setOf(saved.id), phone.model.unsavedNames.value)
        assertEquals(listOf("Speakers"), phone.stored.packageNames())
        phone.allow()
        phone.model.reload()
        assertEquals(emptySet<Long>(), phone.model.unsavedNames.value)
        assertEquals(listOf("Shoes"), phone.stored.packageNames())

        phone.refuse("UPDATE OF name")
        phone.model.rename(saved.id, "Boots")
        phone.model.dropUnsavedNames()
        assertEquals(emptySet<Long>(), phone.model.unsavedNames.value)
        assertEquals(listOf("Shoes"), phone.names)
        phone.allow()
        phone.model.reload()
        assertEquals(listOf("Shoes"), phone.stored.packageNames(), "a name that was given up is not written later")
    }

    @Test fun aNameThatWaitsIsNotPutOverANewerSave() = phone { phone ->
        val saved = phone.saved("Speakers")
        phone.refuse("UPDATE OF name")
        phone.model.rename(saved.id, "Shoes")
        phone.allow()
        phone.save("Boots")
        assertEquals(listOf("Boots"), phone.names)
        assertEquals(emptySet<Long>(), phone.model.unsavedNames.value)
        // Who removes a package gives up its name, also when it cannot be deleted and comes back.
        phone.refuse("UPDATE OF name", "DELETE")
        phone.model.rename(saved.id, "Hat")
        phone.model.remove(saved)
        assertEquals(listOf("Boots"), phone.names)
        assertEquals(emptySet<Long>(), phone.model.unsavedNames.value)
    }

    @Test fun anOlderNameNeverLandsAfterANewerOne() = phone { phone ->
        val saved = phone.saved("Speakers")
        val gate = CompletableDeferred<Unit>()
        phone.answer = { gate.await(); phone.stored }
        val older = launch(start = CoroutineStart.UNDISPATCHED) { phone.model.rename(saved.id, "Shoes") }
        val newer = launch(start = CoroutineStart.UNDISPATCHED) { phone.model.rename(saved.id, "Boots") }
        val atOnce = phone.names
        gate.complete(Unit)
        older.join()
        newer.join()
        assertEquals(listOf("Boots"), atOnce)
        assertEquals(listOf("Boots"), phone.names)
        assertEquals(listOf("Boots"), phone.stored.packageNames())
        assertEquals(emptySet<Long>(), phone.model.unsavedNames.value)
    }

    @Test fun anOlderReadNeverUndoesANewerOne() = phone { phone ->
        val before = AppDatabase.inMemory()
        val gate = CompletableDeferred<Unit>()
        phone.answer = { gate.await(); before }
        val older = launch(start = CoroutineStart.UNDISPATCHED) { phone.model.reload() }
        phone.save("Speakers")
        gate.complete(Unit)
        older.join()
        assertEquals(listOf("Speakers"), phone.names)
        before.close()
    }

    /** The sheet closes while the name is on its way. */
    @Test fun aNameIsWrittenAlsoWhenItsScreenIsGone() = phone { phone ->
        val saved = phone.saved("Speakers")
        val gate = CompletableDeferred<Unit>()
        phone.answer = { gate.await(); phone.stored }
        val renaming = launch(start = CoroutineStart.UNDISPATCHED) { phone.model.rename(saved.id, "Shoes") }
        renaming.cancel()
        gate.complete(Unit)
        renaming.cancelAndJoin()
        assertEquals(listOf("Shoes"), phone.stored.packageNames())
    }
}
