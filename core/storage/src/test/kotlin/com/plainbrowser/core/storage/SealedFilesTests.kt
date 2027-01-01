package com.plainbrowser.core.storage

import com.plainbrowser.core.storage.KeyRefusal.Reason
import com.plainbrowser.core.storage.SealedFiles.Answer
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource

/** The answers of a sealed file, and what becomes of its keys (docs/plan/04, D3). */
class SealedFilesTests {
    private fun withPhone(body: suspend (Phone) -> Unit) = withFolder { body(Phone(it)) }

    private suspend fun SealedFiles.text(name: String): String = when (val answer = read(name) { it.decodeToString() }) {
        is Answer.Present -> answer.content
        else -> answer.toString()
    }

    private suspend fun SealedFiles.put(name: String, text: String) = write(name, text.encodeToByteArray())
    private suspend fun fails(work: suspend () -> Unit) = runCatching { work() }.exceptionOrNull()
    private val Phone.a: File get() = folder.resolve("TabState/a")
    private val Phone.record: File get() = folder.resolve(KeyLosses.FILE)
    private fun names(vararg numbers: Int) = numbers.map { "plain.tab-state.$it" }.toSet()

    @Test fun aFileComesBackInTheNextProcess() = withPhone { phone ->
        assertEquals("Absent", phone.Start().sealed.text("a"))
        phone.Start().sealed.apply { put("a", "one"); put("a", "two"); put("b", "") }
        val next = phone.Start().sealed
        assertEquals(listOf("two", ""), listOf(next.text("a"), next.text("b")))
        assertEquals(names(1), phone.keys.there.keys)
        assertFalse(phone.record.exists())
        next.delete("a")
        assertEquals("Absent", phone.Start().sealed.text("a"))
    }

    /** One call of the Keystore opens the key for all files that this phone wrote under it, and for what is written after. */
    @Test fun theKeyIsUnwrappedOnce() = withPhone { phone ->
        phone.Start().sealed.apply { for (n in 1..5) put("$n", "text $n") }
        val next = phone.Start().sealed
        phone.keys.calls.set(0)
        for (n in 1..5) assertEquals("text $n", next.text("$n"))
        next.put("6", "more")
        assertEquals(2, phone.keys.calls.get(), "its number is looked up, and it is opened")
    }

    /** The phone locks during a save: the file is whole, and holds what was saved. */
    @Test fun aSaveWorksAsThePhoneLocks() = withPhone { phone ->
        val start = phone.Start().sealed
        start.prepare()
        phone.keys.isPhoneUnlocked = false
        start.put("a", "late")
        assertEquals("late", start.text("a"))
        assertEquals("NotNow", phone.Start().sealed.text("a"), "a new process has no key while it is locked")
        phone.keys.isPhoneUnlocked = true
        assertEquals("late", phone.Start().sealed.text("a"))
        assertFalse(phone.record.exists(), "a locked phone is no sign of a loss")
    }

    @Test fun withoutAKeyNothingIsWritten() = withPhone { phone ->
        phone.keys.isPhoneUnlocked = false
        val error = fails { phone.Start().sealed.put("a", "x") }
        assertEquals(Reason.NotNow, (error as? KeyRefusal)?.reason)
        assertFalse(phone.a.exists())
    }

    // Lost

    enum class Damage(val isOfFile: Boolean) { KeyGone(false), KeyBroken(false), KeyIsAnother(false), Header(true), Empty(true), Cut(true), Content(true), Key(true), Renamed(true) }

    private suspend fun damage(phone: Phone, damage: Damage) {
        val key = "plain.tab-state.1"
        val bytes = phone.a.readBytes()
        when (damage) {
            Damage.KeyGone -> phone.keys.there -= key
            Damage.KeyBroken -> phone.keys.refusals[key] = Reason.Broken
            Damage.KeyIsAnother -> phone.keys.there[key] = ByteArray(32)
            Damage.Header -> phone.a.writeBytes(bytes.also { it[0] = 0 })
            Damage.Empty -> phone.a.writeBytes(ByteArray(0))
            Damage.Cut -> phone.a.writeBytes(bytes.copyOf(bytes.size - 1))
            Damage.Content -> phone.a.writeBytes(bytes.also { it[it.size - 20] = (it[it.size - 20] + 1).toByte() })
            Damage.Key -> phone.a.writeBytes(bytes.also { it[40] = (it[40] + 1).toByte() })
            Damage.Renamed -> { phone.Start().sealed.put("other", "of another"); phone.folder.resolve("TabState/other").copyTo(phone.a, overwrite = true) }
        }
    }

    @ParameterizedTest @EnumSource(Damage::class)
    fun whatDoesNotOpenIsLostAtTheSecondStartAndNotBefore(damage: Damage) = withPhone { phone ->
        phone.Start().sealed.put("a", "a long enough text")
        damage(phone, damage)
        val bytes = phone.a.readBytes()
        val first = phone.Start().sealed
        assertEquals(listOf("Refused", "Refused"), List(2) { first.text("a") })
        val error = fails { first.put("a", "new") }
        assertTrue(error is SealedFiles.UnreadException, "$error")
        assertArrayEquals(bytes, phone.a.readBytes(), "the first start changes nothing")
        val second = phone.Start().sealed
        assertEquals("Lost", second.text("a"))
        assertFalse(phone.a.exists())
        assertFalse(phone.record.exists())
        second.put("a", "new")
        assertEquals("new", phone.Start().sealed.text("a"))
    }

    /** A Keystore that gives one wrong answer, and works at the next start. */
    @Test fun oneWrongAnswerCostsNothing() = withPhone { phone ->
        phone.Start().sealed.put("a", "kept")
        for (reason in listOf(Reason.Broken, Reason.Gone, Reason.WrongSeal)) {
            phone.keys.refusals["plain.tab-state.1"] = reason
            assertEquals("Refused", phone.Start().sealed.text("a"))
            phone.keys.refusals.clear()
            assertEquals("kept", phone.Start().sealed.text("a"))
            assertFalse(phone.record.exists(), "$reason is forgotten")
        }
        // Two starts that see something else each: neither was seen before.
        phone.keys.refusals["plain.tab-state.1"] = Reason.Gone
        assertEquals("Refused", phone.Start().sealed.text("a"))
        phone.keys.refusals["plain.tab-state.1"] = Reason.Broken
        assertEquals("Refused", phone.Start().sealed.text("a"))
        assertEquals("Lost", phone.Start().sealed.text("a"))
    }

    /** While nothing of the Keystore works, no file is lost, however many starts there are. */
    @ParameterizedTest @ValueSource(booleans = [false, true])
    fun aLockedPhoneOrABrokenKeystoreLosesNothing(isLocked: Boolean) = withPhone { phone ->
        phone.Start().sealed.put("a", "kept")
        phone.a.copyTo(phone.folder.resolve("TabState/b"))
        if (isLocked) phone.keys.isPhoneUnlocked = false else phone.keys.isDown = true
        repeat(3) { assertEquals(listOf("NotNow", "NotNow"), phone.Start().sealed.let { listOf(it.text("a"), it.text("b")) }) }
        assertFalse(phone.record.exists())
        phone.keys.isPhoneUnlocked = true
        phone.keys.isDown = false
        assertEquals("kept", phone.Start().sealed.text("a"))
    }

    /** Also a file whose damage shows without any key: while the Keystore is down nothing is judged. */
    @Test fun aDamagedHeaderIsNoLossWhileThePhoneIsLocked() = withPhone { phone ->
        phone.Start().sealed.put("a", "x")
        damage(phone, Damage.Header)
        phone.keys.isPhoneUnlocked = false
        repeat(3) { assertEquals("NotNow", phone.Start().sealed.text("a")) }
        assertTrue(phone.a.exists())
        assertFalse(phone.record.exists())
    }

    /** The key says no and does not say why. It is asked again for ever, and the file stays. */
    @Test fun aKeyThatNeverAnswersIsNeverLost() = withPhone { phone ->
        phone.Start().sealed.put("a", "kept")
        phone.keys.refusals["plain.tab-state.1"] = Reason.NotNow
        repeat(4) { assertEquals("Refused", phone.Start().sealed.text("a")) }
        val start = phone.Start().sealed
        start.put("b", "new")
        assertEquals(names(1, 2), phone.keys.there.keys)
        phone.keys.refusals.clear()
        assertEquals(listOf("kept", "new"), phone.Start().sealed.let { listOf(it.text("a"), it.text("b")) })
    }

    @Test fun aFirstSightingThatCannotBeWrittenIsNone() = withPhone { phone ->
        phone.Start().sealed.put("a", "x")
        phone.keys.there.clear()
        assertTrue(phone.record.mkdirs())
        repeat(3) { assertEquals("Refused", phone.Start().sealed.text("a")) }
        assertTrue(phone.record.delete())
        assertEquals(listOf("Refused", "Lost"), List(2) { phone.Start().sealed.text("a") })
    }

    @Test fun aFileOfALaterPlainStays() = withPhone { phone ->
        phone.Start().sealed.put("a", "x")
        phone.a.writeBytes(phone.a.readBytes().also { it[4] = 2 })
        repeat(3) { assertEquals("Refused", phone.Start().sealed.text("a")) }
        val sealed = phone.Start().sealed
        sealed.put("b", "newer inside")
        repeat(3) { assertEquals(Answer.Refused, phone.Start().sealed.read<String>("b") { throw NewerFormException() }) }
    }

    @Test fun contentThatMakesNoSenseIsDamaged() = withPhone { phone ->
        phone.Start().sealed.put("a", "x")
        assertEquals(listOf(Answer.Refused, Answer.Lost), List(2) { phone.Start().sealed.read<String>("a") { null } })
    }

    /** A file key that nobody needs is found without reading what it sealed. */
    @Test fun onlyTheHeadsOfTheFilesAreReadForTheirKeys() = withPhone { phone ->
        phone.Start().sealed.put("a", "x")
        phone.keys.make("plain.tab-state.7", worksWhileLocked = false)
        RandomAccessFile(phone.a, "rw").use { it.setLength(3L shl 30) }
        phone.keys.make("plain.tab-state.9", worksWhileLocked = false)
        // Who reads the whole file runs out of memory.
        assertNull(fails { phone.Start().sealed.tidy() }?.javaClass)
        assertEquals(names(1, 9), phone.keys.there.keys)
    }

    // Keys

    /** Two files under one key, and one of them is damaged. The other still opens after the first is given up. */
    @Test fun aKeyStaysAsLongAsAFileNamesIt() = withPhone { phone ->
        phone.Start().sealed.apply { put("a", "first"); put("b", "second") }
        damage(phone, Damage.Content)
        phone.keys.there["plain.tab-state.2"] = ByteArray(32)
        assertEquals("Refused", phone.Start().sealed.text("a"))
        assertEquals("Lost", phone.Start().sealed.text("a"))
        assertEquals(names(1, 2), phone.keys.there.keys)
        assertEquals("second", phone.Start().sealed.text("b"))
    }

    /** What websites keep in the tabs may be hundreds of megabytes: this one is larger than any array. */
    @Test fun aStartReadsNoMoreThanTheHeaders() = withPhone { phone ->
        phone.Start().sealed.put("a", "one")
        phone.keys.there["plain.tab-state.2"] = ByteArray(32)
        phone.keys.there["plain.tab-state.3"] = ByteArray(32)
        RandomAccessFile(phone.a, "rw").use { it.setLength(3L shl 30) }
        phone.Start().sealed.tidy()
        assertEquals(names(1, 3), phone.keys.there.keys)
    }

    @Test fun aKeyThatNoFileNamesGoesAtTheStart() = withPhone { phone ->
        phone.keys.there["another.app.1"] = ByteArray(32)
        phone.keys.there["plain.private-tabs.1"] = ByteArray(32)
        phone.Start().sealed.put("a", "old")
        phone.keys.refusals["plain.tab-state.1"] = Reason.NotNow
        phone.Start().sealed.put("b", "new")
        phone.keys.refusals.clear()
        phone.Start().sealed.tidy()
        assertTrue(phone.keys.there.keys.containsAll(names(1, 2)), "both are named")
        phone.Start().sealed.delete("a")
        // A file nobody can read the header of may name any key.
        phone.folder.resolve("TabState/c").writeText("?")
        assertNull(fails { phone.Start().sealed.tidy() })
        assertTrue(phone.keys.there.keys.containsAll(names(1, 2)))
        assertTrue(phone.folder.resolve("TabState/c").delete())
        phone.Start().sealed.tidy()
        assertEquals(names(2) + "another.app.1" + "plain.private-tabs.1", phone.keys.there.keys)
        phone.Start().sealed.apply { delete("b"); tidy() }
        assertTrue(phone.keys.there.keys.containsAll(names(2)), "the newest is used again")
    }

    /** The number of a key that is gone is still in a file. A new key must not have it, or the file would seem to be sealed wrongly. */
    @Test fun aNewKeyTakesTheNextNumberAlsoAfterOneThatIsGone() = withPhone { phone ->
        phone.keys.there["plain.tab-state.6"] = ByteArray(32)
        phone.Start().sealed.put("a", "x")
        phone.keys.there.clear()
        phone.Start().sealed.put("b", "y")
        phone.Start().sealed.put("c", "z")
        assertEquals("Refused", phone.Start().sealed.text("a"))
        assertTrue("plain.tab-state.6" !in phone.keys.there)
    }

    /** Anybody who can write a file can write a number into it. It costs nothing, however high it is. */
    @ParameterizedTest @ValueSource(ints = [Int.MAX_VALUE, Int.MAX_VALUE - 1, 1, 2, 0, -1])
    fun aPlantedNumberCostsNothing(number: Int) = withPhone { phone ->
        val header = "PLSF".encodeToByteArray() + 1 + ByteBuffer.allocate(4).putInt(number).array() + byteArrayOf(0, 1, 0)
        assertTrue(phone.folder.resolve("TabState").mkdirs())
        phone.folder.resolve("TabState/planted").writeBytes(header)
        phone.Start().sealed.put("a", "one")
        phone.keys.refusals += phone.keys.there.keys.associateWith { Reason.NotNow }
        phone.Start().sealed.put("b", "two")
        phone.keys.refusals.clear()
        repeat(3) { assertEquals(listOf("one", "two"), phone.Start().sealed.let { listOf(it.text("a"), it.text("b")) }) }
        assertTrue(phone.keys.there.keys.all { it.substringAfterLast('.').toInt() in 1..4 }, "${phone.keys.there.keys}")
    }

    /** The phone is unlocked right after its Keystore said no because it was locked. The file is as good as any. */
    @Test fun unlockingDuringAReadIsNoRefusal() = withPhone { phone ->
        phone.Start().sealed.put("a", "one")
        phone.keys.isPhoneUnlocked = false
        phone.keys.afterLocked = { phone.keys.isPhoneUnlocked = true }
        assertTrue(phone.Start().sealed.text("a") in listOf("NotNow", "one"))
    }

    /** Key 1 is gone, and a file still names it. With a new key 1 that file would seem to be sealed wrongly. */
    @Test fun aNewKeyHasNoNumberThatAFileNames() = withPhone { phone ->
        phone.Start().sealed.put("a", "x")
        phone.keys.there.clear()
        phone.Start().sealed.put("b", "y")
        assertEquals(names(2), phone.keys.there.keys)
    }

    /** Two questions with two reasons are none, at each start again. */
    @Test fun twoReasonsInOneReadAreNone() = withPhone { phone ->
        phone.Start().sealed.put("a", "kept")
        repeat(3) {
            var asked = 0
            phone.keys.before = { phone.keys.refusals["plain.tab-state.1"] = if (asked++ == 0) Reason.Gone else Reason.Broken }
            assertEquals("Refused", phone.Start().sealed.text("a"))
        }
        phone.keys.before = {}
        phone.keys.refusals.clear()
        assertEquals("kept", phone.Start().sealed.text("a"))
    }

    /** Locked as it is asked, and unlocked right after, while the key itself has a moment without an answer. What a locked phone says counts for nothing. */
    @Test fun aNoThatBeganOnALockedPhoneIsNoRefusal() = withPhone { phone ->
        phone.Start().sealed.put("a", "one")
        phone.keys.refusals["plain.tab-state.1"] = Reason.NotNow
        phone.keys.isPhoneUnlocked = false
        phone.keys.afterLocked = { phone.keys.isPhoneUnlocked = true }
        assertEquals("NotNow", phone.Start().sealed.text("a"))
    }

    /** It locks for a moment as the key is asked, and is open before and after. */
    @Test fun lockingForAMomentDuringAReadIsNoRefusal() = withPhone { phone ->
        phone.Start().sealed.put("a", "one")
        phone.keys.before = { phone.keys.before = {}; phone.keys.isPhoneUnlocked = false }
        phone.keys.afterLocked = { phone.keys.isPhoneUnlocked = true }
        assertTrue(phone.Start().sealed.text("a") in listOf("NotNow", "one"))
    }

    /** Key 1 worked again after key 2 was made. What is written goes under key 2, also where a file under key 1 was read first, and then key 1 can go. */
    @Test fun onlyTheNewestKeySeals() = withPhone { phone ->
        phone.Start().sealed.put("a", "old")
        phone.keys.refusals["plain.tab-state.1"] = Reason.NotNow
        phone.Start().sealed.put("b", "new")
        phone.keys.refusals.clear()
        phone.Start().sealed.apply { assertEquals("old", text("a")); put("a", "again") }
        phone.Start().sealed.tidy()
        assertEquals(names(2), phone.keys.there.keys)
        assertEquals("again", phone.Start().sealed.text("a"))
    }

    /** A Keystore that gives something else than the key it sealed. That says nothing about the file. */
    @ParameterizedTest @ValueSource(ints = [0, 16, 31, 33])
    fun aKeyOfTheWrongLengthIsNoLoss(size: Int) = withPhone { phone ->
        phone.Start().sealed.put("a", "one")
        val keys = object : WrappingKeys by phone.keys {
            override fun open(name: String, sealed: ByteArray, bound: ByteArray) = if (name.endsWith(".check")) phone.keys.open(name, sealed, bound) else ByteArray(size)
        }
        repeat(3) {
            val sealed = SealedFiles("tab-state", keys, KeyLosses { phone.folder }) { phone.folder.resolve("TabState") }
            assertEquals("Refused", runCatching { sealed.text("a") }.getOrElse { it.toString() })
        }
        assertEquals("one", phone.Start().sealed.text("a"))
    }

    /** A Keystore that gives a wrong key once, of the right length. The next question has the right answer, for this file and for the others under that key. */
    @Test fun aWrongKeyIsNotKept() = withPhone { phone ->
        phone.Start().sealed.apply { put("a", "one"); put("b", "two") }
        var isWrong = true
        val keys = object : WrappingKeys by phone.keys {
            override fun open(name: String, sealed: ByteArray, bound: ByteArray) =
                phone.keys.open(name, sealed, bound).also { if (isWrong && name.endsWith(".1")) { it[0]++; isWrong = false } }
        }
        val sealed = SealedFiles("tab-state", keys, KeyLosses { phone.folder }) { phone.folder.resolve("TabState") }
        assertEquals(listOf("one", "two"), listOf(sealed.text("a"), sealed.text("b")))
        assertFalse(isWrong || phone.record.exists())
    }

    /** What is too large for this Plain may be right for a later one, which says so in the header. */
    @Test fun aLargeFileOfALaterPlainStays() = withPhone { phone ->
        phone.Start().sealed.put("a", "x".repeat(2000))
        fun start() = phone.Start(largest = 1000).sealed
        val bytes = phone.a.readBytes()
        phone.a.writeBytes(bytes.copyOf().also { it[4] = 2 })
        repeat(3) { assertEquals("Refused", start().text("a")) }
        phone.a.writeBytes(bytes)
        assertEquals(listOf("Refused", "Lost"), List(2) { start().text("a") }, "its content is whole, and nobody has looked at it")
    }

    /** A maker's Keystore that seals what it cannot open. */
    @Test fun aKeyThatDoesNotOpenWhatItSealedIsNotUsed() = withPhone { phone ->
        phone.Start().sealed.put("a", "x")
        val keys = object : WrappingKeys by phone.keys {
            override fun open(name: String, sealed: ByteArray, bound: ByteArray) = phone.keys.open(name, sealed, bound).also { if (name.endsWith(".1")) it[0] = (it[0] + 1).toByte() }
        }
        val sealed = SealedFiles("tab-state", keys, KeyLosses { phone.folder }) { phone.folder.resolve("TabState") }
        sealed.put("b", "y")
        assertEquals(names(1, 2), phone.keys.there.keys)
        assertEquals("y", phone.Start().sealed.text("b"))
    }

    // Deaths

    /** The process dies at any look at the disk and any call of the Keystore: the file holds the old text or the new one, and nothing is lost. */
    @Test fun aDeathDuringAWriteLeavesAWholeFile() = withPhone { phone ->
        phone.Start().sealed.put("a", "old")
        val deaths = ArrayList<Phone>()
        val copies = phone.folder.resolveSibling(phone.folder.name + "-deaths")
        val die = { deaths += phone.copy(copies.resolve("${deaths.size}")) }
        phone.beforeDisk = die
        phone.keys.before = die
        phone.Start().sealed.apply { assertEquals("old", text("a")); put("a", "new"); put("b", "more"); tidy() }
        phone.beforeDisk = {}
        phone.keys.before = {}
        die()
        val found = deaths.map { it.Start().sealed.run { tidy(); text("a") to text("b") } }
        assertEquals(setOf("old" to "Absent", "new" to "Absent", "new" to "more"), found.toSet())
        assertTrue(copies.deleteRecursively())
    }

    @Test fun whatACutWriteLeftGoesAtTheStart() = withPhone { phone ->
        phone.Start().sealed.put("a", "x")
        val left = phone.a.copyTo(phone.folder.resolve("TabState/a.new"))
        assertEquals(listOf("a"), phone.Start().sealed.names())
        phone.Start().sealed.tidy()
        assertFalse(left.exists())
        assertEquals("x", phone.Start().sealed.text("a"))
    }

    /** Nothing of the text or of a key is on the disk, in the log or in the text of an error. */
    @Test fun nothingSecretIsReadable() = withPhone { phone ->
        val lines = logged {
            val start = phone.Start()
            start.sealed.put("a", "a very private word")
            damage(phone, Damage.Content)
            val _ = start.sealed.text("a")
            phone.keys.isPhoneUnlocked = false
            val error = fails { phone.Start().sealed.put("n", "a very private word") }
            assertFalse("private word" in error.toString() + error?.message)
        }
        val all = phone.folder.walk().filter { it.isFile }.joinToString { it.name + it.readBytes().toString(Charsets.ISO_8859_1) } + lines
        assertFalse("private word" in all)
        for (key in phone.keys.there.values) assertFalse(key.toString(Charsets.ISO_8859_1) in all)
    }
}
