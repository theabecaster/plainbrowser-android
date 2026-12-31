package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.NoFolderFlush
import com.plainbrowser.core.messagescore.EndReason
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.ProofWord
import com.plainbrowser.engine.messages.AccountLife.Who
import com.plainbrowser.engine.messages.SecretItem.Origin
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.io.TempDir

/** One look at who is signed in fails, and the next one does not. That is never "it is somebody else's", and never "nobody". */
@ExtendWith(NoFolderFlush::class)
class UnreadableSessionTests {
    @TempDir lateinit var temporary: File
    private var count = 0
    private val ann = Person("Ann", 1)
    private val ben = Person("Ben", 2)
    private val server = LifeServer()
    private val kept = ann.record()

    @AfterEach fun allIsReadable() = temporary.walk().forEach { val _ = it.setReadable(true) }

    private fun LifePhone.start() = LifeProcess(this, server)
    private suspend fun LifeProcess.session() = custody.token(SecretItem.Session)!!.use { it.id }
    private suspend fun LifeProcess.isSealed() = folder.take()!!.records.isNotEmpty()
    private fun LifePhone.joined() = root.resolve("Keys").list().orEmpty().mapNotNull(SecretItem::named).count { it is SecretItem.Account && it.origin == Origin.Joined }

    private suspend fun lives(): LifeProcess = LifePhone(temporary.resolve("phone-${count++}").also { it.mkdirs() }, isReal = true).start().also { process ->
        process.scan(ann, process.signIn(ann)!!)
        process.folder.store("record", kept, ann.text("record"))
        process.folder.store("forget", ID16.random(), ann.text("deleted message"))
    }

    /** [work] with each single look failing, one after the other, on a phone of its own each time. */
    private suspend fun eachLook(least: Int, make: suspend () -> LifeProcess, work: suspend LifeProcess.(String) -> Unit) {
        var at = 0
        while (true) {
            val process = make()
            val looks = process.real.missesLook(at)
            process.work("look $at fails")
            if (looks() <= at) break
            at++
        }
        assertTrue(at >= least, "$at looks")
    }

    /** She has left, and that waits. Her own sign-in may not take the place of the session that was to go. */
    @Test fun noSignInPassesARememberedSignOut() = runBlocking {
        suspend fun leaving(): LifeProcess {
            val process = lives()
            process.phone.owed.mkdirs()
            val list = process.phone.owed.resolve("signouts.json").apply { writeText("[]"); assertTrue(setReadable(false)) }
            process.life.signOut()
            assertEquals(Who.Leaving, process.life.who())
            assertTrue(list.setReadable(true)); assertTrue(list.delete())
            return process
        }
        eachLook(1, ::leaving) { what ->
            val old = session()
            assertTrue(runCatching { signIn(ann) }.exceptionOrNull() is IOException, what)
            assertEquals(old, session(), what)
            real.looks = { it }
            assertEquals(Who.Leaving, life.who(), what)
            life.finishSignOut()
            assertEquals(Who.Nobody, life.who(), what)
        }
    }

    /** The key serves no more from the refusal on, though nobody can tell whose session it was. */
    @Test fun aRefusalStopsTheKeyBeforeAnybodyCanTellWhoseItIs() = runBlocking {
        val process = lives()
        val file = process.phone.messages.resolve(StoreFolder.SESSION)
        val token = process.session()
        assertTrue(file.setReadable(false))
        process.life.stopJoinedKey(token)
        assertTrue(file.setReadable(true))
        assertFalse(process.isSealed())
        assertEquals(1, process.phone.joined())
        process.life.payOwed()
        assertFalse(process.isSealed())
        assertEquals(0, process.phone.joined())
        assertEquals(ann.key.publicKey.hex, process.real.folder.run { stored(signedIn()!!) }.joinRevoked)
    }

    /** That of a token of before: the key of the scan since then serves on. */
    @Test fun aRefusalOfATokenOfBeforeStopsNothingThoughALookFails() = runBlocking {
        val process = lives()
        val old = process.session()
        process.scan(ann, process.signIn(ann)!!)
        val _ = process.real.missesLook(0)
        process.life.stopJoinedKey(old)
        process.real.looks = { it }
        process.life.payOwed()
        assertTrue(process.isSealed())
        assertEquals(1, process.phone.joined())
    }

    /** Whoever brings the server's word hears that it was not taken, and brings it again. */
    @Test fun theServersWordIsNotLost() = runBlocking {
        for (reason in listOf(EndReason.Removed, EndReason.AccountDeleted)) eachLook(1, ::lives) { what ->
            val token = session()
            val isTaken = runCatching { life.ended(token, ProofWord.CannotSay, reason) }.onFailure { assertTrue(it is IOException, "$it") }.isSuccess
            real.looks = { it }
            val who = life.who()
            if (isTaken) assertTrue(if (reason == EndReason.Removed) (who as Who.Here).isOver else who == Who.Nobody, "$reason, $what")
            else {
                life.ended(token, ProofWord.CannotSay, reason)
                assertTrue(if (reason == EndReason.Removed) (life.who() as Who.Here).isOver else life.who() == Who.Nobody, "$reason, $what, again")
            }
        }
    }

    /** Ann's account is deleted while Ben is signed in: what is his stays, whatever cannot be read. */
    @Test fun aDeletionOfSomebodyElseTakesNothingOfWhoeverIsHere() = runBlocking {
        suspend fun bensPhone(): LifeProcess {
            val process = lives()
            process.life.wantDeletion()
            server.losesAnswers = true
            assertEquals(DeletionAnswer.Unknown, process.sendDeletion())
            server.losesAnswers = false
            server.isSilent = true
            process.life.signOut()
            // The token of his session before waits in the vault.
            repeat(2) { process.signIn(ben)!! }
            process.folder.store("chat", null, ben.text("message"))
            server.isSilent = false
            return process
        }
        eachLook(4, ::bensPhone) { what ->
            val token = session()
            life.payOwed()
            real.looks = { it }
            assertTrue(custody.items().any { it is SecretItem.ResetProof && it.account == ben.id }, "$what: his token is in the vault no more")
            life.start()
            assertEquals(ben.id, (life.who() as Who.Here).account, what)
            assertEquals(token, session(), what)
            assertTrue(notes.deletions().run { debts.isEmpty() && wishes.isEmpty() }, what)
        }
    }
}
