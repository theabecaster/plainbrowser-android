package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.damagedStoreLife
import com.plainbrowser.core.messagescore.AccountData
import com.plainbrowser.core.messagescore.AccountKey
import com.plainbrowser.core.messagescore.AccountOpened
import com.plainbrowser.core.messagescore.DeviceKey
import com.plainbrowser.core.messagescore.EndReason
import com.plainbrowser.core.messagescore.HistoryRecord
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.OwedNote
import com.plainbrowser.core.messagescore.ProofWord
import com.plainbrowser.core.messagescore.Secret
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.storage.KeyRefusal
import com.plainbrowser.core.storage.NoteFiles
import com.plainbrowser.engine.messages.AccountLife.Who
import com.plainbrowser.engine.messages.SecretItem.Origin
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** What signing out needs of the store of Messages and of nothing else ([StoreAccountFolder], [StoreFolder.unsent]; docs/plan/05, 2.24). */
class StoreAccountFolderTests {
    @TempDir lateinit var temporary: File
    private var count = 0
    private val a = Person("Ann", 1)
    private val b = Person("Ben", 2)
    private val server = LifeServer()

    @AfterEach fun nobodyWatches() = watchDisk(null)
    private fun test(work: suspend CoroutineScope.() -> Unit) = runBlocking(block = work)
    private fun phone() = LifePhone(temporary.resolve("phone-${count++}").also { it.mkdirs() }, isReal = true)
    private fun LifePhone.start() = LifeProcess(this, server)
    private fun LifePhone.keyFiles() = root.resolve("Keys").list().orEmpty().toSet()

    private val gone = ID16.random()
    private val kept = a.record()

    private suspend fun LifeProcess.lives() {
        val lease = signIn(a)!!
        scan(a, lease)
        folder.store("chat", null, a.text("message"))
        folder.store("record", kept, a.text("record"))
        folder.store("forget", gone, a.text("deleted message"))
    }

    /** The words of each record of the note, as the account's other devices read them. */
    private fun words(note: OwedNote?): Map<ID16, String> = AccountData(a.key, a.id).use { data ->
        note?.records.orEmpty().associate { record ->
            record.id to (((data.openRecord(record.id, record.blob) as AccountOpened.Read).value as HistoryRecord.Snapshot).json.bytes.decodeToString())
        }
    }

    // Reading what was not sent

    @Test fun aNoteHasTheRecordsSealedForTheAccountsOtherDevices() = test {
        for (isInUse in listOf(true, false)) {
            val phone = phone()
            val process = phone.start().also { it.lives() }
            val note = (if (isInUse) process else phone.start()).folder.take()!!
            assertEquals(a.id to listOf(gone), note.account to note.forgets)
            assertEquals(mapOf(kept to a.texts.last { "record" in it }), words(note), "$isInUse")
            assertNull(note.rest)
        }
    }

    /** Neither a store nor a key comes to be, no lease ends, no damage counts, and the store is as it was. */
    @Test fun lookingAtWhatWasNotSentChangesNothing() = test {
        val phone = phone()
        val process = phone.start()
        assertEquals(Result.success(null), runCatching { process.folder.take() })
        assertFalse(phone.messages.exists())
        val _ = process.signIn(a)
        val before = phone.files().keys
        assertNull(process.folder.take())
        assertEquals(before, phone.files().keys, "somebody is signed in, and there is no store")
        val _ = phone.store.createNewFile()
        assertNull(process.folder.take())
        assertEquals(0L, phone.store.length(), "an empty file is no store")
        assertEquals(before + "Messages/messages.sqlite", phone.files().keys)
        assertTrue(phone.store.delete())

        process.lives()
        val keys = phone.keyFiles()
        val store = process.real.open()
        assertNotNull(process.folder.take())
        // The one in use goes on.
        val count = store.write { db -> db.execute("DELETE FROM history_forget"); db.fetchOne("SELECT count(*) FROM history_out") { it.long(0) } }
        assertEquals(1L, count)
        assertEquals(emptyList<ID16>(), process.folder.take()!!.forgets)
        (process.life.who() as Who.Here).lease.check()
        val names = phone.files().keys.filter { !it.endsWith("-wal") && !it.endsWith("-shm") }
        assertNotNull(phone.start().folder.take())
        assertEquals(names, phone.files().keys.filter { !it.endsWith("-wal") && !it.endsWith("-shm") })
        assertEquals(keys, phone.keyFiles())
        assertEquals(process.shown().toSet(), phone.start().shown().toSet())
    }

    /** Of a store that was closed, and of one with the log of a process that died. Where nothing can be made and nothing written it is read all the same, as on a full disk. */
    @Test fun aStoreThatNobodyHasOpenIsReadAsItLies() = test {
        val left = phone()
        left.start().lives()
        for (what in listOf("closed", "with a log", "with a log alone")) for (isShut in listOf(false, true)) {
            val phone = left.copy(temporary.resolve("phone-${count++}"))
            val log = phone.messages.resolve("messages.sqlite-wal")
            when (what) {
                "closed" -> { MessagesStore.open(phone.messages).close(); assertFalse(log.exists()) }
                "with a log alone" -> assertTrue(phone.messages.resolve("messages.sqlite-shm").delete())
            }
            if (what != "closed") assertTrue(log.length() > 0)
            val files = phone.messages.listFiles()!!
            if (isShut) assertTrue(files.all { it.setWritable(false) } && phone.messages.setWritable(false))
            val before = phone.files()
            val note = runCatching { phone.start().folder.take() }
            if (isShut) assertTrue(phone.messages.setWritable(true))
            val after = phone.files()
            assertEquals(before.keys, after.keys, "$what, $isShut")
            for ((name, content) in before) assertTrue(content.contentEquals(after[name]), "$what, $isShut: $name has changed")
            assertNull(note.exceptionOrNull(), "$what, $isShut")
            assertEquals(listOf(gone) to mapOf(kept to a.texts.last { "record" in it }), note.getOrNull()!!.forgets to words(note.getOrNull()), "$what, $isShut")
        }
    }

    /** What waiting never heals keeps nobody here: a table without its columns gives nothing, and every other one what it has. */
    @Test fun aStoreOfANewerPlainGivesWhatItsTablesStillSay() = test {
        val (forgets, records) = listOf(gone) to setOf(kept)
        for ((change, left) in listOf(
            "ALTER TABLE history_out RENAME COLUMN record TO sealed" to (forgets to emptySet()),
            "ALTER TABLE history_out RENAME COLUMN created_at TO made" to (forgets to emptySet()),
            "ALTER TABLE history_out RENAME TO history_up" to (forgets to emptySet()),
            "ALTER TABLE history_forget RENAME COLUMN record_id TO id" to (emptyList<ID16>() to records),
            "ALTER TABLE account RENAME COLUMN account_id TO name" to (forgets to records),
            "ALTER TABLE account RENAME COLUMN self_contact_id TO self" to (forgets to records),
            "ALTER TABLE account RENAME TO owner" to (forgets to records),
            "ALTER TABLE contact RENAME COLUMN account_key TO key" to (forgets to records),
            "ALTER TABLE contact RENAME TO person" to (forgets to records),
        )) for (isInUse in listOf(true, false)) {
            val phone = phone()
            val process = phone.start()
            process.lives()
            process.real.open().write { it.execute(change) }
            val next = if (isInUse) process else phone.start()
            val taken = runCatching { next.folder.take() }
            assertNull(taken.exceptionOrNull(), change)
            assertEquals(left, taken.getOrNull()?.let { it.forgets to words(it).keys }, change)
            assertNull(runCatching { next.life.signOut() }.exceptionOrNull(), change)
            assertNotNull(next.signIn(b), change)
        }
    }

    /** The row can be read, and names no account: that is damage, and the history counts. */
    @Test fun aStoreThatNamesNobodyIsThatOfItsSession() = test {
        for (name in listOf("not an id", "")) {
            val process = phone().start()
            process.lives()
            process.real.open().write { it.execute("UPDATE account SET account_id = ?", arguments(name)) }
            val note = process.folder.take()
            assertNotNull(note, name)
            assertEquals(Triple(a.id, listOf(gone), setOf(kept)), Triple(note!!.account, note.forgets, words(note).keys))
        }
    }

    /** What is there before the damage counts, and the damage is not counted: three sign-outs that fail put no store aside. */
    @Test fun aDamagedStoreHoldsNobodyBack() = test {
        for (part in listOf("header", "record", "all")) {
            val phone = phone()
            phone.start().run { lives(); assertNotNull(real.open()); real.folder.signedIn() }
            // All of it in the database file.
            MessagesStore.open(phone.messages).close()
            val size = phone.store.length()
            RandomAccessFile(phone.store, "rw").use { file ->
                when (part) {
                    "header" -> file.write(ByteArray(100) { 7 })
                    "all" -> { file.seek(4096); while (file.filePointer < size) file.write(ByteArray(4096) { 7 }) }
                    else -> {
                        // The page that has the record, and no other.
                        val record = String(kept.bytes, Charsets.ISO_8859_1)
                        val at = String(phone.store.readBytes(), Charsets.ISO_8859_1).indexOf(record)
                        assertTrue(at > 0)
                        file.seek(at / 4096 * 4096L)
                        file.write(ByteArray(4096) { 7 })
                    }
                }
            }
            val process = phone.start()
            val taken = runCatching { process.folder.take() }
            assertNull(taken.exceptionOrNull(), part)
            val note = taken.getOrNull()
            assertEquals(if (part == "record") listOf(gone) to 0 else null, note?.let { it.forgets to it.records.size }, part)
            assertFalse(phone.messages.resolve("damaged-starts").exists(), part)
            assertNull(runCatching { process.life.signOut() }.exceptionOrNull(), part)
            assertEquals(Who.Nobody, process.life.who())
            assertFalse(phone.store.exists())
            process.life.payOwed()
            assertNotNull(process.signIn(b))
        }
    }

    /** The disk does not give it now: then nobody is signed out, and nothing has gone. */
    @Test fun aStoreThatCannotBeReadNowKeepsItsPersonHere() = test {
        val before = phone()
        before.start().lives()
        // Another file: SQLite would take the descriptor of the one that this process has open.
        val phone = before.copy(temporary.resolve("phone-${count++}"))
        assertTrue(phone.store.setReadable(false))
        val process = phone.start()
        assertTrue(runCatching { process.folder.take() }.exceptionOrNull() is IOException)
        process.life.signOut()
        assertEquals(Who.Leaving, process.life.who())
        assertTrue(phone.store.setReadable(true))
        process.life.finishSignOut()
        assertEquals(Who.Nobody, process.life.who())
        process.life.payOwed()
        assertEquals(setOf(gone) to setOf(kept), server.forgotten[a.id] to server.records[a.id]?.keys)
    }

    @Test fun aStoreOfSomebodyElseGivesNothing() = test {
        val phone = phone()
        val process = phone.start()
        process.lives()
        process.real.open().write { it.execute("UPDATE account SET account_id = ?", arguments(b.id.uuidString)) }
        assertNull(process.folder.take())
        val session = phone.messages.resolve("session.json")
        // It may say more later: that is not "nobody can say".
        assertTrue(session.setReadable(false))
        assertTrue(runCatching { phone.start().folder.take() }.exceptionOrNull() is IOException)
        assertTrue(runCatching { phone.start().real.folder.unsent() }.exceptionOrNull() is IOException, "also without a look at the keys")
        assertTrue(session.setReadable(true))
        session.writeText("half of i")
        assertEquals(b.id, phone.start().folder.take()?.account, "nobody can say who is signed in, and the store does")
    }

    /** The session is damaged, so the store alone says whose the note is, and only the vault can say whose the token is. The two go together when both say the same. */
    @Test fun aNoteNeverGoesWithTheTokenOfSomebodyElse() = test {
        for (owner in listOf(a, b)) for (named in listOf(null, a)) {
            val server = LifeServer()
            val phone = phone()
            LifeProcess(phone, server).run {
                val lease = signIn(a)!!
                scan(a, lease)
                folder.store("forget", gone, a.text("deleted message"))
                real.open().write { it.execute("UPDATE account SET account_id = ?", arguments(owner.id.uuidString)) }
                if (named != null) custody.token(SecretItem.Session)!!.use { held -> held.store { custody.writeOwed(SecretItem.ResetProof(false, named.id, 1u, held.id), it) } }
            }
            phone.messages.resolve("session.json").writeText("half of i")
            val process = LifeProcess(phone, server)
            process.life.signOut()
            process.life.payOwed()
            val what = "the store of $owner, the token of $named"
            assertEquals(0, server.live(a), what)
            assertEquals(if (owner === a && named === a) mapOf(a.id to setOf(gone)) else emptyMap(), server.forgotten.mapValues { it.value.toSet() }, what)
            assertNotNull(process.signIn(owner), what)
            process.life.payOwed()
            assertEquals(mapOf(owner.id to setOf(gone)), server.forgotten.mapValues { it.value.toSet() }, what)
            assertFalse(server.isMixed, what)
        }
    }

    /** The pinned key, else whichever here is the record's. Without it records are of no use to anybody, and the forgets go all the same. */
    @Test fun aRecordIsSealedWithTheKeyThatTheStoreTrusts() = test {
        for (pinned in listOf("its own", "another one", "none")) for (with in listOf("a scan's", "many made here", "one that waits", "none")) {
            val process = phone().start()
            process.lives()
            val other = AccountKey()
            process.custody.storeMade(a.id, other)
            process.real.open().write { db ->
                when (pinned) {
                    "another one" -> db.execute("UPDATE contact SET account_key = ?", arguments(other.publicKey.raw))
                    "none" -> db.execute("UPDATE contact SET account_key = NULL")
                }
            }
            if (with != "a scan's") process.custody.forgetJoined(a.id)
            when (with) {
                "many made here" -> {
                    process.custody.storeMade(a.id, a.key)
                    var more = 0
                    while (process.custody.accountKeys(a.id).first().key == a.key.publicKey && more++ < 50) process.custody.storeMade(a.id, AccountKey())
                }
                "one that waits" -> process.custody.storePending(a.id, a.key, replaces = other.publicKey)
            }
            val note = process.folder.take()!!
            assertEquals(listOf(gone), note.forgets)
            val isThere = pinned != "another one" && with in listOf("a scan's", "many made here")
            assertEquals(if (isThere) 1 else 0, note.records.size, "pinned $pinned, with $with")
            assertEquals(note.records.map { it.id }.toSet(), words(note).keys)
        }
    }

    /** The Keystore is not there for a moment: that is no "never". One whose key is lost for good is. */
    @Test fun aKeyThatCannotBeReadNowKeepsItsPersonHere() = test {
        val phone = phone()
        val process = phone.start()
        process.lives()
        val item = phone.root.resolve("Keys").listFiles()!!.single { SecretItem.named(it.name).let { item -> item is SecretItem.Account && item.origin == Origin.Joined } }
        item.writeText("something else")
        process.life.signOut()
        assertEquals(Who.Leaving, process.life.who())
        // A file that does not open is lost once a later start has found it so too.
        val tries = (0..9).asSequence().takeWhile { runBlocking { phone.start().run { life.finishSignOut(); life.who().also { assertTrue(it == Who.Leaving || it == Who.Nobody, "$it") } } } != Who.Nobody }.count()
        assertTrue(tries in 0..2, "$tries")
        phone.start().life.payOwed()
        assertEquals(setOf(gone) to emptySet<ID16>(), server.forgotten[a.id] to server.records[a.id]?.keys.orEmpty())
    }

    /** The first of two keys was read, and the second cannot be: whoever gives up clears the first. */
    @Test fun noKeyStaysInMemoryWhenTheNextOneCannotBeRead() = test {
        val phone = phone()
        val process = phone.start()
        process.lives()
        process.custody.storeMade(a.id, AccountKey())
        process.real.open().write { it.execute("UPDATE contact SET account_key = NULL") }
        for (what in listOf("the Keystore says no", "it fails")) {
            val made = ArrayList<AccountData>()
            val folder = StoreAccountFolder(process.real.folder, process.custody, { key, account ->
                if (what == "it fails" && made.size == 1) throw IOException(what)
                AccountData(key, account).also { made += it }
            }) { 0 }
            var asked = 0
            if (what != "it fails") phone.keys.before = { if (++asked >= 2) throw KeyRefusal(KeyRefusal.Reason.NotNow) }
            assertTrue(runCatching { folder.take() }.exceptionOrNull() is IOException, what)
            phone.keys.before = {}
            assertEquals(1, made.size, what)
            assertTrue(made.all { data -> runCatching { data.sealSettings(ByteArray(2)) }.exceptionOrNull() is IllegalStateException }, "$what, and a key is left")
        }
    }

    @Test fun theKeyOfANoteThatCannotBeKeptIsCleared() = test {
        val phone = phone()
        val process = phone.start()
        val _ = process.signIn(a)
        val made = ArrayList<Secret>()
        val notes = OwedNotes(NoteFiles { phone.owed }, process.custody, newKey = { Secret.random().also { made += it } })
        val note = OwedNote(a.id, listOf(gone), emptyList())
        watchDisk { _, file -> if (file.name.startsWith("note-key")) throw IOException("the disk") }
        assertTrue(runCatching { notes.keepForLater(note) }.exceptionOrNull() is IOException)
        watchDisk(null)
        notes.keepForLater(note)
        assertEquals(2, made.size)
        assertTrue(made.all { key -> runCatching { key.read { } }.exceptionOrNull() is IllegalStateException }, "a key is left")
    }

    @Test fun aRecordThatNoOtherDeviceCouldReadIsLeftOut() = test {
        val process = phone().start()
        process.lives()
        process.real.open().write { db ->
            db.execute("INSERT INTO history_out VALUES (?, ?, 1)", arguments(ID16.random().bytes, a.record(kept, "of another place").plaintext()))
            db.execute("INSERT INTO history_out VALUES (?, ?, 2)", arguments(ID16.random().bytes, byteArrayOf(1, 2, 3)))
            db.execute("INSERT INTO history_out VALUES (?, ?, 3)", arguments(byteArrayOf(1), byteArrayOf(1)))
        }
        assertEquals(setOf(kept), words(process.folder.take()).keys)
    }

    // Signing out

    /** Work of the session goes on in the store while its person signs out: it ends, and nothing of it stays. */
    @Test fun aSignOutEndsAStoreThatIsInUse() = test {
        repeat(5) {
            val phone = phone()
            val process = phone.start()
            process.lives()
            val store = process.real.open()
            process.outside.show("countdown", a.text("countdown"))
            val begun = CompletableDeferred<Unit>()
            val writer = async(Dispatchers.IO) {
                var at = 0
                runCatching { while (true) { store.write { it.execute("INSERT INTO engine_value VALUES (?, ?)", arguments("late.${at++}", a.text("late word").encodeToByteArray())) }; if (at == 3) { val _ = begun.complete(Unit) } } }.exceptionOrNull()
            }
            begun.await()
            process.life.signOut()
            val error = writer.await()
            assertTrue(error is StoreRetired, "$error")
            assertTrue(runCatching { store.read { } }.exceptionOrNull() is StoreRetired)
            assertEquals(emptyList<String>(), phone.messages.list().orEmpty().toList())
            assertEquals(emptyMap<String, String>(), process.outside.shown())
            assertFalse(SecretItem.DeviceKey in process.custody.items())
            for ((name, content) in phone.files()) assertFalse(a.texts.any { it in content.decodeToString() }, name)
            assertEquals(mapOf(kept to a.texts.last { "record" in it }), words(process.notes.note(process.notes.signOuts().single().token)))
            process.life.payOwed()
            assertEquals(setOf(gone), server.forgotten[a.id])
            assertNotNull(process.signIn(b))
            assertTrue(runCatching { store.write { } }.exceptionOrNull() is StoreRetired)
        }
    }

    /** The process ends between any two files of the folder: the mark is there as long as one is, and the next start ends it with the store half gone. */
    @Test fun aDeathWithinTheDeletionOfTheFolderIsMadeGood() = test {
        val phone = phone()
        phone.start().run { lives(); life.start() }
        val process = phone.start()
        assertNotNull(process.real.open())
        val seen = ArrayList<LifePhone>()
        watchDisk { _, file -> if (file.startsWith(phone.messages)) seen += phone.copy(temporary.resolve("moment-${count++}")) }
        process.life.signOut()
        watchDisk(null)
        val (begun, others) = seen.partition { "erase-owed" in it.messages.list().orEmpty() }
        for (moment in others) assertTrue(moment.messages.list().orEmpty().toSet().let { it.isEmpty() || it.containsAll(listOf("messages.sqlite", "session.json")) })
        val whole = begun.first { it.store.exists() }
        val files = whole.messages.list().orEmpty().filter { it != "erase-owed" }
        assertEquals(setOf("messages.sqlite", "messages.sqlite-wal", "messages.sqlite-shm", "session.json"), files.toSet())
        // A loss of power may bring back any of the files that were deleted before the folder was synced.
        for (left in 0..<(1 shl files.size)) {
            val moment = whole.copy(temporary.resolve("moment-${count++}"))
            files.forEachIndexed { at, name -> if (left and (1 shl at) == 0) assertTrue(moment.messages.resolve(name).delete()) }
            val what = "left ${moment.messages.list().orEmpty().toList()}"
            val next = moment.start()
            assertNull(next.folder.take(), "$what: a store that goes")
            assertTrue(runCatching { next.folder.signIn(b.signedIn, ID16.random()) {} }.exceptionOrNull() is IOException, what)
            assertEquals(emptyList<String>(), next.shown(), what)
            next.life.start()
            assertEquals(emptyList<String>(), moment.messages.list().orEmpty().toList(), what)
            assertNotNull(next.signIn(b), what)
            next.folder.store("chat", null, "Ben's own")
            assertEquals(listOf("Ben's own"), next.shown(), what)
        }
    }

    /** The next person comes in the same moment, with a store, keys and a note of their own. */
    @Test fun theNextPersonStartsWithNothing() = test {
        for (isAsked in listOf(true, false)) {
            val phone = phone()
            val process = phone.start()
            process.lives()
            val late = process.real.open()
            val old = (process.life.who() as Who.Here).lease
            server.isSilent = true
            if (!isAsked) process.life.signOut()
            val lease = process.signIn(b, mayLeave = isAsked)!!
            assertEquals(emptyList<String>(), process.shown())
            assertNull(process.folder.take())
            assertFalse(phone.store.exists(), "a sign-in makes no store")
            val session = process.real.folder.stored(process.real.folder.signedIn()!!)
            assertEquals(listOf(b.id, "Ben", "", null, null, false), session.run { listOf(account, handle, profileName, device?.uuidString, deviceKeyHash?.hex, isEnrolled) })
            assertTrue(runCatching { process.real.folder.open(process.real.folder.signedIn()!!) }.exceptionOrNull() is NotEnrolled)
            process.scan(b, lease)
            val (message, record) = b.text("message") to b.record()
            process.folder.store("chat", null, message)
            process.folder.store("record", record, b.text("record"))
            assertTrue(runCatching { late.write { } }.exceptionOrNull() is StoreRetired)
            assertTrue(runCatching { process.custody.storeDeviceKey(DeviceKey(), old) }.exceptionOrNull() is StoreRetired)
            assertEquals(b.id to listOf(record), process.folder.take()!!.let { note -> note.account to note.records.map { it.id } })
            server.isSilent = false
            process.life.signOut()
            process.life.payOwed()
            assertFalse(server.isMixed)
            assertTrue(gone in server.forgotten[a.id].orEmpty() && kept in server.records[a.id].orEmpty())
            assertEquals(setOf(record), server.records[b.id]?.keys)
            val _ = server.records.remove(b.id)
        }
    }

    // The session

    /** What the server said of the session before says nothing of the new one, and the device, the name and the store stay. */
    @Test fun theSamePersonSignsInAnewWithTheSameDevice() = test {
        val process = phone().start()
        process.lives()
        process.folder.store("name", null, "Ann of the hills")
        val folder = process.real.folder
        val before = folder.stored(folder.signedIn()!!)
        val token = process.custody.token(SecretItem.Session)!!.use { it.id }
        assertEquals(token.uuidString, before.tokenID)
        val _ = folder.update(folder.signedIn()!!) { it.copy(isBanned = true, bannedRule = 3u, wasAskedForKey = true, isBlocksSyncOwed = true) }
        process.life.ended(token, ProofWord.CannotSay, EndReason.Removed)
        assertEquals(true to SessionEnd.REMOVED, folder.stored(folder.signedIn()!!).run { isInvalid to ended })
        assertNotNull(process.signIn(a))
        val after = folder.stored(folder.signedIn()!!)
        assertEquals(before.copy(tokenID = after.tokenID, isEnrolled = false, joinCheckpoint = null, joinRevoked = a.key.publicKey.hex), after, "all but what the end took")
        assertTrue(runCatching { folder.open(folder.signedIn()!!) }.exceptionOrNull() is NotEnrolled, "the server has let this device in for the session before")
        val shown = process.shown().toSet()
        // Another enrollment, and all that was here.
        val _ = process.real.open()
        assertTrue(shown.isNotEmpty())
        assertEquals(shown, process.shown().toSet())
        assertEquals(process.custody.token(SecretItem.Session)!!.use { it.id.uuidString }, after.tokenID)
        assertTrue(before.isEnrolled && before.tokenID != after.tokenID)
    }

    /** An enrollment that the session before began is not gone on with. */
    @Test fun aNewSessionBeginsItsOwnEnrollment() = test {
        val process = phone().start()
        process.lives()
        val folder = process.real.folder
        folder.beginEnrollment(folder.signedIn()!!, ID16.random(), "the one before")
        val before = folder.update(folder.signedIn()!!) { it.copy(enrollmentPrekeys = listOf(SavedPrekey(ByteArray(32), ByteArray(64)))) }
        assertNotNull(folder.enrollment(folder.signedIn()!!))
        assertNotNull(process.signIn(a))
        val after = folder.stored(folder.signedIn()!!)
        assertEquals(before.copy(tokenID = after.tokenID, enrollmentKey = null, enrollmentPrekeys = emptyList()), after)
        assertNull(folder.enrollment(folder.signedIn()!!))
        assertTrue(runCatching { folder.openToEnroll(folder.signedIn()!!, "the one before") }.exceptionOrNull() is NotEnrolled)
    }

    /** A session that names no token is of no use, and its person can sign in again or leave. */
    @Test fun aSessionWithoutTheNameOfItsTokenHoldsNobodyBack() = test {
        for (signsOut in listOf(true, false)) {
            val phone = phone()
            phone.start().run { lives(); val _ = real.folder.update(real.folder.signedIn()!!) { it.copy(tokenID = null) } }
            val process = phone.start()
            process.life.start()
            assertTrue((process.life.who() as Who.Here).isOver)
            if (signsOut) process.life.signOut() else assertNotNull(process.signIn(a))
            process.life.payOwed()
            assertEquals(if (signsOut) 0 else 1, server.live(a))
            if (signsOut) assertEquals(Who.Nobody, process.life.who()) else assertTrue(process.shown().containsAll(a.texts.takeLast(3)))
            process.life.signOut()
            process.life.payOwed()
        }
    }

    /** A damaged store that was put aside goes at a start, also while its person is signed in. */
    @Test fun aStoreThatWasPutAsideGoesInTime() = test {
        val phone = phone()
        phone.start().lives()
        val _ = phone.messages.resolve("damaged").mkdirs()
        phone.messages.resolve("damaged/messages.sqlite").writeText("words")
        phone.messages.resolve("damaged-keep").writeText("")
        phone.start().life.start()
        assertTrue(phone.messages.resolve("damaged").exists())
        phone.ahead = (FixedChoices.damagedStoreLife + 1.hours).inWholeMilliseconds
        val process = phone.start()
        process.life.start()
        assertFalse(phone.messages.resolve("damaged").exists())
        assertTrue(process.shown().containsAll(a.texts))
    }
}
