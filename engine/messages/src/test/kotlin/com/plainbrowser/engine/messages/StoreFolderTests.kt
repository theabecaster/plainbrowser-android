package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.DiskStep
import com.plainbrowser.core.browsercore.diskWatch
import com.plainbrowser.core.messagescore.Bytes32
import com.plainbrowser.core.messagescore.DeviceKey
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.NewerDatabaseException
import com.plainbrowser.core.sqlite.arguments
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.assertThrows

private val ana = ID16(1u, 1u)
private val ben = ID16(2u, 2u)
private val key = ByteArray(32) { 7 }
private val other = ByteArray(32)

/** Whose store it is, for which sign-in, and how it goes. */
class StoreFolderTests {
    private inline fun <reified E : Throwable> refuses(noinline body: suspend () -> Unit): E = assertThrows<E> { runBlocking { body() } }
    private suspend fun AccountStore.accounts() = read { it.texts("SELECT account_id FROM account") }

    @Test fun anAccountsStoreOpensForItAlone() = withStoreFolder { folder ->
        leave(folder, ana)
        val messages = phone(folder)
        val session = messages.signedIn()!!
        assertEquals(ana, session.account)
        assertSame(session, messages.signedIn())
        val store = messages.open(session)
        assertEquals(listOf(ana.uuidString), store.accounts())
        store.write {}
        assertEquals(true, messages.stored(session).isEnrolled)
    }

    /** The iPhone's `openStoreAndEnrollmentRejectDatabaseBelongingToAnotherAccount`. */
    @Test fun aStoreOfAnotherAccountIsRefusedAndStaysAsItWas() = withStoreFolder { folder ->
        leave(folder, ana)
        val bens = sessionFile(folder).read()!!.copy(account = ben)
        sessionFile(folder).write(bens)
        val messages = phone(folder)
        val session = messages.signedIn()!!
        repeat(2) { val _ = refuses<StoreOfAnotherAccount> { val _ = messages.open(session) } }
        assertEquals(bens, messages.stored(session))
        messages.beginEnrollment(session, ID16(5u, 5u), "e")
        val _ = refuses<StoreOfAnotherAccount> { val _ = messages.openToEnroll(session, "e") }
        // Enrolling asks once more, should the file come after the opening.
        val raw = MessagesStore.open(folder)
        val _ = refuses<StoreOfAnotherAccount> { raw.write { enroll(it, newDevice(ben, key), 0) {} } }
        assertEquals(listOf(ana.uuidString), raw.read { it.texts("SELECT account_id FROM account") })
        assertEquals(listOf(ana.uuidString), raw.read { it.texts("SELECT account_id FROM contact") })
        raw.close()
    }

    /** The five reasons why a store does not open. Sign Out needs none that does, and the next account gets a folder without a trace of it. */
    @Test fun signOutWorksWithAStoreThatDoesNotOpen() {
        fun file(folder: File) = folder.resolve("messages.sqlite")
        val reasons = mapOf<String, Pair<suspend (File) -> Unit, (Throwable) -> Boolean>>(
            "damaged" to Pair({ file(it).writeText("no database, ".repeat(500)) }, { it is DatabaseException && StoreDamage.isDamage(it) }),
            "newer" to Pair({ folder ->
                val raw = MessagesStore.open(folder)
                raw.write { db -> db.execute("INSERT INTO grdb_migrations VALUES ('m99.later')") }
                raw.close()
            }, { it is NewerDatabaseException }),
            "another account's" to Pair({ sessionFile(it).run { write(read()!!.copy(account = ben)) } }, { it is StoreOfAnotherAccount }),
            "another key's" to Pair({ folder ->
                val raw = MessagesStore.open(folder)
                raw.write { it.execute("UPDATE account SET device_key_hash = ?", arguments(other)) }
                raw.close()
            }, { it is NotEnrolled }),
            "unreadable" to Pair({ assertTrue(file(it).setReadable(false)) }, { it is DatabaseException && !StoreDamage.isDamage(it) }),
        )
        for ((why, reason) in reasons) withStoreFolder { folder ->
            leave(folder, ana) { it.execute("INSERT INTO friend VALUES ('jasperomark', 'h')") }
            folder.resolve("Attachments/Outgoing").run { val _ = mkdirs(); resolve("photo").writeText("x") }
            reason.first(folder)
            val messages = phone(folder)
            val session = messages.signedIn()!!
            val error = refuses<Exception> { val _ = messages.open(session) }
            assertTrue(reason.second(error), "$why: $error")
            messages.signOut(session)
            assertEquals(emptyList<String>(), names(folder), why)
            assertNull(messages.signedIn(), why)
            val store = messages.enroll(messages.signIn(ben))
            assertEquals(listOf(ben.uuidString), store.accounts(), why)
            assertEquals(0L, store.read { it.long("SELECT count(*) FROM friend") }, why)
        }
    }

    /** A session file that does not say who is signed in. Nobody can name the session, and Sign Out works, but only as long as that is so. */
    @Test fun signOutWorksWhenItIsNotKnownWhoIsSignedIn() = withStoreFolder { folder ->
        leave(folder, ana)
        folder.resolve("session.json").writeText("{")
        val messages = phone(folder)
        val _ = refuses<SessionUnreadable> { val _ = messages.signedIn() }
        val _ = refuses<SessionUnreadable> { messages.settle(0) }
        assertTrue("messages.sqlite" in names(folder), "not known is not \"nobody\"")
        assertEquals(null, runCatching { messages.signOut(null) }.exceptionOrNull())
        assertEquals(emptyList<String>(), names(folder))
        messages.enroll(messages.signIn(ben))
        // Also where nobody has asked yet who is signed in: the file says it.
        for (known in listOf(messages, phone(folder))) { val _ = refuses<StoreRetired> { known.signOut(null) } }
        assertTrue("messages.sqlite" in names(folder))
    }

    /**
     * The key on the phone is not the one that the session names, is lost, or the store is another key's: each time the phone enrolls anew. No store is deleted for it, and the
     * enrollment takes over what was not sent.
     */
    @Test fun aKeyThatIsNotTheNamedOneBeginsAgainAndCostsNothing() {
        val reasons = mapOf<String, suspend (File) -> Unit>(
            "another key here" to { folder -> DeviceKey().use { KeyFile(folder).save(it) } },
            "no key here" to { assertTrue(KeyFile(it).file.delete()) },
            "a session without a name" to { sessionFile(it).run { write(read()!!.copy(deviceKeyHash = null)) } },
            "another key's store" to { folder -> MessagesStore.open(folder).run { write { it.execute("UPDATE account SET device_key_hash = ?", arguments(other)) }; close() } },
        )
        for ((why, reason) in reasons) withStoreFolder { folder ->
            leave(folder, ana) { it.execute("INSERT INTO friend VALUES ('a draft', 'h')") }
            reason(folder)
            val messages = phone(folder)
            val session = messages.signedIn()!!
            repeat(2) { val _ = refuses<NotEnrolled> { val _ = messages.open(session) } }
            assertEquals(StoredSession(ana, 1u, 0u, "email"), messages.stored(session), why)
            assertNull(messages.enrollment(session), why)
            assertEquals(listOf("a draft"), messages.enroll(session).read { it.texts("SELECT account_id FROM friend") }, why)
            val _ = messages.open(session)
        }
    }

    /** The key store that does not answer now says nothing of the key. */
    @Test fun aKeyThatCannotBeReadChangesNothing() = withStoreFolder { folder ->
        leave(folder, ana)
        val keys = KeyFile(folder)
        val messages = StoreFolder(folder, keys)
        val session = messages.signedIn()!!
        val store = messages.open(session)
        keys.isUnknown = true
        val before = messages.stored(session)
        val _ = refuses<KeyUnknown> { val _ = messages.open(session) }
        assertEquals(before, messages.stored(session))
        assertEquals(null, runCatching { store.write {} }.exceptionOrNull())
        messages.beginEnrollment(session, ID16(5u, 5u), "e")
        val _ = refuses<KeyUnknown> { val _ = messages.enrollment(session) }
        val _ = refuses<KeyUnknown> { val _ = messages.openToEnroll(session, "e") }
        keys.isUnknown = false
        assertEquals("e", messages.enrollment(session)?.enrollmentKey)
    }

    /** Whoever runs in the folder's turn would wait for itself, for good, and Sign Out behind it: it is told at once. */
    @Test @Timeout(20) fun theSecretsCannotAskTheFolder() = withStoreFolder { folder ->
        lateinit var messages: StoreFolder
        val answers = HashMap<String, Throwable?>()
        val keys = KeyFile(folder) { call ->
            // Also from work that it starts and waits for.
            answers[call] = coroutineScope { async(Dispatchers.Default) { runCatching { messages.settle(0) }.exceptionOrNull() }.await() }
        }
        messages = StoreFolder(folder, keys)
        val session = messages.signIn(ana)
        val _ = messages.enroll(session)
        messages.signOut(session)
        assertEquals(setOf("ask", "store", "traces", "go"), answers.keys)
        assertTrue(answers.values.all { it is IllegalStateException }, "$answers")
        // Another folder is another gate.
        withStoreFolder { second -> phone(second).settle(0) }
    }

    @Test fun filesThatNobodyOwnsGoBeforeASignIn() = withStoreFolder { folder ->
        for (isAtStart in listOf(true, false)) {
            leave(folder, ana)
            val messages = phone(folder)
            messages.settle(0)
            assertTrue("messages.sqlite" in names(folder))
            assertTrue(folder.resolve("session.json").delete())
            if (isAtStart) messages.settle(0) else { val _ = messages.signIn(ben) }
            assertEquals(if (isAtStart) emptyList() else listOf("session.json"), names(folder))
            messages.signIn(ben).let { messages.signOut(it) }
        }
    }

    /** Wherever an erase is cut short, nothing opens and nobody signs in before it has ended, and it ends at the next start. */
    @Test fun anEraseThatWasCutShortIsOwed() = withStoreFolder { folder ->
        for (left in listOf(listOf("messages.sqlite", "session.json"), listOf("messages.sqlite"), emptyList())) {
            val _ = folder.mkdirs()
            for (name in left + "erase-owed") folder.resolve(name).writeText("")
            val messages = phone(folder)
            val _ = refuses<EraseIsOwed> { val _ = messages.signedIn() }
            val _ = refuses<EraseIsOwed> { val _ = messages.signIn(ana) }
            assertEquals((left + "erase-owed").sorted(), names(folder))
            assertNull(runCatching { messages.settle(0) }.exceptionOrNull())
            assertEquals(emptyList<String>(), names(folder))
        }
    }

    /** A process that dies between the two leaves an enrollment without its key, never a key that nobody has named. */
    @Test fun theSessionNamesAKeyBeforeItIsStored() = withStoreFolder { folder ->
        leave(folder, ana)
        val calls = ArrayList<String>()
        val messages = StoreFolder(folder, KeyFile(folder) { call ->
            calls += call
            if (call == "store") assertEquals("new", sessionFile(folder).read()!!.enrollmentKey)
        })
        messages.beginEnrollment(messages.signedIn()!!, ID16(9u, 9u), "new")
        assertEquals(listOf("store"), calls)
        assertEquals(KeyFile(folder).hash, sessionFile(folder).read()!!.deviceKeyHash)
    }

    /** The store has the new device, and the session does not say so yet. */
    @Test fun anEnrollmentOpensNothingBeforeItsEnd() = withStoreFolder { folder ->
        val messages = phone(folder)
        val session = messages.signIn(ana)
        messages.beginEnrollment(session, ID16(9u, 9u), "a")
        messages.letIn(session, messages.openToEnroll(session, "a"))
        val _ = refuses<NotEnrolled> { val _ = messages.open(session) }
        assertEquals("a", messages.enrollment(session)!!.enrollmentKey)
        messages.endEnrollment(session, "a")
        val _ = messages.open(session)
    }

    /** What cannot be deleted is said, and still owed, and the session is over all the same. */
    @Test fun anEraseThatFailsIsOwed() = withStoreFolder { folder ->
        leave(folder, ana)
        val stuck = folder.resolve("Attachments").also { val _ = it.mkdirs() }
        stuck.resolve("photo").writeText("x")
        assertTrue(stuck.setWritable(false))
        val messages = phone(folder)
        val session = messages.signedIn()!!
        val store = messages.open(session)
        try {
            val _ = refuses<IOException> { messages.signOut(session) }
            val _ = refuses<EraseIsOwed> { val _ = messages.signIn(ben) }
            val _ = refuses<StoreRetired> { val _ = messages.open(session) }
            val _ = refuses<StoreRetired> { store.write {} }
            val _ = refuses<StoreRetired> { session.check() }
        } finally {
            val _ = stuck.setWritable(true)
        }
        messages.settle(0)
        assertEquals(emptyList<String>(), names(folder))
    }

    /** The secrets go in the same turn, after the files. Until they are gone nobody signs in, also when no file is left. */
    @Test fun theSecretsGoBeforeTheNextSignIn() = withStoreFolder { folder ->
        var isStuck = true
        var calls = 0
        val seen = ArrayList<List<String>>()
        val messages = StoreFolder(folder, KeyFile(folder) { if (it == "go") { calls++; seen += names(folder); if (isStuck) throw IOException("the keys are still there") } })
        val _ = refuses<IOException> { val _ = messages.signIn(ana) }
        isStuck = false
        val session = messages.signIn(ana)
        session.check()
        messages.enroll(session)
        assertEquals(2, calls)
        isStuck = true
        val _ = refuses<IOException> { messages.signOut(session) }
        assertEquals(listOf("erase-owed"), seen.last())
        val _ = refuses<StoreRetired> { session.check() }
        val _ = refuses<EraseIsOwed> { val _ = messages.signIn(ben) }
        val _ = refuses<IOException> { messages.settle(0) }
        isStuck = false
        messages.settle(0)
        val bens = messages.signIn(ben)
        messages.settle(0)
        val before = calls
        // Somebody is signed in: a start takes nothing of theirs.
        messages.enroll(bens)
        messages.settle(0)
        assertEquals(before, calls)
    }

    @Test fun anErasedStoreIsNotWrittenByWhoeverStillHoldsIt() = withStoreFolder { folder ->
        val messages = phone(folder)
        val session = messages.signIn(ana)
        val old = messages.enroll(session)
        messages.signOut(session)
        val late = suspend { old.write { it.execute("INSERT INTO contact (account_id, updated_at) VALUES ('x', 0)") } }
        val _ = refuses<StoreRetired> { late() }
        val new = messages.enroll(messages.signIn(ben))
        val _ = refuses<StoreRetired> { late() }
        assertEquals(1L, new.read { it.long("SELECT count(*) FROM contact") })
    }

    /** One at a time. A refusal ends nothing. */
    @Test fun aNewOpeningEndsTheOneBefore() = withStoreFolder { folder ->
        leave(folder, ana)
        val messages = phone(folder)
        val session = messages.signedIn()!!
        val first = messages.open(session)
        val _ = refuses<StoreOfAnotherAccount> { val _ = messages.signIn(ben) }
        assertEquals(null, runCatching { first.write {} }.exceptionOrNull(), "a refusal ends nothing")
        val second = messages.open(session)
        val _ = refuses<StoreRetired> { first.write {} }
        second.write {}
    }

    /** The end of a sign-in: whatever was begun under it comes too late, for the next account as for the same one. */
    @Test fun whatWasBegunUnderAnEarlierSignInDoesNothing() {
        for (next in listOf(ben, ana)) withStoreFolder { folder ->
            leave(folder, ana)
            val messages = phone(folder)
            val old = messages.signedIn()!!
            messages.signOut(old)
            val session = messages.signIn(next)
            val store = messages.enroll(session)
            val before = messages.stored(session)
            val late = mapOf<String, suspend () -> Unit>(
                "sign out" to { messages.signOut(old) }, "nobody's sign out" to { messages.signOut(null) },
                "open" to { val _ = messages.open(old) }, "begin" to { messages.beginEnrollment(old, ID16(5u, 5u), "late") }, "enrollment" to { val _ = messages.enrollment(old) },
                "open to enroll" to { val _ = messages.openToEnroll(old, "attempt") }, "end" to { messages.endEnrollment(old, "attempt") },
                "update" to { val _ = messages.update(old) { it.copy(profileName = "late") } }, "stored" to { val _ = messages.stored(old) }, "whole" to { messages.isWhole(old) },
            )
            for ((what, call) in late) {
                val error = runCatching { call() }.exceptionOrNull()
                assertTrue(error is StoreRetired, "$what: $error")
            }
            assertEquals(before, messages.stored(session))
            assertEquals(listOf(next.uuidString), store.accounts())
        }
    }

    /** Signing in again after the server ended the session: the store stays, what the earlier one holds is over, and the phone enrolls anew. */
    @Test fun signingInAgainKeepsTheStore() = withStoreFolder { folder ->
        leave(folder, ana)
        val messages = phone(folder)
        val old = messages.signedIn()!!
        val store = messages.open(old)
        val again = messages.signIn(ana) { it!!.copy(tokenID = "new") }
        val _ = refuses<StoreRetired> { store.write {} }
        val _ = refuses<StoreRetired> { old.check() }
        val _ = refuses<StoreRetired> { messages.signOut(old) }
        assertEquals("new", messages.stored(again).tokenID)
        val _ = refuses<NotEnrolled> { val _ = messages.open(again) }
        assertEquals(listOf(ana.uuidString), messages.enroll(again).accounts())
    }

    /** The old store's reader stands right before the commit that makes the store Ana's. She signs out then, and Ben signs in: he never reads of her. */
    @Test fun nobodyIsHandedAStoreThatBecomesSomebodyElses() = withStoreFolder { folder -> coroutineScope {
        val messages = phone(folder)
        val session = messages.signIn(ana)
        messages.beginEnrollment(session, ID16(9u, 9u), "a")
        val first = messages.openToEnroll(session, "a")
        val inside = CompletableDeferred<Unit>()
        val go = CountDownLatch(1)
        val enrolling = async(Dispatchers.IO) { runCatching {
            first.write { db ->
                enroll(db, newDevice(ana, key), 0) {}
                db.trace { if ("COMMIT" in it.sql) { val _ = inside.complete(Unit); go.await() } }
            }
        } }
        inside.await()
        // The same sign-in asks for the store with its key: the row is not there yet, and will be when the writer's turn comes.
        val second = async(Dispatchers.IO) { runCatching { messages.openToEnroll(session, "a") } }
        val bens = async(Dispatchers.IO) { messages.signOut(session); messages.enroll(messages.signIn(ben)).accounts() }
        // That nothing answers is told by nobody: too short a pause can only miss a fault, never make one.
        delay(300)
        assertFalse(second.isCompleted || bens.isCompleted, "it was answered before the commit")
        go.countDown()
        val _ = enrolling.await()
        assertEquals(listOf(ben.uuidString), bens.await())
        second.await().getOrNull()?.let { store -> assertTrue(runCatching { store.accounts() }.exceptionOrNull() is StoreRetired) }
        assertEquals(1L, messages.stored(messages.signedIn()!!).memberNumber.toLong())
    } }

    /** The question whose store it is waits for the writer, so the answer still holds when the store changes hands. */
    @Test fun theQuestionIsAskedInTheWritersTurn() = withStoreFolder { folder -> coroutineScope {
        val messages = phone(folder)
        val session = messages.signIn(ana)
        messages.beginEnrollment(session, ID16(9u, 9u), "a")
        val first = messages.openToEnroll(session, "a")
        val inside = CompletableDeferred<Unit>()
        val go = CountDownLatch(1)
        val enrolling = async(Dispatchers.IO) {
            first.write { db ->
                // The file is somebody else's by the time of the commit.
                enroll(db, newDevice(ana, key), 0) {}
                db.execute("UPDATE account SET account_id = ?", arguments(ben.uuidString))
                db.trace { if ("COMMIT" in it.sql) { val _ = inside.complete(Unit); go.await() } }
            }
        }
        inside.await()
        val second = async(Dispatchers.IO) { runCatching { messages.openToEnroll(session, "a") } }
        // That nothing answers is told by nobody: too short a pause can only miss a fault, never make one.
        delay(300)
        assertFalse(second.isCompleted, "it was answered before the commit")
        go.countDown()
        enrolling.await()
        assertTrue(second.await().exceptionOrNull() is StoreOfAnotherAccount)
        val end = runCatching { first.write { it.trace(null) } }.exceptionOrNull()
        assertTrue(end == null, "the refusal ended the store in use: $end")
    } }

    /** `File.length()` says 0 of a file that cannot be asked, here a link that leads to itself: that is no database without its commits, and no damage. */
    @Test fun aSizeThatCannotBeReadIsNoDamage() = withStoreFolder { folder ->
        leave(folder, ana)
        val file = folder.resolve("messages.sqlite")
        assertTrue(file.renameTo(folder.resolve("away")))
        val _ = Files.createSymbolicLink(file.toPath(), file.toPath())
        folder.resolve("messages.sqlite-wal").writeText("commits")
        val messages = phone(folder)
        val error = refuses<Exception> { val _ = messages.open(messages.signedIn()!!) }
        assertFalse(StoreDamage.isDamage(error), "$error")
        assertFalse(folder.resolve("damaged-starts").exists())
    }

    /** What the session may not say of itself. */
    @Test fun anUpdateNeitherEnrollsNorChangesTheAccount() = withStoreFolder { folder ->
        val messages = phone(folder)
        val session = messages.signIn(ana)
        val _ = refuses<IllegalArgumentException> { val _ = messages.update(session) { it.copy(account = ben) } }
        for (change in listOf<(StoredSession) -> StoredSession>(
            { it.copy(isEnrolled = true) }, { it.copy(device = ID16(5u, 5u)) }, { it.copy(enrollmentKey = "e") }, { it.copy(deviceKeyHash = Bytes32.of(key)) },
        )) {
            val _ = refuses<IllegalArgumentException> { val _ = messages.update(session, change) }
            val _ = refuses<IllegalArgumentException> { val _ = messages.signIn(ana) { change(it!!) } }
        }
        session.check()
        assertEquals("Ana", messages.update(session) { it.copy(profileName = "Ana") }.profileName)
        assertEquals("Ana", sessionFile(folder).read()!!.profileName)
        val _ = refuses<IllegalArgumentException> { val _ = phone(folder).signIn(ana) { it!!.copy(account = ben) } }
        assertArrayEquals(arrayOf("session.json"), folder.list())
    }

    /** There is no room for the mark of the erase. The session goes first then, and what a process that dies leaves behind is nobody's. */
    @Test fun aFullDiskKeepsNobodyFromSigningOut() = withStoreFolder { folder ->
        leave(folder, ana)
        val messages = phone(folder)
        val session = messages.signedIn()!!
        val left = ArrayList<File>()
        diskWatch = { step, file ->
            if (file.startsWith(folder)) {
                if (step == DiskStep.Write) throw IOException("no room")
                left += copyPhone(folder, folder.resolveSibling("left-${left.size}"))
            }
        }
        val end = try { runCatching { messages.signOut(session) } } finally { diskWatch = null }
        assertEquals(null, end.exceptionOrNull())
        assertEquals(emptyList<String>(), names(folder))
        assertTrue(left.size > 1)
        // First nothing has happened, and once the session is gone it stays so.
        val isIn = left.map { phone(it).signedIn() != null }
        assertEquals(isIn.sortedDescending(), isIn)
        assertFalse(isIn.last())
    }

    /** Nothing can be written or deleted at all. Then nothing has happened: the person is signed in, here and after a start, and can sign out again and again until it works. */
    @Test fun aSignOutThatCannotBeginEndsNothing() = withStoreFolder { folder ->
        leave(folder, ana)
        val messages = phone(folder)
        val session = messages.signedIn()!!
        val store = messages.open(session)
        assertTrue(folder.setWritable(false))
        try { repeat(2) { val _ = refuses<IOException> { messages.signOut(session) } } } finally { val _ = folder.setWritable(true) }
        assertEquals(null, runCatching { store.write {} }.exceptionOrNull())
        assertSame(session, messages.signedIn())
        assertEquals(ana, phone(folder).signedIn()?.account)
        messages.signOut(session)
        assertEquals(emptyList<String>(), names(folder))
    }

    /** The disk is full when the same person signs in again: the sign-in that is there goes on, with its store. */
    @Test fun aSignInThatIsNotStoredEndsNothing() = withStoreFolder { folder ->
        leave(folder, ana)
        val messages = phone(folder)
        val session = messages.signedIn()!!
        val store = messages.open(session)
        diskWatch = { step, file -> if (step == DiskStep.Write && file.startsWith(folder)) throw IOException("no room") }
        try { val _ = refuses<IOException> { val _ = messages.signIn(ana) } } finally { diskWatch = null }
        assertSame(session, messages.signedIn())
        assertEquals(null, runCatching { store.write {} }.exceptionOrNull())
    }

    /** Whoever is cancelled while another one has the folder does nothing any more. What has begun goes to its end, and says what it did. */
    @Test @Timeout(20) fun aCancelComesBeforeTheTurnOrNotAtAll() = withStoreFolder { folder -> coroutineScope {
        leave(folder, ana)
        val inside = CompletableDeferred<Unit>()
        val go = CompletableDeferred<Unit>()
        val messages = StoreFolder(folder, KeyFile(folder) { if (it == "ask") { val _ = inside.complete(Unit); go.await() } })
        val session = messages.signedIn()!!
        var opened: AccountStore? = null
        val first = launch(Dispatchers.Default) { opened = messages.open(session) }
        inside.await()
        val second = launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { messages.signOut(session) }
        second.cancel()
        assertTrue(withTimeoutOrNull(10_000) { second.join() } != null, "it waits for a turn that it no longer wants")
        first.cancel()
        val _ = go.complete(Unit)
        first.join()
        session.check()
        assertEquals(null, runCatching { opened!!.write {} }.exceptionOrNull(), "a store that was opened and never handed out")
    } }

    /** The file turns unreadable in the middle of a sign-in. Nobody can be asked who it was, and Sign Out without a name works. */
    @Test fun signOutWorksWhenTheSessionTurnsUnreadable() = withStoreFolder { folder ->
        leave(folder, ana)
        val messages = phone(folder)
        val session = messages.signedIn()!!
        val _ = refuses<StoreRetired> { messages.signOut(null) }
        folder.resolve("session.json").writeText("{")
        val _ = refuses<SessionUnreadable> { val _ = messages.signedIn() }
        assertEquals(null, runCatching { messages.signOut(null) }.exceptionOrNull())
        val _ = refuses<StoreRetired> { session.check() }
        assertEquals(emptyList<String>(), names(folder))
    }

    /** What is outside the folder goes when nobody can write to the store any more, and before any file: also when a file then stays, and also a second time. */
    @Test fun theTracesGoFirstAndWhateverStays() = withStoreFolder { folder ->
        leave(folder, ana)
        val calls = ArrayList<String>()
        var store: AccountStore? = null
        val keys = KeyFile(folder) { call ->
            calls += call
            if (calls == listOf("traces")) {
                assertTrue(folder.resolve("erase-owed").exists() && folder.resolve("messages.sqlite").exists(), "too early or too late")
                val _ = refuses<StoreRetired> { store!!.write {} }
            }
        }
        val messages = StoreFolder(folder, keys)
        val session = messages.signedIn()!!
        store = messages.open(session)
        val stuck = folder.resolve("Attachments").also { val _ = it.mkdirs() }
        stuck.resolve("photo").writeText("x")
        assertTrue(stuck.setWritable(false))
        calls.clear()
        try { val _ = refuses<IOException> { messages.signOut(session) } } finally { val _ = stuck.setWritable(true) }
        assertEquals(listOf("traces", "go"), calls, "a file that stays keeps a name on the lock screen or a key")
        assertEquals(SeenFolder(SeenSession.Nobody, true, true), messages.facts())
        repeat(2) { messages.settle(0) }
        assertEquals(listOf("traces", "go", "traces", "go", "traces", "go"), calls)
        assertEquals(SeenFolder(SeenSession.Nobody, false, false), messages.facts())
    }

    /** The error is that of the first thing that failed, and the others are with it. */
    @Test fun aTraceThatStaysKeepsTheEraseOwed() = withStoreFolder { folder ->
        leave(folder, ana)
        var stays = true
        val messages = StoreFolder(folder, KeyFile(folder) { if (stays && it != "ask") throw IOException(it) })
        // In a test the coroutines throw a copy, whose cause is the error itself.
        val first = generateSequence<Throwable>(refuses<IOException> { messages.signOut(messages.signedIn()) }) { it.cause }.last()
        assertEquals(listOf("traces", "go"), listOf(first.message) + first.suppressed.map { it.message })
        assertEquals(listOf("erase-owed"), names(folder))
        assertEquals(SeenFolder(SeenSession.Nobody, true, false), messages.facts())
        val _ = refuses<EraseIsOwed> { val _ = messages.signIn(ana) }
        stays = false
        messages.settle(0)
        assertEquals(ana, messages.signIn(ana).account)
    }

    /** The token is there before the session names it. If either is refused, the sign-in before goes on, and the new one is over. */
    @Test fun theTokenComesBeforeTheSession() = withStoreFolder { folder ->
        val messages = phone(folder)
        var kept: SignIn? = null
        val first = messages.signIn(ana, keep = { kept = it; it.check(); assertFalse(folder.resolve("session.json").exists()) }) { StoredSession(ana, 1u, 0u, "email", tokenID = "1") }
        assertSame(first, kept)
        val again: (StoredSession?) -> StoredSession = { it!!.copy(tokenID = "2") }
        val _ = refuses<IOException> { val _ = messages.signIn(ana, keep = { kept = it; throw IOException("full") }, make = again) }
        val _ = refuses<StoreRetired> { kept!!.check() }
        diskWatch = { step, file -> if (step == DiskStep.Write && file.startsWith(folder)) throw IOException("no room") }
        try { val _ = refuses<IOException> { val _ = messages.signIn(ana, keep = { kept = it }, make = again) } } finally { diskWatch = null }
        val _ = refuses<StoreRetired> { kept!!.check() }
        assertSame(first, messages.signedIn())
        assertEquals("1", messages.stored(first).tokenID)
        val _ = refuses<IllegalStateException> { val _ = messages.signIn(ana, keep = { val _ = messages.signedIn() }, make = again) }
        val second = messages.signIn(ana, keep = { first.check() }, make = again)
        val _ = refuses<StoreRetired> { first.check() }
        second.check()
    }

    /** A start is told what cannot be read, and nothing has changed. */
    @Test fun factsAreNoError() = withStoreFolder { folder ->
        val messages = phone(folder)
        assertEquals(SeenFolder(SeenSession.Nobody, false, false), messages.facts())
        assertFalse(folder.exists())
        sessionFile(folder).write(StoredSession(ana, 1u, 0u, "email", isInvalid = true, isBanned = true, tokenID = "t"))
        assertEquals(SeenFolder(SeenSession.Stored(ana, "t", true, true, null), false, false), messages.facts())
        folder.resolve("session.json").writeText("{")
        folder.resolve("messages.sqlite").writeText("")
        assertEquals(SeenFolder(SeenSession.Damaged, false, true), messages.facts())
        // Nobody may look into it.
        assertTrue(folder.setExecutable(false) && folder.setReadable(false))
        try { assertEquals(SeenFolder(SeenSession.NotNow, null, null), messages.facts()) } finally { val _ = folder.setExecutable(true) && folder.setReadable(true) }
        assertEquals(listOf("messages.sqlite", "session.json"), names(folder))
    }

    /** Sign Out of a session file that is wrong was cut short right after its mark: the mark wins, and what the file cannot say stops nothing. */
    @Test fun theMarkWinsOverADamagedSession() = withStoreFolder { folder ->
        leave(folder, ana)
        folder.resolve("session.json").writeText("{")
        folder.resolve("erase-owed").writeText("")
        val messages = phone(folder)
        assertEquals(SeenFolder(SeenSession.Damaged, true, true), messages.facts())
        val _ = refuses<EraseIsOwed> { val _ = messages.signIn(ana) }
        messages.settle(0)
        assertEquals(SeenFolder(SeenSession.Nobody, false, false), messages.facts())
        assertEquals(ana, messages.signIn(ana).account)
    }

    @Test fun nothingToEraseMakesNoFolder() = withStoreFolder { folder ->
        phone(folder).settle(0)
        assertFalse(folder.exists())
    }
}
