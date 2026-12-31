package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.NoFolderFlush
import com.plainbrowser.core.browsercore.damagedLedgerRecoveryAttempts
import com.plainbrowser.core.browsercore.messagesResetProofSendLimit
import com.plainbrowser.core.messagescore.AccountKey
import com.plainbrowser.core.messagescore.DeletionScope
import com.plainbrowser.core.messagescore.DeviceKey
import com.plainbrowser.core.messagescore.EndReason
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.OwedNote
import com.plainbrowser.core.messagescore.PendingDelete
import com.plainbrowser.core.messagescore.ProofHolder
import com.plainbrowser.core.messagescore.ProofWord
import com.plainbrowser.core.messagescore.ResetProofs
import com.plainbrowser.core.messagescore.Secret
import com.plainbrowser.core.storage.SecretRead
import com.plainbrowser.engine.messages.AccountLife.Who
import com.plainbrowser.engine.messages.SecretItem.Origin
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.io.TempDir

/** Signing in and out, a change of account and Delete Account on one phone, with a death and a failure at every step (docs/plan/04, D14; 05, 2.24). */
@ExtendWith(NoFolderFlush::class)
open class AccountLifeTests {
    protected open val isReal get() = false
    @TempDir lateinit var temporary: File
    private var count = 0
    private val a = Person("Ann", 1)
    private val b = Person("Ben", 2)
    private var server = LifeServer()

    @AfterEach fun nobodyWatches() = watchDisk(null)
    private fun test(work: suspend CoroutineScope.() -> Unit) = runBlocking(block = work)
    private fun anew() { server = LifeServer(); a.texts.clear(); b.texts.clear() }
    private fun phone() = LifePhone(temporary.resolve("phone-${count++}").also { it.mkdirs() }, isReal)
    private fun LifePhone.start(server: LifeServer = this@AccountLifeTests.server) = LifeProcess(this, server)

    private val gone = ID16.random()
    private val kept = a.record()

    /** Somebody who uses Messages: a key of a scan, this device's keys, a chat, a countdown, and three things the server has not taken. */
    private suspend fun LifeProcess.lives(person: Person = a): AccountKey {
        val lease = signIn(person)!!
        scan(person, lease)
        custody.storeDeviceKey(DeviceKey(), lease)
        folder.store("chat", null, person.text("message"))
        folder.store("record", kept, person.text("record"))
        folder.store("forget", gone, person.text("deleted message"))
        folder.store("name", null, person.text("name"))
        outside.show("countdown", person.text("countdown"))
        return person.key
    }

    /** Nothing of [person] can be read in any file, and no key of theirs that a scan brought is here. */
    private fun clean(phone: LifePhone, person: Person, what: String) {
        for ((name, content) in phone.files()) {
            val text = content.decodeToString() + name
            for (secret in person.texts + listOf("$gone", "$kept", gone.hex, kept.hex)) assertFalse(secret in text, "$what: $name holds $secret")
            // As a database has them.
            for (id in listOf(gone, kept)) assertFalse(String(id.bytes, Charsets.ISO_8859_1) in String(content, Charsets.ISO_8859_1), "$what: $name holds an id")
            if (!name.startsWith("Keys")) assertFalse(person.id.uuidString in text && !name.endsWith("deletions.json"), "$what: $name names the account")
        }
        val keys = phone.root.resolve("Keys").list().orEmpty().mapNotNull(SecretItem::named)
        assertTrue(keys.none { it is SecretItem.Account && it.account == person.id && it.origin == Origin.Joined }, what)
    }

    private fun LifePhone.owedFiles() = owed.list().orEmpty().toSet()
    private fun LifePhone.noteKeys() = root.resolve("Keys").list().orEmpty().mapNotNull(SecretItem::named).count { it is SecretItem.NoteKey }

    /** The phone and the server as a death before each look at the disk, the Keystore or the server leaves them, and as [work] does. */
    private suspend fun moments(phone: LifePhone, work: suspend (LifeProcess) -> Unit): List<Pair<LifePhone, LifeServer>> {
        val moments = ArrayList<Pair<LifePhone, LifeServer>>()
        fun look() { server.look(phone); moments += phone.copy(temporary.resolve("moment-${count++}")) to server.copy() }
        watchDisk { _, file -> if (file.startsWith(phone.root)) look() }
        phone.keys.before = ::look
        server.before = { look() }
        try { work(phone.start()) } finally {
            watchDisk(null)
            phone.keys.before = {}
            server.before = {}
        }
        look()
        // Reading changes nothing, so many of them are the same.
        return moments.distinctBy { (at, server) -> at.files().map { (name, content) -> name to content.contentHashCode() }.toSet() to server.sessions.values.toList() }
    }

    private enum class Then { GoOn, SignOut, Other }

    /** From [phone] on a person can go on, sign out, or sign in as another one. In each case nothing is lost that was to go up, and nothing is seen of who has left. */
    private suspend fun goesOn(phone: LifePhone, server: LifeServer, then: Then, what: String, isDeleted: Boolean = false) {
        val before = this.server
        this.server = server
        try { goesOnThere(phone, server, then, what, isDeleted) } finally { this.server = before }
    }

    private suspend fun goesOnThere(phone: LifePhone, server: LifeServer, then: Then, what: String, isDeleted: Boolean) {
        val next = phone.start(server)
        // Before the start has ended nothing of somebody who has left shows either.
        if (next.life.who() is Who.Here) assertEquals(a.id, (next.life.who() as Who.Here).account, what)
        next.life.start()
        var isHere = next.life.who() is Who.Here
        if (isHere) assertTrue(a.texts.any { it in next.shown() }, "$what: signed in without the store")
        when (then) {
            Then.GoOn -> {}
            Then.SignOut -> { next.life.signOut(); isHere = false }
            Then.Other -> {
                assertNotNull(next.signIn(b, mayLeave = true), what)
                isHere = false
                assertEquals(emptyList<String>(), next.shown(), what)
                assertEquals(b.id, (next.life.who() as Who.Here).account, what)
            }
        }
        if (!isHere) {
            clean(phone, a, what)
            next.life.payOwed()
            if (!isDeleted) {
                assertEquals(0, server.live(a), "$what: a session of the one who left is on")
                assertEquals(setOf(gone), server.forgotten[a.id].orEmpty().toSet(), "$what: a deleted message comes back")
                assertEquals(setOf(kept), server.records[a.id].orEmpty().keys.toSet(), "$what: a record is lost")
            } else {
                val names = phone.root.resolve("Keys").list().orEmpty()
                assertTrue(names.none { a.id.hex in it && !it.startsWith("owed-") }, "$what: ${names.toList()}")
            }
            assertEquals(emptySet<String>(), phone.owedFiles(), what)
            assertEquals(0, phone.noteKeys(), what)
            // Block Store's debts end with the next start.
            phone.start(server).life.start()
            assertTrue(phone.backup.there.isEmpty(), what)
        } else {
            assertTrue(server.live(a) > 0 || isDeleted, "$what: signed in with a session that is over")
        }
        if (then == Then.Other) {
            assertEquals(1, server.live(b), what)
            assertEquals(b.id, (phone.start(server).life.who() as Who.Here).account, what)
        }
        assertFalse(server.isMixed, "$what: a note went with somebody else's session")
        assertEquals(emptySet<ID16>(), server.unread, "$what: a record that nobody can read")
    }

    private suspend fun fromEach(moments: List<Pair<LifePhone, LifeServer>>, isDeleted: Boolean = false) {
        for ((at, moment) in moments.withIndex()) for (then in Then.entries) {
            goesOn(moment.first.copy(temporary.resolve("then-${count++}")), moment.second.copy(), then, "moment $at of ${moments.size}, $then", isDeleted)
            val _ = temporary.resolve("then-${count - 1}").deleteRecursively()
        }
    }

    @Test fun aDeathAtAnyStepOfSignOutIsMadeGood() = test {
        val phone = phone()
        phone.start().lives()
        val moments = moments(phone) { it.life.signOut(); it.life.payOwed() }
        assertTrue(moments.size > 20, "${moments.size}")
        fromEach(moments)
    }

    @Test fun aDeathAtAnyStepOfAChangeOfAccountIsMadeGood() = test {
        val phone = phone()
        phone.start().lives()
        for ((at, moment) in moments(phone) { assertNotNull(it.signIn(b, mayLeave = true)) }.withIndex()) {
            server = moment.second
            val next = moment.first.start()
            next.life.start()
            when (val who = next.life.who()) {
                is Who.Here -> if (who.account == a.id) assertTrue(next.shown().containsAll(a.texts.filter { "deleted" !in it })) else {
                    clean(moment.first, a, "moment $at")
                    assertEquals(emptyList<String>(), next.shown())
                    assertTrue(next.custody.token(SecretItem.Session)!!.use { server.known(it.id).person === b && !server.known(it.id).isOver }, "moment $at")
                }
                else -> { assertEquals(Who.Nobody, who, "moment $at"); clean(moment.first, a, "moment $at") }
            }
            assertNotNull(next.signIn(b, mayLeave = true), "moment $at")
            next.life.payOwed()
            clean(moment.first, a, "moment $at")
            // A session that never came to be is ended at the next start.
            moment.first.start().life.start()
            assertEquals(0 to 1, server.live(a) to server.live(b), "moment $at")
            assertEquals(setOf(gone), server.forgotten[a.id]?.toSet(), "moment $at")
            assertFalse(server.isMixed)
        }
    }

    @Test fun aDeathAtAnyStepOfADeletionIsMadeGood() = test {
        val phone = phone()
        phone.start().run {
            lives()
            custody.storeMade(a.id, AccountKey())
            life.wantDeletion()
        }
        val moments = moments(phone) { assertEquals(DeletionAnswer.Deleted, it.sendDeletion()); it.life.payOwed() }
        for ((at, moment) in moments.withIndex()) {
            // Sent or not, the server says at the next start what it did.
            fromEach(listOf(moment).filter { it.second.deleted.isNotEmpty() }.map { it.first to it.second }, isDeleted = true)
            if (moment.second.deleted.isEmpty()) {
                server = moment.second
                val next = moment.first.start()
                assertTrue(a.texts.all { it in next.shown() }, "moment $at: something went before the server's yes")
            }
        }
        assertEquals(1, moments.last().second.requests[a.id]!!.size)
    }

    /** The disk is full from one step on, or fails once. Either the person is signed in and everything is there, or signed out and nothing shows. */
    @Test fun aSignOutThatFailsSomewhereKeepsAllOrShowsNothing() = test {
        for (isLasting in listOf(true, false)) {
            var at = 0
            var failed = 0
            while (true) {
                val phone = phone()
                anew()
                phone.start().lives()
                var step = 0
                watchDisk { what, file -> if (file.startsWith(phone.root)) { step += 1; if (step == at || isLasting && step > at && what == "Write") throw IOException("the disk") } }
                val process = phone.start()
                val isOut = runCatching { process.life.signOut() }.onFailure { assertTrue(it is IOException, "$it") }.isSuccess
                watchDisk(null)
                val who = process.life.who()
                val what = "step $at, lasting $isLasting"
                if (isOut) {
                    assertEquals(Who.Nobody, who, what)
                    // What stands outside goes with the next look at it.
                    process.life.start()
                    assertEquals(emptyList<String>(), process.shown(), what)
                } else {
                    failed += 1
                    if (who is Who.Here) assertEquals(a.texts.toSet(), process.shown().toSet(), what) else assertEquals(Who.Nobody, who, what)
                }
                Then.entries[at % 3].let { goesOn(phone, server.copy(), it, "$what, $it") }
                if (step < at) break
                at += 1
            }
            assertTrue(failed > 3 && at > 15, "$failed of $at")
        }
    }

    @Test fun whoeverIsLockedOutLosesNothing() = test {
        for (isLocked in listOf(true, false)) {
            anew()
            val phone = phone()
            phone.start().lives()
            val before = phone.files().filterKeys { !it.startsWith("Outside") }.mapValues { it.value.contentHashCode() }
            if (isLocked) phone.keys.wasPhoneUnlocked = false else phone.keys.isDown = true
            val process = phone.start()
            process.life.start()
            assertTrue(process.life.who() != Who.Nobody)
            assertTrue(runCatching { process.signIn(b, mayLeave = true) }.exceptionOrNull() is IOException)
            process.life.signOut()
            assertTrue(process.life.who() !is Who.Here)
            process.life.finishSignOut()
            assertEquals(before, phone.files().mapValues { it.value.contentHashCode() }.filterKeys { it != "key-loss" && it != "Owed/leaving.json" && !it.startsWith("Outside") })
            phone.keys.wasPhoneUnlocked = true
            phone.keys.isDown = false
            phone.start().life.finishSignOut()
            goesOn(phone, server, Then.Other, "unlocked")
        }
    }

    @Test fun anotherAccountAsksFirst() = test {
        val process = phone().start()
        process.lives()
        assertNull(process.signIn(b))
        assertEquals(a.id, (process.life.who() as Who.Here).account)
        assertEquals(a.texts.toSet(), process.shown().toSet())
    }

    /** The store stays, the session before is ended at the server, and what comes late in its name is refused. */
    @Test fun theSamePersonSignsInAgainAndFindsEverything() = test {
        val process = phone().start()
        process.lives()
        val old = (process.life.who() as Who.Here).lease
        val new = process.signIn(a)!!
        assertEquals(a.texts.toSet(), process.shown().toSet())
        assertTrue(runCatching { old.check() }.exceptionOrNull() is StoreRetired)
        new.check()
        process.life.start()
        assertEquals(1, server.live(a))
        assertEquals(a.id, (process.life.who() as Who.Here).account)
    }

    // The note of what was not sent

    /** Its key is there before it, both before the token is owed, and that before anything goes. */
    @Test fun theNoteIsSafeBeforeAnythingGoes() = test {
        val phone = phone()
        phone.start().lives()
        val seen = moments(phone) { it.life.signOut() }.map { (at, _) ->
            val keys = at.root.resolve("Keys").list().orEmpty().toSet()
            val hasKey = keys.any { it.startsWith("note-key.") && !it.endsWith(".new") }
            val hasNote = at.owedFiles().any { it.endsWith(".note") }
            val isOwed = keys.any { it.startsWith("sign-out-token.") && !it.endsWith(".new") }
            val isWhole = at.store.exists() && at.messages.resolve("session.json").exists() && at.outside.list().orEmpty().isNotEmpty()
            assertTrue((!hasNote || hasKey) && (!isOwed || hasNote) && (isWhole || isOwed), "$hasKey $hasNote $isOwed $isWhole")
            hasKey to hasNote
        }.toSet()
        assertEquals(setOf(false to false, true to false, true to true), seen)
        // The sweep of the secrets leaves the key, and it is known by its name.
        val process = phone.start()
        assertEquals(1, process.custody.items().count { it is SecretItem.NoteKey })
        val token = process.notes.signOuts().single().token
        assertEquals(listOf(gone) to listOf(kept), process.notes.note(token)!!.let { note -> note.forgets to note.records.map { it.id } })
    }

    /** The disk took it and holds something else: then nothing goes, and the person is still signed in. */
    @Test fun aNoteIsReadBackBeforeAnythingGoes() = test {
        val phone = phone()
        val process = phone.start()
        process.lives()
        watchDisk { step, file -> if (file.startsWith(phone.owed) && file.name.endsWith(".note") && step == "Move") file.writeText("something else") }
        assertTrue(runCatching { process.life.signOut() }.exceptionOrNull() is IOException)
        watchDisk(null)
        assertTrue(process.life.who() is Who.Here)
        assertEquals(a.texts.toSet(), process.shown().toSet())
    }

    /** The screen that asked is gone: in the same process it is all there or nothing is, and never a part. */
    @Test fun aSignOutThatIsCalledOffIsWholeOrNone() = test {
        var at = 0
        var isOver = false
        val found = HashSet<Boolean>()
        while (!isOver) {
            anew()
            val phone = phone()
            val process = phone.start()
            process.lives()
            var left = ++at
            val job = async(start = CoroutineStart.LAZY) { process.life.signOut() }
            watchDisk { _, file -> if (file.startsWith(phone.root) && --left == 0) job.cancel() }
            job.join()
            watchDisk(null)
            isOver = left > 0
            val isHere = process.life.who() is Who.Here
            found += isHere
            if (isHere) assertEquals(a.texts.toSet(), process.shown().toSet(), "moment $at") else clean(phone, a, "moment $at")
        }
        assertTrue(false in found)
    }

    @Test fun aNoteWithoutItsKeyGoesAndOneWhoseKeyCannotBeReadStays() = test {
        val phone = phone()
        phone.start().run { lives(); life.signOut() }
        server.isSilent = true
        val note = phone.owedFiles().single { it.endsWith(".note") }
        phone.keys.isDown = true
        phone.start().life.start()
        phone.keys.isDown = false
        assertTrue(note in phone.owedFiles())
        phone.start().life.start()
        assertTrue(note in phone.owedFiles())
        val _ = phone.root.resolve("Keys").listFiles()!!.single { it.name.startsWith("note-key.") }.delete()
        val _ = phone.start().run { life.start(); life.who() }
        assertEquals(setOf("signouts.json"), phone.owedFiles(), "no damaged note is kept")
        server.isSilent = false
        phone.start().life.start()
        assertEquals(emptySet<String>() to 0, phone.owedFiles() to server.live(a))
    }

    /** With its own token, never with the new session, and nothing old is written over what is newer. */
    @Test fun aNoteThatIsOwedWhileItsPersonIsBackGoesWithItsOwnSession() = test {
        val phone = phone()
        phone.start().run { lives(); life.signOut() }
        server.isSilent = true
        val process = phone.start()
        val _ = process.signIn(a)
        process.life.start()
        assertTrue(phone.owedFiles().any { it.startsWith("signout-") })
        server.isSilent = false
        val used = ArrayList<Boolean>()
        server.before = { if (it == "send") used += true }
        process.life.payOwed()
        assertEquals(listOf(true), used)
        assertEquals(setOf(gone) to setOf(kept), server.forgotten[a.id]?.toSet() to server.records[a.id]?.keys?.toSet())
        assertEquals(1, server.live(a), "the new one")
        assertEquals(emptySet<String>(), phone.owedFiles())
    }

    /** Its session has no device, or is over: forgets and records wait for the person's next session, one note for all, and the name does not. */
    @Test fun whatARefusedSessionLeftGoesWithTheNextOneOfThatPersonAlone() = test {
        for (isOver in listOf(true, false)) {
            anew()
            val phone = phone()
            val more = ID16.random()
            for (round in 0..1) phone.start().run {
                if (round == 0) lives() else { val _ = signIn(a); folder.store("forget", more, a.text("other deleted message")); folder.store("record", kept, a.text("record")) }
                val token = custody.token(SecretItem.Session)!!.use { it.id }
                if (isOver) server.known(token).isOver = true else server.known(token).hasDevice = false
                life.signOut()
                life.payOwed()
                assertEquals(listOf("later"), phone.owedFiles().map { it.substringBefore('-') }, "one for each account")
                clean(phone, a, "a refused session")
            }
            val process = phone.start()
            val _ = process.signIn(b)
            process.life.payOwed()
            assertEquals(null, server.forgotten[a.id])
            assertEquals(emptyList<String>(), process.shown())
            val _ = process.signIn(a, mayLeave = true)
            process.life.payOwed()
            assertEquals(setOf(gone, more) to setOf(kept), server.forgotten[a.id]?.toSet() to server.records[a.id]?.keys?.toSet())
            assertEquals(null, server.rests[a.id], "an old name")
            process.life.payOwed()
            assertEquals(emptySet<String>() to 0, phone.owedFiles() to phone.noteKeys())
            assertFalse(server.isMixed)
        }
    }

    /** A message that was deleted after it was kept does not go up again. */
    @Test fun aForgetTakesItsRecordOutOfTheNote() {
        val record = OwedNote.Record(gone, byteArrayOf(1))
        val both = OwedNote(a.id, records = listOf(record)) + OwedNote(a.id, forgets = listOf(gone))
        assertEquals(listOf(gone) to 0, both.forgets to both.records.size)
    }

    @Test fun theNotesOfADeletedAccountGo() = test {
        val phone = phone()
        phone.start().run {
            lives()
            server.known(custody.token(SecretItem.Session)!!.use { it.id }).hasDevice = false
            life.signOut()
            life.payOwed()
        }
        server.isSilent = true
        phone.start().run { val _ = signIn(a); folder.store("forget", gone, a.text("deleted message")); life.signOut(); life.payOwed() }
        assertEquals(setOf("later", "signout", "signouts.json"), phone.owedFiles().map { it.substringBefore('-') }.toSet())
        server.isSilent = false
        server.delete(a)
        phone.start().life.start()
        assertEquals(emptySet<String>() to 0, phone.owedFiles() to phone.noteKeys())
    }

    /** What waits for the next session of an account goes when that session deletes it. */
    @Test fun whatWaitsForAnAccountGoesWithItsDeletion() = test {
        val phone = phone()
        val process = phone.start()
        process.lives()
        server.known(process.custody.token(SecretItem.Session)!!.use { it.id }).hasDevice = false
        process.life.signOut()
        process.life.payOwed()
        assertEquals(1, phone.noteKeys())
        val _ = process.signIn(a)
        process.life.wantDeletion()
        assertEquals(DeletionAnswer.Deleted, process.sendDeletion())
        assertEquals(emptySet<String>() to 0, phone.owedFiles() to phone.noteKeys())
    }

    /** The route is on the disk before anything else follows from it, and from then on the server hears only of the end. */
    @Test fun aBannedAccountSignsOutAndItsNoteWaits() = test {
        for (isKnown in listOf(true, false)) {
            anew()
            val phone = phone()
            val process = phone.start()
            process.lives()
            server.banned += a
            if (isKnown) process.folder.banned()
            val moments = moments(phone) { it.life.signOut(); it.life.payOwed() }
            assertEquals(if (isKnown) listOf("sign out") else listOf("send", "sign out"), server.asked)
            for ((at, then) in moments) {
                server = then
                val next = at.start()
                val names = at.owedFiles()
                val isRoute = "signouts.json" in names && "true" in at.owed.resolve("signouts.json").readText()
                if (!isKnown && names.any { it.startsWith("later") }) assertTrue(isRoute || "signouts.json" !in names, "the route is there before the note moves")
                server.asked.clear()
                next.life.start()
                if (isRoute) assertFalse("send" in server.asked, "from the route on only the end of the session is asked for")
                if (next.life.who() is Who.Here) { next.life.signOut(); next.life.payOwed() }
                assertEquals(listOf("later"), at.owedFiles().map { it.substringBefore('-') })
                assertEquals(0, server.live(a))
                clean(at, a, "banned")
                server.banned.clear()
                val _ = next.signIn(a)
                next.life.payOwed()
                assertEquals(setOf(gone), server.forgotten[a.id]?.toSet())
            }
        }
    }

    /** What waits for a banned account stays where it is while that account is signed in, without a question. */
    @Test fun aBannedSessionIsNotAskedToTakeWhatWaits() = test {
        val phone = phone()
        val process = phone.start()
        process.lives()
        server.banned += a
        process.folder.banned()
        process.life.signOut()
        process.life.payOwed()
        val _ = process.signIn(a)
        process.folder.banned()
        server.asked.clear()
        process.life.payOwed()
        assertEquals(emptyList<String>(), server.asked)
        assertEquals(setOf(gone), process.notes.later(a.id)!!.forgets.toSet())
    }

    // Delete Account

    /** No answer is neither yes nor no: nothing goes, nothing can be called back, the same is asked again, and the person can sign out. */
    @Test fun aDeletionWithoutAnAnswerIsAskedAgain() = test {
        for (isDone in listOf(true, false)) for (signsOut in listOf(true, false)) {
            anew()
            val phone = phone()
            val process = phone.start()
            process.lives()
            process.life.wantDeletion()
            assertTrue(process.life.cancelDeletion())
            assertEquals(emptySet<String>(), phone.owedFiles())
            process.life.wantDeletion()
            if (isDone) server.losesAnswers = true else server.isSilent = true
            assertEquals(DeletionAnswer.Unknown, process.sendDeletion())
            assertFalse(process.life.cancelDeletion())
            assertEquals(a.texts.toSet(), process.shown().toSet())
            val next = phone.start()
            next.life.start()
            assertFalse(next.life.cancelDeletion())
            assertEquals(a.texts.toSet(), next.shown().toSet())
            if (signsOut) {
                next.life.signOut()
                clean(phone, a, "signed out meanwhile")
                next.life.payOwed()
                assertTrue(phone.owedFiles().contains("deletions.json"))
            }
            server.losesAnswers = false
            server.isSilent = false
            next.life.payOwed()
            assertEquals(Who.Nobody, next.life.who())
            assertEquals(setOf(a), server.deleted)
            assertEquals(1, server.requests[a.id]!!.size, "the same request")
            clean(phone, a, "deleted")
            assertEquals(emptySet<String>(), phone.owedFiles())
            assertNotNull(next.signIn(b))
        }
    }

    @Test fun aRefusedDeletionTakesNothingAway() = test {
        val phone = phone()
        val process = phone.start()
        process.lives()
        process.life.wantDeletion()
        server.refuses = true
        assertEquals(DeletionAnswer.Refused, process.sendDeletion())
        assertEquals(a.texts.toSet(), process.shown().toSet())
        assertEquals(emptySet<String>(), phone.owedFiles())
        process.life.wantDeletion()
        server.refuses = false
        assertEquals(DeletionAnswer.Deleted, process.sendDeletion())
        assertEquals(Who.Nobody, process.life.who())
    }

    /** Somebody else is there by the time the server says yes: only the deleted account's things go. */
    @Test fun aDeletionThatIsAnsweredLateLeavesTheNextPersonAlone() = test {
        val phone = phone()
        val process = phone.start()
        process.lives()
        process.custody.storeMade(a.id, AccountKey())
        process.life.wantDeletion()
        server.losesAnswers = true
        assertEquals(DeletionAnswer.Unknown, process.sendDeletion())
        val lease = process.signIn(b, mayLeave = true)!!
        val key = AccountKey()
        process.custody.storeMade(b.id, key)
        process.folder.store("chat", null, b.text("message"))
        server.losesAnswers = false
        process.life.payOwed()
        lease.check()
        assertEquals(b.texts, process.shown())
        assertTrue(process.custody.accountKey(b.id, key.publicKey, isExpected = true) is SecretRead.Present)
        assertEquals(emptyList<SecretItem.Account>(), process.custody.accountKeys(a.id))
        assertEquals(1, server.live(b))
        assertEquals(emptySet<String>(), phone.owedFiles())
    }

    /** Three starts have to find it so. Until then nobody signs in, and signing out goes on. What can be read of it is kept. */
    @Test fun aDamagedListOfDeletionsIsNeverAnEmptyOne() = test {
        val phone = phone()
        phone.start().run {
            custody.storeMade(a.id, AccountKey())
            notes.write(Deletions(mapOf(a.id to PendingDelete(DeletionScope.AccountOnly, localErased = true)), listOf(DeletionWish(b.id, ID16.random(), ID16.random(), isSent = false))))
        }
        val list = phone.owed.resolve("deletions.json")
        list.writeText(list.readText().dropLast(20))
        repeat(2) {
            val process = phone.start()
            process.life.start()
            process.life.start()
            assertTrue(runCatching { process.signIn(b) }.exceptionOrNull() is IOException)
            assertEquals(1, process.custody.accountKeys(a.id).size)
        }
        val process = phone.start()
        process.life.start()
        assertEquals(0, process.custody.accountKeys(a.id).size)
        assertNotNull(process.signIn(b))
        assertEquals(emptySet<String>(), phone.owedFiles())
    }

    /** The copy of a damaged list names accounts. Wherever a death comes, it goes with the list. */
    @Test fun theCopyOfADamagedListNeverStaysAlone() = test {
        for (isReadable in listOf(true, false)) {
            val phone = phone()
            phone.start().notes.write(Deletions(mapOf(a.id to PendingDelete(DeletionScope.AccountOnly, localErased = true))))
            phone.owed.resolve("deletions.json").run { if (isReadable) appendText("x") else writeText("${a.id}") }
            repeat(FixedChoices.damagedLedgerRecoveryAttempts - 1) { phone.start().life.start() }
            val all = moments(phone) { it.life.start() }
            assertTrue(all.any { (at, _) -> "deletions.damaged" in at.owedFiles() })
            for ((number, moment) in all.withIndex()) {
                repeat(2) { moment.first.start(moment.second).life.start() }
                assertEquals(emptySet<String>(), moment.first.owedFiles(), "readable $isReadable, moment $number")
            }
        }
    }

    @Test fun aDamagedListOfSignOutsIsMadeAnewFromTheTokens() = test {
        val phone = phone()
        server.isSilent = true
        phone.start().run { lives(); life.signOut(); life.payOwed() }
        for (damage in listOf("", "{", """{"owed":[{"token":"x"}]}""")) {
            phone.owed.resolve("signouts.json").writeText(damage)
            assertEquals(1, phone.start().notes.signOuts().size, damage)
        }
        server.isSilent = false
        phone.start().life.start()
        assertEquals(0 to emptySet<String>(), server.live(a) to phone.owedFiles())
    }

    // The session

    /** It never heals, so the person can always sign out of it, and then anybody signs in. The token is ended, and what was not sent goes up when its person is back. */
    @Test fun aDamagedSessionCanBeSignedOut() = test {
        val phone = phone()
        phone.start().lives()
        phone.messages.resolve("session.json").writeText("half of i")
        for ((at, moment) in moments(phone) { process ->
            process.life.start()
            assertEquals(Who.Damaged, process.life.who())
            assertTrue(runCatching { process.signIn(b, mayLeave = true) }.exceptionOrNull() is IOException)
            assertTrue(phone.store.exists(), "nothing goes without the person")
            process.life.signOut()
            process.life.payOwed()
        }.withIndex()) {
            server = moment.second
            val next = moment.first.start()
            next.life.start()
            if (next.life.who() == Who.Damaged) next.life.signOut()
            next.life.payOwed()
            clean(moment.first, a, "moment $at")
            assertNotNull(next.signIn(b), "moment $at")
            assertEquals(emptyList<String>(), next.shown())
            assertEquals(0, server.live(a), "moment $at")
            // Nobody can say whose the token was, so the note waits for its person.
            assertNotNull(next.signIn(a, mayLeave = true), "moment $at")
            next.life.payOwed()
            assertFalse(server.isMixed, "moment $at")
            assertEquals(setOf(gone), server.forgotten[a.id]?.toSet(), "moment $at")
        }
    }

    /** Its file is as it was until everything that could be read is kept, and a start after a death there signs out again or ends the erase. */
    @Test fun aDamagedSessionIsNotTouchedBeforeAllOfItIsKept() = test {
        val phone = phone()
        val token = phone.start().run { lives(); custody.token(SecretItem.Session)!!.use { it.id } }
        val file = phone.messages.resolve("session.json")
        file.writeText("half of i")
        val moments = moments(phone) { it.life.signOut() }
        var kept = 0
        for ((at, moment) in moments.withIndex()) {
            server = moment.second
            val (there, _) = moment
            val isWhole = there.messages.resolve("session.json").let { it.exists() && it.readText() == "half of i" } && there.store.exists() && there.outside.list().orEmpty().isNotEmpty()
            val next = there.start()
            val isKept = next.notes.later(a.id)?.forgets == listOf(gone) && next.custody.token(SecretItem.SignOutToken(token))?.use { true } == true
            if (isKept) kept += 1
            assertTrue(isWhole || isKept, "moment $at")
            val isOwed = next.folder.facts().isEraseOwed == true
            next.life.start()
            assertEquals(if (isOwed || !isWhole) Who.Nobody else Who.Damaged, next.life.who(), "moment $at: neither one nor the other")
            if (next.life.who() == Who.Damaged) next.life.signOut()
            assertEquals(Who.Nobody, next.life.who(), "moment $at")
            clean(there, a, "moment $at")
        }
        assertTrue(kept in 2..<moments.size, "$kept of ${moments.size}")
    }

    /** No token can be read: the server cannot be told, so nothing waits for that. What was not sent goes with the next session. */
    @Test fun aDamagedSessionWithoutATokenOwesTheServerNothing() = test {
        val phone = phone()
        phone.start().lives()
        phone.messages.resolve("session.json").writeText("half of i")
        val _ = phone.root.resolve("Keys/session").delete()
        val process = phone.start()
        assertTrue(runCatching { process.life.signOut() }.isSuccess, "a person can leave it")
        assertEquals(Who.Nobody, process.life.who())
        assertEquals(listOf("later"), phone.owedFiles().map { it.substringBefore('-') })
        assertTrue(process.custody.items().none { it is SecretItem.SignOutToken })
        process.life.payOwed()
        phone.start().life.start()
        assertEquals(emptyList<String>(), server.asked)
        clean(phone, a, "signed out")
        val next = phone.start()
        val _ = next.signIn(a)
        next.life.payOwed()
        assertEquals(setOf(gone) to emptySet<String>(), server.forgotten[a.id]?.toSet() to phone.owedFiles())
    }

    /** The disk is full: whoever is told that it failed can try again, and has lost nothing. */
    @Test fun aSignOutOfADamagedSessionThatFailsSaysSo() = test {
        val phone = phone()
        phone.start().lives()
        phone.messages.resolve("session.json").writeText("half of i")
        val process = phone.start()
        suspend fun fails() {
            assertTrue(runCatching { process.life.signOut() }.exceptionOrNull() is IOException)
            assertEquals(Who.Damaged, process.life.who())
            assertTrue(phone.store.exists())
        }
        watchDisk { step, file -> if (file.startsWith(phone.root) && step == "Write") throw IOException("the disk") }
        fails()
        watchDisk(null)
        // All is kept, and then neither the mark can be written nor the session go.
        assertTrue(phone.messages.setWritable(false))
        fails()
        assertTrue(phone.messages.setWritable(true))
        process.life.signOut()
        process.life.payOwed()
        assertEquals(Who.Nobody, process.life.who())
        clean(phone, a, "signed out")
        assertNotNull(process.signIn(a))
        process.life.payOwed()
        assertEquals(setOf(gone), server.forgotten[a.id]?.toSet())
    }

    /** The session before was refused while this one is on already: the forget does not wait for a later sign-in. */
    @Test fun whatARefusedSessionLeftGoesWithTheOneThatIsOn() = test {
        val phone = phone()
        val process = phone.start()
        process.lives()
        server.known(process.custody.token(SecretItem.Session)!!.use { it.id }).hasDevice = false
        process.life.signOut()
        val _ = process.signIn(a)
        process.life.payOwed()
        assertEquals(setOf(gone) to emptySet<String>(), server.forgotten[a.id]?.toSet() to phone.owedFiles())
    }

    @Test fun aSessionThatTheServerEndedKeepsTheStoreForItsPerson() = test {
        for (reason in listOf(null, EndReason.Removed)) {
            anew()
            val phone = phone()
            val process = phone.start()
            process.lives()
            val token = process.custody.token(SecretItem.Session)!!.use { it.id }
            server.known(token).run { isOver = true; why = reason }
            process.life.ended(token, ProofWord.No, reason)
            assertTrue((process.life.who() as Who.Here).isOver)
            assertEquals(a.texts.toSet(), process.shown().toSet())
            val next = phone.start()
            next.life.start()
            assertEquals(0, next.custody.accountKeys(a.id).size, "the key of a scan, $reason")
            goesOn(phone.copy(temporary.resolve("then-${count++}")), server.copy(), Then.GoOn, "ended", isDeleted = true)
            val _ = next.signIn(a)
            assertFalse((next.life.who() as Who.Here).isOver)
            assertEquals(a.texts.toSet(), next.shown().toSet())
            next.life.signOut()
            next.life.payOwed()
            assertEquals(setOf(gone), server.forgotten[a.id]?.toSet())
        }
    }

    /** Signing out of a session that is over: its token takes nothing any more, so what was not sent waits for the next one. */
    @Test fun whatWasNotSentOutlivesASessionThatIsOver() = test {
        val phone = phone()
        val process = phone.start()
        process.lives()
        val token = process.custody.token(SecretItem.Session)!!.use { it.id }
        server.known(token).isOver = true
        process.life.ended(token, ProofWord.No, null)
        process.life.signOut()
        clean(phone, a, "signed out")
        process.life.payOwed()
        val _ = process.signIn(a)
        process.life.payOwed()
        assertEquals(setOf(gone), server.forgotten[a.id]?.toSet())
    }

    @Test fun anAccountDeletedElsewhereGoesFromHere() = test {
        for (isHeard in listOf(true, false)) {
            anew()
            val phone = phone()
            val process = phone.start()
            process.lives()
            process.custody.storeMade(a.id, AccountKey())
            val token = process.custody.token(SecretItem.Session)!!.use { it.id }
            server.delete(a)
            process.life.ended(token, ProofWord.No, EndReason.AccountDeleted.takeIf { isHeard })
            process.life.start()
            assertEquals(Who.Nobody, process.life.who())
            assertEquals(emptyList<SecretItem.Account>(), process.custody.accountKeys(a.id))
            clean(phone, a, "deleted elsewhere")
        }
    }

    /** A death between the session and its token: the token is found where it was kept, or the person signs in again. */
    @Test fun aSignInThatWasCutShortIsWholeOrIsNone() = test {
        val phone = phone()
        phone.start().lives()
        for ((at, moment) in moments(phone) { val _ = it.signIn(a) }.withIndex()) {
            server = moment.second
            val next = moment.first.start()
            next.life.start()
            val here = next.life.who() as Who.Here
            assertFalse(here.isOver, "moment $at")
            assertEquals(a.texts.toSet(), next.shown().toSet(), "moment $at")
            assertEquals(1, server.live(a), "moment $at")
            assertFalse(server.known(next.custody.token(SecretItem.Session)!!.use { it.id }).isOver, "moment $at")
        }
        val _ = phone.root.resolve("Keys/session").delete()
        phone.start().run {
            life.start()
            assertTrue((life.who() as Who.Here).isOver)
            assertNotNull(signIn(a))
            assertEquals(a.texts.toSet(), shown().toSet())
        }
    }

    // A failure in between, and what it must not lose

    private fun failing(phone: LifePhone, isMeant: (File) -> Boolean) = watchDisk { step, file -> if (step == "Write" && file.startsWith(phone.root) && isMeant(file)) throw IOException("the disk") }
    private suspend fun LifeProcess.tokenHere() = custody.token(SecretItem.Session)!!.use { it.id }

    /** A Sign Out that could not keep the token has not happened, also when the server ends the session after it. */
    @Test fun aSessionThatIsOverStaysUntilItsPersonLeaves() = test {
        anew()
        val phone = phone()
        val process = phone.start()
        process.lives()
        val token = process.tokenHere()
        failing(phone) { it.name.startsWith("sign-out-token") }
        assertTrue(runCatching { process.life.signOut() }.exceptionOrNull() is IOException)
        watchDisk(null)
        server.known(token).run { isOver = true; why = EndReason.Removed }
        process.life.ended(token, ProofWord.No, EndReason.Removed)
        server.isSilent = true
        repeat(3) {
            process.life.start()
            assertEquals(true, (process.life.who() as? Who.Here)?.isOver, "start $it")
        }
    }

    /** The session names a token that is nowhere, and the disk refuses to say so. */
    @Test fun aSessionWhoseTokenIsGoneHoldsNobodyBack() = test {
        anew()
        val phone = phone()
        val process = phone.start()
        process.lives()
        for (file in phone.root.resolve("Keys").listFiles().orEmpty()) if (!file.name.contains("account-key") && !file.name.contains("note-key")) assertTrue(file.delete())
        failing(phone) { it.name.startsWith("session.json") }
        assertNull(runCatching { process.life.signOut() }.exceptionOrNull())
        assertEquals(Who.Nobody, process.life.who())
    }

    /** Whoever deletes their account takes no token of another one along that nobody has asked about. */
    @Test fun aDeletionEndsTheSessionsOfOthersToo() = test {
        anew()
        for ((at, moment) in moments(phone()) { val _ = it.signIn(a) }.withIndex()) {
            server = moment.second
            val held = server.sessions.values.filter { it.isHeld }
            val process = moment.first.start()
            // The sign-in could not write down what is owed, and goes on.
            failing(moment.first) { it.name.startsWith("sign-out-token") }
            val isIn = runCatching { process.signIn(b, mayLeave = true) }.getOrNull() != null
            watchDisk(null)
            if (!isIn) assertNotNull(process.signIn(b, mayLeave = true), "moment $at")
            process.life.wantDeletion()
            assertEquals(DeletionAnswer.Deleted, process.sendDeletion(), "moment $at")
            repeat(2) { moment.first.start().life.start() }
            assertTrue(held.all { it.isOver }, "moment $at")
            assertEquals(emptySet<String>(), moment.first.owedFiles(), "moment $at")
        }
    }

    /** The session names a token that only the vault has. It is owed like any other, or nothing goes. */
    @Test fun aTokenThatNeverCameToItsPlaceIsStillEnded() = test {
        for (then in listOf(Then.SignOut, Then.Other)) for (wasHere in listOf(true, false)) {
            anew()
            val what = "$then, $wasHere"
            val phone = phone()
            val process = phone.start()
            if (wasHere) process.lives()
            var fails = 2
            watchDisk { step, file -> if (step == "Write" && file.path.endsWith("Keys/session.new") && fails-- > 0) throw IOException("the disk") }
            assertTrue(runCatching { process.signIn(a) }.exceptionOrNull() is IOException, what)
            server.look(phone)
            val new = (process.folder.facts().session as FolderFacts.Session.Here).token
            assertTrue(server.known(new).isHeld, what)
            server.isSilent = true
            if (then == Then.SignOut) {
                process.life.signOut()
                // On another copy the server answers at once: no start has to ask first what that token is.
                val (other, then) = phone.copy(temporary.resolve("then-${count++}")) to server.copy()
                other.start(then).life.payOwed()
                assertTrue(then.known(new).isOver, what)
            }
            assertNotNull(process.signIn(b, mayLeave = true), what)
            process.life.payOwed()
            server.isSilent = false
            process.life.start()
            assertTrue(server.known(new).isOver, "$what: the session that never came to its place is on")
            assertEquals(1, server.live(b), what)
            if (wasHere) assertEquals(setOf(gone) to setOf(kept), server.forgotten[a.id]?.toSet() to server.records[a.id]?.keys?.toSet(), what)
        }
    }

    /** It can be written nowhere: the person is told, and all is as it was. */
    @Test fun aTokenThatCannotBeKeptKeepsItsPersonHere() = test {
        for (then in listOf(Then.SignOut, Then.Other)) {
            anew()
            val phone = phone()
            val process = phone.start()
            process.lives()
            failing(phone) { it.name == "session.new" }
            assertTrue(runCatching { process.signIn(a) }.isFailure)
            failing(phone) { it.name == "session.new" || it.name.startsWith("sign-out-token") }
            assertTrue(runCatching { if (then == Then.SignOut) process.life.signOut() else process.signIn(b, mayLeave = true) }.exceptionOrNull() is IOException, "$then")
            assertEquals(a.id, (process.life.who() as Who.Here).account)
            assertEquals(a.texts.toSet(), process.shown().toSet())
            watchDisk(null)
            goesOn(phone, server, then, "$then")
        }
    }

    /** The erase fails after that: the person is signed out, and stays so. */
    @Test fun anEraseThatFailsAfterATokenWasKeptIsMadeGood() = test {
        val phone = phone()
        val process = phone.start()
        process.lives()
        // The session before is over, and its token is gone: the new one stands alone.
        server.known(process.tokenHere()).isOver = true
        val _ = phone.root.resolve("Keys/session").delete()
        failing(phone) { it.name == "session.new" }
        assertTrue(runCatching { process.signIn(a) }.isFailure)
        assertTrue(phone.messages.setWritable(false))
        val _ = runCatching { process.life.signOut() }
        assertEquals(Who.Nobody, process.life.who())
        assertEquals(Who.Nobody, phone.start().life.who())
        assertTrue(phone.messages.setWritable(true))
        watchDisk(null)
        server.look(phone)
        for (then in Then.entries) goesOn(phone.copy(temporary.resolve("then-${count++}")), server.copy(), then, "$then")
    }

    /** The copy in the vault is damaged, and the session's own token opens: it is written anew. */
    @Test fun aDamagedCopyOfATokenHoldsNobodyBack() = test {
        for (then in listOf(Then.SignOut, Then.Other)) {
            anew()
            val phone = phone()
            phone.start().run {
                lives()
                failing(phone) { it.name.startsWith("sign-out-token") }
                assertTrue(runCatching { life.signOut() }.exceptionOrNull() is IOException)
                watchDisk(null)
            }
            phone.root.resolve("Keys").listFiles()!!.single { it.name.startsWith("reset-ask") }.writeText("something else")
            // A file that does not open is lost only when a later start has found it so too.
            suspend fun LifeProcess.leave() = if (then == Then.SignOut) { life.signOut(); life.finishSignOut(); life.who() == Who.Nobody } else {
                runCatching { assertNotNull(signIn(b, mayLeave = true)) }.exceptionOrNull().also { if (it != null) assertTrue(it is NotNow && life.who() is Who.Here, "$it") } == null
            }
            val tries = (0..9).asSequence().takeWhile { !runBlocking { phone.start().leave() } }.count()
            assertTrue(tries in 1..2, "$then: $tries")
            clean(phone, a, "$then")
            phone.start().life.start()
            assertEquals(0, server.live(a), "$then")
            assertEquals(setOf(gone), server.forgotten[a.id]?.toSet(), "$then")
        }
    }

    /** The sign-out is decided and its erase has failed. Then the server says that the session is over. */
    @Test fun aLateEndOfTheSessionBringsNobodyBack() = test {
        for (reason in listOf(null, EndReason.Removed, EndReason.AccountDeleted)) {
            anew()
            val phone = phone()
            val process = phone.start()
            process.lives()
            val token = process.tokenHere()
            assertTrue(phone.messages.setWritable(false))
            val _ = runCatching { process.life.signOut() }
            assertEquals(Who.Nobody, process.life.who())
            assertTrue(phone.messages.setWritable(true))
            if (reason == EndReason.AccountDeleted) server.delete(a) else server.known(token).run { isOver = true; why = reason }
            process.life.ended(token, ProofWord.No, reason)
            assertEquals(Who.Nobody, process.life.who(), "$reason")
            assertEquals(Who.Nobody, phone.start().life.who(), "$reason")
            process.life.payOwed()
            val next = phone.start()
            next.life.start()
            assertEquals(Who.Nobody, next.life.who(), "$reason")
            clean(phone, a, "$reason")
        }
    }

    /** The person came back and somebody else took the place, all while nobody answered: the same request goes on being asked, with its own token. */
    @Test fun aSentDeletionKeepsItsToken() = test {
        val phone = phone()
        val process = phone.start()
        process.lives()
        process.life.wantDeletion()
        server.isSilent = true
        assertEquals(DeletionAnswer.Unknown, process.sendDeletion())
        assertNotNull(process.signIn(a))
        assertNotNull(process.signIn(b, mayLeave = true))
        phone.start().life.start()
        server.isSilent = false
        phone.start().life.start()
        assertEquals(setOf(a), server.deleted)
        assertEquals(1, server.live(b))
        assertEquals(emptySet<String>(), phone.owedFiles())
    }

    /** The server has ended the session meanwhile, and its token is a proof now: somebody else's sign-in clears those away, but not this one. */
    @Test fun aSentDeletionKeepsAProofToo() = test {
        val phone = phone()
        val process = phone.start()
        process.lives()
        process.life.wantDeletion()
        server.isSilent = true
        assertEquals(DeletionAnswer.Unknown, process.sendDeletion())
        val token = process.tokenHere()
        server.known(token).run { isOver = true; why = EndReason.Removed }
        process.life.ended(token, ProofWord.Proof(a.id, 1uL), EndReason.Removed)
        assertNotNull(process.signIn(b, mayLeave = true))
        phone.start().life.start()
        server.isSilent = false
        phone.start().life.start()
        assertTrue("delete" in server.asked)
        assertFalse("deletions.json" in phone.owedFiles())
        assertEquals(1, server.live(b))
    }

    /** Nobody can ask any more, and that is no answer. When the person is back and wants it again, it is the same request. */
    @Test fun aDeletionWhoseTokenIsGoneWasNotRefused() = test {
        val phone = phone()
        val process = phone.start()
        process.lives()
        process.life.wantDeletion()
        server.isSilent = true
        assertEquals(DeletionAnswer.Unknown, process.sendDeletion())
        val token = process.tokenHere()
        process.life.signOut()
        server.isSilent = false
        for (file in phone.root.resolve("Keys").listFiles()!!) if (token.hex in file.name) assertTrue(file.delete())
        process.life.payOwed()
        assertTrue(phone.owedFiles().contains("deletions.json"), "it was forgotten without an answer")
        val request = phone.start().notes.deletions().wishes.single().request
        val next = phone.start()
        assertNotNull(next.signIn(a))
        assertEquals(DeletionAnswer.Unknown, next.sendDeletion())
        // Whoever is back sees that the account is there, so nothing waits for ever.
        phone.copy(temporary.resolve("then-${count++}")).let { other ->
            other.start(server.copy()).life.payOwed()
            assertEquals(emptySet<String>(), other.owedFiles())
        }
        next.life.wantDeletion()
        assertEquals(DeletionAnswer.Deleted, next.sendDeletion())
        assertEquals(setOf(request), server.requests[a.id])
        assertEquals(emptySet<String>(), phone.owedFiles())
    }

    /** A sign-in that a death cuts short has left its token in the vault. Somebody else signs in before anybody could ask about it. */
    @Test fun aSignInThatWasCutShortIsEndedWhoeverComesNext() = test {
        for (isAgain in listOf(true, false)) {
            anew()
            val phone = phone()
            if (isAgain) phone.start().lives()
            for ((at, moment) in moments(phone) { val _ = it.signIn(a) }.withIndex()) {
                server = moment.second
                val held = server.sessions.values.filter { it.isHeld }
                server.isSilent = true
                val process = moment.first.start()
                assertNotNull(process.signIn(b, mayLeave = true), "moment $at")
                process.life.payOwed()
                server.isSilent = false
                moment.first.start().life.start()
                assertTrue(held.all { it.isOver }, "moment $at")
                assertEquals(1, server.live(b), "moment $at")
            }
        }
    }

    /** The first is called off while the second asks for the same session. */
    @Test fun whoeverIsCalledOffFreesOnlyWhatItHolds() = test {
        val process = phone().start()
        for (person in listOf(a, b)) { assertNotNull(process.signIn(person)); server.isSilent = true; process.life.signOut() }
        var asked = 0
        val arrived = List(4) { CompletableDeferred<Unit>() }
        server.before = { what -> if (what == "sign out") { asked += 1; if (asked <= 4) { val _ = arrived[asked - 1].complete(Unit) }; if (asked == 2 || asked == 3) awaitCancellation() } }
        val first = launch(Dispatchers.Default) { process.life.payOwed() }
        arrived[1].await()
        val second = launch(Dispatchers.Default) { process.life.payOwed() }
        arrived[2].await()
        first.cancelAndJoin()
        process.life.payOwed()
        assertFalse(server.isAskedTwiceAtOnce)
        second.cancelAndJoin()
        server.before = {}
        server.isSilent = false
        process.life.payOwed()
        assertEquals(0 to 0, server.live(a) to server.live(b))
    }

    /** The vault has the same token. Without that one too the server cannot be told, and what was not sent waits for the next session. */
    @Test fun aNoteOutlivesTheFileOfItsToken() = test {
        for (isInVault in listOf(true, false)) {
            anew()
            val phone = phone()
            server.isSilent = true
            phone.start().run { lives(); life.signOut() }
            for (file in phone.root.resolve("Keys").listFiles()!!) if (file.name.startsWith("sign-out-token") || !isInVault && file.name.startsWith("reset-")) assertTrue(file.delete())
            server.isSilent = false
            val process = phone.start()
            process.life.payOwed()
            if (isInVault) assertEquals(0, server.live(a)) else {
                assertEquals(listOf("later"), phone.owedFiles().map { it.substringBefore('-') })
                assertNotNull(process.signIn(a))
                process.life.payOwed()
            }
            assertEquals(setOf(gone) to setOf(kept), server.forgotten[a.id]?.toSet() to server.records[a.id]?.keys?.toSet(), "$isInVault")
            assertEquals(emptySet<String>() to 0, phone.owedFiles() to phone.noteKeys())
        }
    }

    /** An older Plain cannot read it. It destroys neither the note nor its key, nor ends the session it is to go with. */
    @Test fun aNoteOfALaterVersionWaits() = test {
        for (kind in listOf("signout-", "later-")) {
            anew()
            val phone = phone()
            server.isSilent = true
            phone.start().run {
                lives()
                if (kind == "later-") { server.isSilent = false; server.known(tokenHere()).hasDevice = false }
                life.signOut()
                life.payOwed()
            }
            val file = phone.owed.listFiles()!!.single { it.name.startsWith(kind) }
            val whole = file.readBytes()
            file.writeBytes(whole.clone().also { it[0] = 2 })
            server.isSilent = false
            repeat(4) { phone.start().life.start() }
            assertEquals(1, phone.noteKeys(), kind)
            assertEquals(2, file.readBytes()[0], kind)
            if (kind == "signout-") assertEquals(1, server.live(a), "the only session that could send it")
            // Nobody is held back by it, the same person neither.
            val process = phone.start()
            assertNotNull(process.signIn(b))
            assertNotNull(process.signIn(a, mayLeave = true))
            process.folder.store("forget", ID16.random(), a.text("deleted message"))
            process.life.signOut()
            process.life.payOwed()
            assertEquals(Who.Nobody, process.life.who())
            assertTrue(file.exists(), kind)
            file.writeBytes(whole)
            phone.start().run { life.start(); assertNotNull(signIn(a)); life.payOwed() }
            assertTrue(gone in server.forgotten[a.id].orEmpty(), kind)
            assertEquals(emptySet<String>() to 0, phone.owedFiles() to phone.noteKeys(), kind)
        }
    }

    /** The later version was cut short in a Sign Out of the very session that is on. */
    @Test fun aSignOutBesideANoteOfALaterVersion() = test {
        val phone = phone()
        val process = phone.start()
        process.lives()
        val token = process.tokenHere()
        process.notes.keep(token, OwedNote(a.id, forgets = listOf(ID16.random())))
        val file = phone.owed.listFiles()!!.single { it.name.startsWith("signout-") }
        file.writeBytes(file.readBytes().also { it[0] = 2 })
        val whole = file.readBytes()
        assertNull(runCatching { process.life.signOut() }.exceptionOrNull())
        assertEquals(Who.Nobody, process.life.who())
        assertTrue(whole.contentEquals(file.readBytes()))
        assertEquals(listOf(gone), process.notes.later(a.id)?.forgets)
    }

    /** A new damage is found by three starts of its own, after one that was mended and after one that healed. */
    @Test fun eachDamageOfTheListIsCountedAnew() = test {
        for (heals in listOf(true, false)) {
            val phone = phone()
            val list = phone.owed.resolve("deletions.json")
            phone.start().notes.write(Deletions(wishes = listOf(b, a).map { DeletionWish(it.id, ID16.random(), ID16.random(), isSent = true) }))
            val whole = list.readText()
            list.writeText(whole.dropLast(20))
            repeat(2) { assertTrue(runCatching { phone.start().notes.deletions() }.exceptionOrNull() is NotNow) }
            if (heals) list.writeText(whole)
            assertEquals(if (heals) 2 else 1, phone.start().notes.deletions().wishes.size)
            list.writeText(list.readText().dropLast(20))
            repeat(2) { assertTrue(runCatching { phone.start().notes.deletions() }.exceptionOrNull() is NotNow, "start $it, $heals") }
        }
    }

    // The gate

    /** The server says nothing for good. Whoever signs in, signs out or asks who is there does not wait for it, nor for Block Store. */
    @Test fun nobodyWaitsForTheServerInTheGate() = test {
        val phone = phone()
        val process = phone.start()
        process.lives()
        process.life.signOut()
        val isAsked = CompletableDeferred<Unit>()
        server.before = { val _ = isAsked.complete(Unit); awaitCancellation() }
        phone.backup.before = { awaitCancellation() }
        val pays = launch(Dispatchers.Default) { process.life.payOwed() }
        isAsked.await()
        assertNotNull(process.signIn(b))
        assertEquals(b.id, (process.life.who() as Who.Here).account)
        process.life.signOut()
        assertEquals(Who.Nobody, process.life.who())
        pays.cancelAndJoin()
        // Whoever was cancelled holds nothing back.
        server.before = {}
        phone.backup.before = {}
        process.life.payOwed()
        assertEquals(0 to 0, server.live(a) to server.live(b))
    }

    /** Two at once: each is whole. */
    @Test fun aSignOutAndASignInAtOnceLeaveOneOfTheTwo() = test {
        repeat(20) {
            val phone = phone()
            anew()
            val process = phone.start()
            process.lives()
            val out = async(Dispatchers.Default) { runCatching { process.life.signOut() } }
            val into = async(Dispatchers.Default) { runCatching { process.signIn(b, mayLeave = true) } }
            val _ = out.await()
            val _ = into.await()
            process.life.payOwed()
            clean(phone, a, "round $it")
            val who = process.life.who()
            assertEquals(if (who is Who.Here) 1 else 0, server.live(b), "$who")
            assertEquals(0, server.live(a))
        }
    }

    @Test fun aStartFreshIsSentWithEveryTokenThatMayProveIt() = test {
        val process = phone().start()
        val tokens = List(3) { server.open(a) }
        for (token in tokens) {
            val _ = process.life.signIn(process.life.begins(), a.signedIn, token)
            val id = token.read { ResetProofs.tokenID(it)!! }
            if (token !== tokens.last()) process.life.ended(id, if (token === tokens.first()) ProofWord.Proof(a.id, 5uL) else ProofWord.CannotSay, null)
        }
        val sent = process.life.startFreshTokens()
        assertEquals(tokens.take(2).map { token -> token.read { it.toList() } }, sent.map { token -> token.read { it.toList() } })
        (sent + tokens).forEach(Secret::close)
    }

    /** While the server says of none of them what it was, there is no choosing among more than it takes. */
    @Test fun aStartFreshWithMoreTokensThanTheServerTakesWaits() = test {
        val process = phone().start()
        server.isSilent = true
        repeat(FixedChoices.messagesResetProofSendLimit + 2) {
            server.open(a).use { token ->
                val _ = process.life.signIn(process.life.begins(), a.signedIn, token)
                process.life.ended(token.read { ResetProofs.tokenID(it)!! }, ProofWord.CannotSay, null)
            }
        }
        val _ = process.signIn(a)
        assertTrue(runCatching { process.life.startFreshTokens() }.exceptionOrNull() is IOException)
    }

    /** Its file is there under its name, and does not open: whoever is about to destroy the other copy has to stop. */
    @Test fun aTokenCountsAsKeptOnlyWhenItOpens() = test {
        val phone = phone()
        val vault = TokenVault(phone.start().custody) { 1uL }
        server.open(a).use { secret ->
            val token = HeldToken(secret.read(Secret::copyOf))
            vault.record(token, ResetProofs.Event.Found(ProofHolder(a.id)))
            vault.ensureHeld(token.id)
            phone.root.resolve("Keys").listFiles()!!.single { token.id.hex in it.name }.writeText("something else")
            assertTrue(runCatching { vault.ensureHeld(token.id) }.exceptionOrNull() is IOException)
            token.close()
        }
    }

    /** A start that finds a session still on asks for what is owed twice, and the second look must not lose the first one's token. */
    @Test fun aSignOutThatIsAskedTwiceInOneStartLeavesNoTokenInMemory() = test {
        val phone = phone()
        val process = phone.start()
        assertNotNull(process.signIn(a))
        process.life.signOut()
        server.open(b).use { token -> TokenVault(process.custody) { phone.now }.record(HeldToken(token), ResetProofs.Event.Found(ProofHolder(b.id))) }
        phone.keys.opened.clear()
        var asked = 0
        server.before = { if (it == "sign out") { asked += 1; throw IOException("no answer") } }
        phone.start().life.start()
        server.before = {}
        assertTrue(asked > 2, "asked $asked times")
        assertTrue(phone.keys.opened.isNotEmpty() && phone.keys.opened.toList().all { secret -> secret.all { it == 0.toByte() } })
    }

    @Test fun nothingOfItPrintsWhoseItIs() {
        val said = listOf(
            OwedSignOut(a.id, true), DeletionWish(a.id, a.id, a.id, true), Deletions(), OwedNote(a.id), Who.Damaged, FolderFacts(Session(), null, null), Session(), SecretItem.NoteKey(a.id),
        ).joinToString(" ")
        assertFalse(a.id.uuidString in said || a.id.hex in said, said)
    }

    private fun Session() = FolderFacts.Session.Here(a.id, a.id)
}
