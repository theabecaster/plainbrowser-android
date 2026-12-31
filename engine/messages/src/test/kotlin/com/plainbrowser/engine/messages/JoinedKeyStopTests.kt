package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.NoFolderFlush
import com.plainbrowser.core.messagescore.AccountKey
import com.plainbrowser.core.messagescore.EndReason
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.ProofWord
import com.plainbrowser.core.storage.KeyRefusal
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

/** The key that a scan brought serves no more from the first refusal of its session on, whatever the disk or the Keystore says (`revokeJoinedKey` of the iPhone). */
@ExtendWith(NoFolderFlush::class)
class JoinedKeyStopTests {
    @TempDir lateinit var temporary: File
    private var count = 0
    private val a = Person("Ann", 1)
    private val server = LifeServer()
    private val kept = a.record()

    @AfterEach fun nobodyWatches() = watchDisk(null)
    private fun LifePhone.start() = LifeProcess(this, server)
    private suspend fun LifeProcess.session() = custody.token(SecretItem.Session)!!.use { it.id }
    private suspend fun LifeProcess.stored() = real.folder.run { stored(signedIn()!!) }
    private suspend fun LifeProcess.isSealed() = folder.take()!!.records.isNotEmpty()
    private fun LifePhone.joined() = root.resolve("Keys").list().orEmpty().mapNotNull(SecretItem::named).count { it is SecretItem.Account && it.origin == Origin.Joined }
    private fun LifePhone.debts() = root.resolve("Keys").list().orEmpty().mapNotNull(SecretItem::named).count { it is SecretItem.OwedJoinedRemoval }

    private suspend fun joined(): LifeProcess {
        val process = LifePhone(temporary.resolve("phone-${count++}").also { it.mkdirs() }, isReal = true).start()
        process.scan(a, process.signIn(a)!!)
        process.folder.store("record", kept, a.text("record"))
        process.folder.store("forget", ID16.random(), a.text("deleted message"))
        assertTrue(process.isSealed())
        return process
    }

    private fun refusing(isMeant: (String, File) -> Boolean) = watchDisk { step, file -> if (step == "Write" && isMeant(step, file)) throw IOException("the disk") }

    @Test fun aRefusalStopsTheKeyAndNothingElse() = runBlocking {
        val process = joined()
        val shown = process.shown()
        process.life.stopJoinedKey(process.session())
        for (one in listOf(process, process.phone.start())) {
            assertFalse(one.isSealed())
            assertEquals(null to a.key.publicKey.hex, one.stored().run { joinCheckpoint to joinRevoked })
            assertFalse((one.life.who() as Who.Here).isOver)
            assertEquals(shown, one.shown())
        }
        assertEquals(0 to 1, process.phone.joined() to process.phone.debts())
        assertEquals(1, server.live(a))
    }

    @Test fun aRefusalOfATokenOfBeforeStopsNothing() = runBlocking {
        val process = joined()
        val old = process.session()
        process.scan(a, process.signIn(a)!!)
        for (token in listOf(old, ID16.random())) process.life.stopJoinedKey(token)
        assertTrue(process.isSealed())
        assertEquals(1 to 0, process.phone.joined() to process.phone.debts())
    }

    /** Each word of the disk that does not come. */
    @Test fun theKeyStopsWhateverTheDiskRefuses() = runBlocking {
        for (refused in listOf("the session", "the record", "all")) {
            val process = joined()
            refusing { _, file -> refused == "all" || file.name.startsWith(if (refused == "the session") "session.json" else "owed-joined-removal") }
            process.life.stopJoinedKey(process.session())
            watchDisk(null)
            assertFalse(process.isSealed(), refused)
            assertFalse(process.phone.copy(temporary.resolve("died-${count++}")).start().isSealed(), "$refused, after a death")
            process.life.payOwed()
            assertEquals(null to a.key.publicKey.hex, process.stored().run { joinCheckpoint to joinRevoked }, refused)
            assertEquals(0 to 1, process.phone.joined() to process.phone.debts(), refused)
        }
    }

    /** The key stays on the phone, and serves no more all the same. */
    /** Neither the disk nor the Keystore takes anything: this process knows it all the same. */
    @Test fun theKeyStopsWhenNothingCanBeWritten() = runBlocking {
        val process = joined()
        val folders = listOf(process.phone.messages, process.phone.root.resolve("Keys"))
        folders.forEach { assertTrue(it.setWritable(false)) }
        process.life.stopJoinedKey(process.session())
        assertEquals(1, process.phone.joined())
        assertFalse(process.isSealed())
        folders.forEach { assertTrue(it.setWritable(true)) }
        assertFalse(process.isSealed())
        process.life.payOwed()
        assertEquals(0, process.phone.joined())
    }

    @Test fun theKeyStopsWhileItCannotGo() = runBlocking {
        val process = joined()
        val token = process.session()
        process.phone.keys.isDown = true
        process.life.stopJoinedKey(token)
        process.phone.keys.isDown = false
        assertEquals(1, process.phone.joined())
        assertFalse(process.isSealed())
        assertFalse(process.phone.copy(temporary.resolve("died-${count++}")).start().isSealed())
        process.life.payOwed()
        assertEquals(0 to 1, process.phone.joined() to process.phone.debts())
    }

    /** The process dies before the key could go. The next start takes it away, whether the session is on or over. */
    @Test fun aKeyThatWasLeftGoesAtTheNextStart() = listOf(false, true).forEach { isOver ->
        runBlocking {
            val process = joined()
            val token = process.session()
            process.phone.keys.before = { throw KeyRefusal(KeyRefusal.Reason.NotNow) }
            if (isOver) try { process.life.ended(token, ProofWord.CannotSay, EndReason.Removed) } catch (_: IOException) { /* It is owed. */ } else process.life.stopJoinedKey(token)
            process.phone.keys.before = {}
            assertEquals(1, process.phone.joined(), "over $isOver")
            val next = process.phone.start()
            next.life.start()
            assertEquals(0, process.phone.joined(), "over $isOver")
            assertEquals(isOver, (next.life.who() as Who.Here).isOver)
        }
    }

    @Test fun anyEndOfTheSessionStopsIt() = runBlocking {
        val process = joined()
        process.life.ended(process.session(), ProofWord.CannotSay, null)
        assertTrue((process.life.who() as Who.Here).isOver)
        assertEquals(0, process.phone.joined())
        assertEquals(a.key.publicKey.hex, process.stored().joinRevoked)
        val _ = process.signIn(a)
        assertFalse(process.isSealed())
    }

    @Test fun onlyANewScanBringsItBack() = runBlocking {
        val process = joined()
        val lease = (process.life.who() as Who.Here).lease
        process.life.stopJoinedKey(process.session())
        // The key alone is not enough.
        process.custody.storeJoined(a.id, a.key, lease)
        assertFalse(process.isSealed())
        process.scan(a, lease)
        for (one in listOf(process, process.phone.start())) {
            assertTrue(one.isSealed())
            assertEquals(a.key.publicKey.hex to null, one.stored().run { joinCheckpoint?.key to joinRevoked })
        }
    }

    @Test fun aKeyThatWasMadeHereGoesOn() = runBlocking {
        val process = joined()
        process.custody.storeMade(a.id, a.key)
        process.life.stopJoinedKey(process.session())
        assertTrue(process.isSealed())
    }

    /** A key whose list is of another scan is an orphan. */
    @Test fun aKeyWithoutItsListDoesNotServe() = runBlocking {
        val process = joined()
        process.folder.checkpoint(AccountKey())
        assertFalse(process.isSealed())
    }
}
