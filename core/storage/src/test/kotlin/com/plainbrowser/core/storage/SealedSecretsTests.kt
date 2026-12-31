package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.DiskStep
import com.plainbrowser.core.browsercore.diskWatch
import com.plainbrowser.core.storage.KeyRefusal.Reason
import com.plainbrowser.core.storage.SecretClass.Account
import com.plainbrowser.core.storage.SecretClass.Device
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** The files of the secrets, on a phone whose Keystore and disk do what they can do to them (docs/plan/05, 2.3). */
class SealedSecretsTests {
    @TempDir lateinit var temporary: File

    private inner class SecretPhone(val folder: File, val keys: StandInKeys = StandInKeys()) {
        val files get() = folder.resolve("Keys")
        fun names() = files.list().orEmpty().toSet()
        fun counted() = folder.resolve("key-loss").takeIf { it.exists() }?.readText().orEmpty()

        /** A new process. */
        fun start() = SealedSecrets("plain.messages", keys, KeyLosses { folder }) { files }

        fun copy(to: File): SecretPhone {
            folder.copyRecursively(to)
            return SecretPhone(to, StandInKeys().also { it.there += keys.there; it.whileLocked += keys.whileLocked })
        }

        /** The phone as a death after each step on the disk leaves it, and as [work] leaves it. */
        fun moments(work: suspend (SealedSecrets) -> Unit): List<SecretPhone> {
            val moments = ArrayList<SecretPhone>()
            fun moment() { moments += copy(temporary.resolve("moment-${count++}")) }
            diskWatch = { _, _ -> moment() }
            try { runBlocking { work(start()) } } finally { diskWatch = null }
            moment()
            return moments
        }
    }

    private var count = 0
    private val phone by lazy { SecretPhone(temporary.resolve("phone").also { it.mkdirs() }) }

    @AfterEach fun nobodyWatches() { diskWatch = null }

    /** JUnit runs only what returns nothing. */
    private fun test(work: suspend () -> Unit) = runBlocking { work() }

    private fun secret(value: Int) = ByteArray(32) { value.toByte() }
    private fun SecretRead<ByteArray>.said(): Any = if (this is SecretRead.Present) value.first().toInt() else this

    private suspend fun SealedSecrets.device(isExpected: Boolean = true) = read("device-key", Device, isExpected).said()
    private suspend fun SealedSecrets.account(name: String = "account-key.a", isExpected: Boolean = true) = read(name, Account, isExpected).said()
    private suspend fun fails(work: suspend () -> Unit) {
        val error = runCatching { work() }.exceptionOrNull()
        assertTrue(error is SecretsUnavailable, "$error")
        assertTrue(error!!.message == null && error.cause == null, "its text may name an account")
    }

    @Test fun aSecretComesBackAtTheNextStartAndItsFileDoesNotShowIt() = test {
        assertEquals(SecretRead.Absent, phone.start().device(isExpected = false))
        phone.start().write("device-key", Device, secret(7))
        assertEquals(7, phone.start().device())
        val bytes = phone.files.resolve("device-key").readBytes()
        assertEquals("PLSK", bytes.copyOf(4).decodeToString())
        assertFalse(bytes.toList().windowed(8).any { it == List(8) { 7.toByte() } })
        assertEquals(setOf("plain.messages.device.1"), phone.keys.there.keys)
        assertEquals("Present", phone.start().read("device-key", Device, true).toString())
        assertEquals(SecretRead.Absent, phone.start().account(isExpected = false), "the key of a class says nothing about one secret")
    }

    @Test fun onALockedPhoneTheDevicesOpenAndTheAccountsDoNot() = test {
        val process = phone.start()
        process.write("device-key", Device, secret(1))
        process.write("account-key.a", Account, secret(2))
        assertEquals(2, process.account(), "it was opened once")
        phone.keys.isPhoneUnlocked = false
        for (one in listOf(process, phone.start(), phone.start())) {
            assertEquals(1, one.device())
            assertEquals(SecretRead.Unavailable, one.account())
            assertEquals(SecretRead.Unavailable, one.account("account-key.b"), "nor is one said to be lost")
            fails { one.write("account-key.b", Account, secret(3)) }
        }
        phone.start().write("session", Device, secret(4))
        assertEquals("", phone.counted())
        phone.keys.isPhoneUnlocked = true
        assertEquals(2, phone.start().account())
        assertEquals(setOf("device-key", "account-key.a", "session"), phone.start().names())
    }

    /** The folder looks empty then, and nobody may take that for a phone without keys. */
    @Test fun beforeTheFirstUnlockNothingIsSaidOfAnything() = test {
        phone.start().write("device-key", Device, secret(1))
        assertTrue(phone.files.renameTo(phone.folder.resolve("not to be seen")))
        phone.keys.wasPhoneUnlocked = false
        repeat(3) {
            val process = phone.start()
            assertEquals(SecretRead.Unavailable, process.device())
            assertEquals(SecretRead.Unavailable, process.device(isExpected = false))
            assertEquals(SecretRead.Unavailable, process.account(isExpected = false))
            fails { val _ = process.names() }
            fails { process.write("device-key", Device, secret(2)) }
            fails { process.delete(listOf("device-key")) }
            fails { process.tidy() }
        }
        assertEquals("", phone.counted())
        assertTrue(phone.folder.resolve("not to be seen").renameTo(phone.files))
        phone.keys.wasPhoneUnlocked = true
        assertEquals(1, phone.start().device())
    }

    @Test fun aKeyThatIsGoneIsLostAtTheSecondStartAndItsFileStays() = test {
        phone.start().write("device-key", Device, secret(1))
        val file = phone.files.resolve("device-key").readBytes()
        phone.keys.there.clear()
        val first = phone.start()
        repeat(3) { assertEquals(SecretRead.Unavailable, first.device(), "one start is one sighting") }
        assertEquals(setOf("device-key"), phone.names())
        fails { first.write("device-key", Device, secret(2)) }
        repeat(2) { assertEquals(SecretRead.Lost, phone.start().device()) }
        assertEquals(setOf("device-key.lost1"), phone.names())
        assertArrayEquals(file, phone.files.resolve("device-key.lost1").readBytes())
        assertEquals(emptySet<String>(), phone.keys.there.keys, "nothing was made")
        val process = phone.start()
        process.write("device-key", Device, secret(2))
        assertEquals(setOf("plain.messages.device.2"), phone.keys.there.keys, "never a new key by the name of an old one")
        assertEquals(2, phone.start().device())
        assertEquals(setOf("device-key", "device-key.lost1"), phone.names())
        process.dropLost { it != "device-key" }
        assertEquals(setOf("device-key", "device-key.lost1"), phone.names())
        process.dropLost { it == "device-key" }
        assertEquals(setOf("device-key"), phone.names())
        assertEquals(2, phone.start().device())
    }

    @Test fun aFileThatIsExpectedAndIsNotThereIsLostAtTheSecondStart() = test {
        phone.start().write("session", Device, secret(1))
        assertEquals(SecretRead.Absent, phone.start().device(isExpected = false))
        repeat(2) { assertEquals(SecretRead.Absent, phone.start().device(isExpected = false)) }
        val first = phone.start()
        repeat(2) { assertEquals(SecretRead.Unavailable, first.device()) }
        val second = phone.start()
        repeat(2) { assertEquals(SecretRead.Lost, second.device()) }
        second.write("device-key", Device, secret(5))
        assertEquals("", phone.counted())
        assertEquals(5, phone.start().device())
    }

    @Test fun whatOpensAgainWasNeverLost() = test {
        phone.start().write("account-key.a", Account, secret(1))
        val keys = HashMap(phone.keys.there)
        phone.keys.there.clear()
        assertEquals(SecretRead.Unavailable, phone.start().account())
        phone.keys.there += keys
        assertEquals(1, phone.start().account())
        assertEquals("", phone.counted())
        phone.keys.there.clear()
        assertEquals(SecretRead.Unavailable, phone.start().account(), "it counts from the start again")
        assertEquals(SecretRead.Lost, phone.start().account())
        // Also after its file was put aside.
        phone.keys.there += keys
        assertEquals(SecretRead.Absent, phone.start().account(isExpected = false))
        assertEquals(1, phone.start().account())
        assertEquals(setOf("account-key.a"), phone.names())
    }

    /** What was seen before the good read says nothing any more, also when the disk had no room to write that down. */
    @Test fun aGoodReadOnAFullDiskStillEndsWhatWasSeenBefore() = test {
        phone.start().write("device-key", Device, secret(1))
        phone.start().write("session", Device, secret(2))
        for (canDelete in listOf(true, false)) {
            phone.keys.refusals["plain.messages.device.1"] = Reason.Gone
            phone.start().run {
                assertEquals(SecretRead.Unavailable, device())
                assertEquals(SecretRead.Unavailable, read("session", Device, true).said())
            }
            phone.keys.refusals.clear()
            val process = phone.start()
            diskWatch = { step, file -> if (file.name == "key-loss.new" || !canDelete && step != DiskStep.SyncFolder && file.name == "key-loss") throw IOException("full") }
            if (!canDelete) assertTrue(phone.folder.resolve("key-loss").let { it.renameTo(phone.folder.resolve("kept")) && it.resolve("x").mkdirs() })
            assertEquals(1, process.device())
            if (!canDelete) assertTrue(phone.folder.resolve("key-loss").let { it.deleteRecursively() && phone.folder.resolve("kept").renameTo(it) })
            diskWatch = null
            phone.keys.refusals["plain.messages.device.1"] = Reason.Gone
            // The note could go in place of being rewritten; and if not even that, this start remembers it.
            assertEquals(SecretRead.Unavailable, (if (canDelete) phone.start() else process).device(), "$canDelete")
            phone.keys.refusals.clear()
            assertEquals(1, phone.start().device())
            assertEquals(2, phone.start().read("session", Device, true).said())
            assertEquals("", phone.counted())
        }
    }

    /**
     * What is left of it (docs/decisions.md, E14): the disk refuses to delete and to write, the process ends, and the disk works again. Then one more wrong answer
     * counts as a loss, and that takes nothing away.
     */
    @Test fun aLossThatWasNoneGivesTheSecretBack() = test {
        phone.start().write("device-key", Device, secret(1))
        phone.keys.refusals["plain.messages.device.1"] = Reason.Gone
        assertEquals(SecretRead.Unavailable, phone.start().device())
        val note = phone.folder.resolve("key-loss").readBytes()
        phone.keys.refusals.clear()
        assertEquals(1, phone.start().device())
        phone.folder.resolve("key-loss").writeBytes(note)
        phone.keys.refusals["plain.messages.device.1"] = Reason.Gone
        assertEquals(SecretRead.Lost, phone.start().device())
        assertEquals(SecretRead.Lost, phone.start().device())
        phone.keys.refusals.clear()
        assertEquals(1, phone.start().device())
        assertEquals(setOf("device-key"), phone.files.list()!!.toSet())
    }

    @Test fun whatWasOpenedForNobodyIsCleared() = test {
        phone.start().write("device-key", Device, secret(1))
        phone.keys.opened.clear()
        val secrets = phone.start()
        runBlocking {
            val call = async(Dispatchers.Default, CoroutineStart.LAZY) { secrets.device() }
            phone.keys.before = { call.cancel() }
            call.join()
            phone.keys.before = {}
            assertTrue(call.isCancelled)
        }
        // A lost one opens again, and cannot take its place.
        assertTrue(phone.files.resolve("device-key").renameTo(phone.files.resolve("device-key.lost1")))
        diskWatch = { step, _ -> if (step == DiskStep.Move) throw IOException("no") }
        assertEquals(SecretRead.Unavailable, phone.start().device())
        diskWatch = null
        assertEquals(2, phone.keys.opened.size)
        assertTrue(phone.keys.opened.all { opened -> opened.all { it == 0.toByte() } })
    }

    @Test fun aNewOneStandsBeforeTheLostOneThatOpensAgain() = test {
        phone.start().write("device-key", Device, secret(1))
        val keys = HashMap(phone.keys.there)
        phone.keys.there.clear()
        repeat(2) { val _ = phone.start().device() }
        phone.start().write("device-key", Device, secret(2))
        phone.keys.there += keys
        assertEquals(2, phone.start().device())
        // The new one is lost as well: neither takes the other's place, and the one that opens is there again.
        phone.keys.there -= "plain.messages.device.2"
        assertEquals(SecretRead.Unavailable, phone.start().device())
        assertEquals(SecretRead.Lost, phone.start().device())
        assertEquals(setOf("device-key.lost1", "device-key.lost2"), phone.names())
        assertEquals(1, phone.start().device())
        assertEquals(setOf("device-key", "device-key.lost2"), phone.names())
    }

    @Test fun aKeystoreThatSaysNoTenTimesTakesNothingAway() = test {
        phone.start().write("device-key", Device, secret(1))
        for (down in listOf({ phone.keys.isDown = true }, { phone.keys.refusals["plain.messages.device.1"] = Reason.NotNow })) {
            down()
            repeat(10) {
                val process = phone.start()
                assertEquals(SecretRead.Unavailable, process.device())
                fails { process.write("device-key", Device, secret(2)) }
            }
            phone.keys.isDown = false
            phone.keys.refusals.clear()
            assertEquals("", phone.counted())
            assertEquals(1, phone.start().device())
        }
        // A reason that comes while nothing else works either is none.
        phone.keys.refusals["plain.messages.device.1"] = Reason.Gone
        phone.keys.refusals["plain.messages.device.check"] = Reason.NotNow
        repeat(3) { assertEquals(SecretRead.Unavailable, phone.start().device()) }
        phone.keys.refusals.clear()
        assertEquals(1, phone.start().device())
    }

    @Test fun aDeviceKeyIsNotCountedAsLostWhileThePhoneIsLocked() = test {
        phone.start().write("device-key", Device, secret(1))
        phone.keys.refusals["plain.messages.device.1"] = Reason.Gone
        phone.keys.isPhoneUnlocked = false
        repeat(3) { assertEquals(SecretRead.Unavailable, phone.start().device()) }
        assertEquals("", phone.counted())
        assertEquals(setOf("device-key"), phone.names())
    }

    @Test fun aPhoneThatLocksOrUnlocksDuringTheQuestionSaysNothing() = test {
        phone.start().write("account-key.a", Account, secret(1))
        phone.start().write("device-key", Device, secret(1))
        phone.keys.refusals["plain.messages.account.1"] = Reason.Gone
        phone.keys.refusals["plain.messages.device.1"] = Reason.Gone
        // The calls of one question: the file, two of the key that is made to see whether anything works, the file again.
        for (isUnlocked in listOf(true, false)) for (at in 1..4) repeat(3) {
            var calls = 0
            phone.keys.isPhoneUnlocked = isUnlocked
            phone.keys.before = { if (++calls == at) phone.keys.isPhoneUnlocked = !isUnlocked }
            assertEquals(SecretRead.Unavailable, phone.start().device(), "$isUnlocked $at")
            calls = 0
            phone.keys.isPhoneUnlocked = isUnlocked
            assertEquals(SecretRead.Unavailable, phone.start().account(), "$isUnlocked $at")
        }
        assertEquals("", phone.counted())
    }

    @Test fun whatAWriteLeftUnfinishedGoesAtAStart() = test {
        phone.start().write("device-key", Device, secret(1))
        val whole = phone.files.resolve("device-key").readBytes()
        for (left in listOf(whole, whole.copyOf(9), ByteArray(0))) {
            phone.files.resolve("session.new").writeBytes(left)
            phone.start().tidy()
            assertEquals(setOf("device-key"), phone.files.list()!!.toSet())
            assertEquals(1, phone.start().device())
        }
    }

    /** The file of a write that died before its last step holds the whole secret. */
    @Test fun aDeleteTakesEveryUnfinishedFileWhateverItsName() = test {
        phone.start().write("account-key.a", Account, secret(1))
        assertTrue(phone.files.resolve("account-key.a").renameTo(phone.files.resolve("account-key.a.new")))
        assertEquals(emptySet<String>(), phone.start().names())
        phone.start().delete(emptyList())
        assertEquals(emptySet<String>(), phone.names())
        assertEquals(emptySet<String>(), phone.keys.there.keys)
    }

    @Test fun aKeyThatSaysNotNowIsNotReplaced() = test {
        phone.start().write("device-key", Device, secret(1))
        phone.keys.refusals["plain.messages.device.1"] = Reason.NotNow
        fails { phone.start().write("session", Device, secret(2)) }
        assertEquals(setOf("plain.messages.device.1"), phone.keys.there.keys)
        phone.keys.refusals["plain.messages.device.1"] = Reason.Broken
        phone.start().write("session", Device, secret(2))
        assertEquals(2, phone.start().read("session", Device, true).said())
    }

    @Test fun noChangedByteOpensAndNoneGivesAnotherSecret() = test {
        phone.start().write("device-key", Device, secret(1))
        val file = phone.files.resolve("device-key")
        val whole = file.readBytes()
        for (at in whole.indices) {
            val bytes = whole.clone().also { it[at] = (it[at].toInt() xor 1).toByte() }
            val two = SecretPhone(temporary.resolve("byte-$at").also { it.mkdirs() }, phone.keys)
            assertTrue(two.files.mkdirs())
            two.files.resolve("device-key").writeBytes(bytes)
            assertEquals(SecretRead.Unavailable, two.start().device(), "byte $at")
            assertEquals(SecretRead.Lost, two.start().device(), "byte $at")
        }
        for (size in whole.indices) {
            file.writeBytes(whole.copyOf(size))
            assertEquals(SecretRead.Unavailable, phone.start().device(), "$size bytes")
            file.writeBytes(whole)
            assertEquals(1, phone.start().device())
        }
    }

    private fun seal(name: String, value: ByteArray, form: Int = 1): ByteArray {
        val header = ByteBuffer.allocate(11 + name.length).put("PLSK".encodeToByteArray()).put(form.toByte()).put(1).putInt(1).put(name.length.toByte()).put(name.encodeToByteArray()).array()
        return header + phone.keys.seal("plain.messages.device.1", value, header)
    }

    @Test fun aWrongLengthAnotherNameAndALaterFormAreNoLoss() = test {
        phone.start().write("session", Device, secret(1))
        val file = phone.files.resolve("device-key")
        for (bytes in listOf(seal("device-key", ByteArray(31)), seal("push-secret", secret(1)), seal("device-key", secret(1), form = 2))) {
            file.writeBytes(bytes)
            repeat(5) {
                assertEquals(SecretRead.Unavailable, phone.start().device())
                fails { phone.start().write("device-key", Device, secret(2)) }
            }
            assertArrayEquals(bytes, file.readBytes())
        }
        assertEquals("", phone.counted())
        file.writeBytes(seal("device-key", secret(3)))
        assertEquals(3, phone.start().device())
        // The file of one class is not one of the other.
        assertEquals(SecretRead.Unavailable, phone.start().read("device-key", Account, true))
    }

    @Test fun whatCanBeHadAgainIsWrittenOverAlsoWhenItDoesNotOpen() = test {
        phone.start().write("session", Device, secret(1))
        phone.files.resolve("session").writeBytes(ByteArray(3))
        assertTrue(runCatching { phone.start().write("session", Device, secret(2), replacesUnread = true) }.isSuccess)
        assertEquals(2, phone.start().read("session", Device, true).said())
        assertEquals(setOf("session"), phone.names())
    }

    @Test fun theSameSecretIsNotWrittenTwice() = test {
        phone.start().write("device-key", Device, secret(1))
        val file = phone.files.resolve("device-key").readBytes()
        phone.start().write("device-key", Device, secret(1))
        assertArrayEquals(file, phone.files.resolve("device-key").readBytes())
    }

    @Test fun aWrappingKeyGoesWithTheLastFileThatNamesIt() = test {
        val process = phone.start()
        process.write("account-key.a", Account, secret(1))
        process.write("account-key.b", Account, secret(2))
        process.write("session", Device, secret(3))
        val a = phone.files.resolve("account-key.a")
        a.writeBytes(a.readBytes().also { it[it.size - 1] = (it.last() + 1).toByte() })
        assertEquals(SecretRead.Unavailable, phone.start().account())
        assertEquals(SecretRead.Lost, phone.start().account())
        phone.start().dropLost { it == "account-key.a" }
        assertEquals(2, phone.start().account("account-key.b"))
        phone.start().delete(listOf("account-key.b"))
        assertEquals(setOf("plain.messages.device.1"), phone.keys.there.keys)
        assertEquals(setOf("session"), phone.names())
        // Beside a file that nobody can read it stays, for that one may name it.
        phone.start().write("account-key.c", Account, secret(4))
        phone.files.resolve("session").writeBytes(ByteArray(3))
        phone.start().delete(listOf("account-key.c"))
        assertEquals(setOf("plain.messages.device.1", "plain.messages.account.1"), phone.keys.there.keys)
        phone.start().delete(listOf("session"))
        assertEquals(emptySet<String>(), phone.keys.there.keys)
    }

    @Test fun aLostFileKeepsItsKeyAndItsNumber() = test {
        phone.start().write("device-key", Device, secret(1))
        phone.keys.refusals["plain.messages.device.1"] = Reason.Broken
        repeat(2) { val _ = phone.start().device() }
        phone.start().write("device-key", Device, secret(2))
        phone.start().tidy()
        assertEquals(setOf("plain.messages.device.1", "plain.messages.device.2"), phone.keys.there.keys)
        phone.start().delete(listOf("device-key"))
        assertEquals(emptySet<String>(), phone.names())
        assertEquals(emptySet<String>(), phone.keys.there.keys)
    }

    @Test fun aNewOneBesideALostOneSurvivesADeathAtAnyStep() = test {
        phone.start().write("device-key", Device, secret(1))
        phone.keys.there.clear()
        assertEquals(SecretRead.Unavailable, phone.start().device())
        val aside = phone.moments { val _ = it.device() }
        assertTrue(aside.size > 3)
        for (moment in aside) assertEquals(SecretRead.Lost, moment.start().device())
        val stored = phone.moments { it.write("device-key", Device, secret(2)) }
        assertTrue(stored.size > 3)
        val said = stored.map { moment ->
            moment.start().device().also {
                assertTrue(it == 2 || it == SecretRead.Lost, "$it")
                assertTrue("device-key.lost1" in moment.names())
                // The second call works, with another key too.
                moment.start().write("device-key", Device, secret(3))
                moment.start().tidy()
                assertEquals(3, moment.start().device())
                assertEquals(setOf("device-key", "device-key.lost1"), moment.names())
            }
        }
        assertEquals(setOf(2, SecretRead.Lost), said.toSet())
    }

    @Test fun aDeleteThatWasCutShortEndsWithASecondOne() = test {
        phone.start().write("device-key", Device, secret(1))
        phone.keys.there.clear()
        repeat(2) { val _ = phone.start().device() }
        phone.start().write("device-key", Device, secret(2))
        phone.start().write("account-key.a", Account, secret(3))
        val moments = phone.moments { it.delete(listOf("account-key.a", "device-key")) }
        assertTrue(moments.size > 4)
        for (moment in moments) {
            assertTrue(moment.start().device(isExpected = false).let { it == 2 || it == SecretRead.Absent })
            moment.start().delete(listOf("account-key.a", "device-key"))
            assertEquals(emptySet<String>(), moment.names())
            assertEquals(emptySet<String>(), moment.keys.there.keys)
        }
    }

    @Test fun oneLostFileThatCannotBeDeletedHoldsNoOtherBack() = test {
        // Whatever order the folder has, one of the three is not the last.
        for (isDelete in listOf(true, false)) for (stuck in 1..3) {
            phone.start().write("account-key.a", Account, secret(1))
            val whole = phone.files.resolve("account-key.a").readBytes()
            for (n in 1..3) if (n != stuck) phone.files.resolve("account-key.a.lost$n").writeBytes(whole)
            assertTrue(phone.files.resolve("account-key.a.lost$stuck/x").mkdirs())
            fails { phone.start().run { if (isDelete) delete(listOf("account-key.a")) else dropLost { true } } }
            assertEquals(if (isDelete) setOf("account-key.a.lost$stuck") else setOf("account-key.a", "account-key.a.lost$stuck"), phone.names())
            assertTrue(phone.files.resolve("account-key.a.lost$stuck").deleteRecursively())
        }
    }

    @Test fun oneThatCannotBeDeletedHoldsNoOtherBack() = test {
        val process = phone.start()
        process.write("account-key.a", Account, secret(1))
        process.write("session", Device, secret(2))
        val file = phone.files.resolve("account-key.a")
        assertTrue(file.delete())
        // A folder with something in it cannot be deleted as a file.
        assertTrue(file.resolve("x").mkdirs())
        fails { process.delete(listOf("account-key.a", "session")) }
        assertEquals(setOf("account-key.a"), phone.names())
    }
}
