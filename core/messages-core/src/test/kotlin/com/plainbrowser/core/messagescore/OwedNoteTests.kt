package com.plainbrowser.core.messagescore

import com.plainbrowser.core.messagescore.OwedNote.Record
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What a phone had not sent at Sign Out: what is kept of it, and that nobody reads it without its key. */
class OwedNoteTests {
    private val account = ID16(7u, 1u)
    private fun id(number: Int) = ID16(1u, number.toULong())
    private fun record(number: Int, text: String = "record $number") = Record(id(number), text.encodeToByteArray())
    private fun shown(note: OwedNote?) = note?.let { Triple(it.forgets, it.records.map { one -> one.id to one.blob.decodeToString() }, it.rest?.decodeToString()) }
    private val whole = OwedNote(account, listOf(id(1), id(2)), listOf(record(3), record(4, "")), "the name".encodeToByteArray())
    private val name = "signout-1.note"

    @Test fun itComesBackAsItWas() {
        Secret.random().use { key ->
            for (note in listOf(whole, whole.lasting, OwedNote(account), OwedNote(account, rest = ByteArray(0)))) {
                val back = OwedNote.open(note.sealed(key, name), key, name)!!
                assertEquals(shown(note), shown(back))
                assertEquals(account, back.account)
            }
        }
    }

    @Test fun nothingOfItIsReadWithoutItsKeyAndItsPlace() {
        Secret.random().use { key ->
            val sealed = whole.sealed(key, name)
            for (secret in listOf("record", "the name", account.uuidString, account.hex)) assertFalse(secret in sealed.decodeToString())
            assertFalse(sealed.toList().windowed(ID16.SIZE).any { it == ByteWriter().apply { id(account) }.data.toList() })
            assertFalse(sealed.contentEquals(whole.sealed(key, name)), "the same nonce twice")
            Secret.random().use { assertNull(OwedNote.open(sealed, it, name)) }
            assertNull(OwedNote.open(sealed, key, "later-1.note"))
            for (at in sealed.indices) assertNull(OwedNote.open(sealed.clone().also { it[at] = (it[at] + 1).toByte() }, key, name), "byte $at")
            for (size in sealed.indices) assertNull(OwedNote.open(sealed.copyOf(size), key, name), "$size bytes")
        }
    }

    /** A message that was deleted does not come back with an older note. */
    @Test fun twoNotesBecomeOneAndWhatIsToBeForgottenDoesNotGoUp() {
        val newer = OwedNote(account, listOf(id(2), id(3)), listOf(record(5), record(4, "again")), "a newer name".encodeToByteArray())
        assertEquals(Triple(listOf(id(1), id(2), id(3)), listOf(id(4) to "", id(5) to "record 5"), "a newer name"), shown(whole + newer))
        assertEquals(listOf(id(5)), (OwedNote(account, listOf(id(4))) + OwedNote(account, records = listOf(record(4), record(5)))).records.map { it.id })
        // The same again changes nothing, so it does not grow with each Sign Out.
        assertArrayEquals(intArrayOf(3, 2), (whole + newer + newer + newer).let { intArrayOf(it.forgets.size, it.records.size) })
    }

    @Test fun whatWentUpGoesAndWhatCameMeanwhileStays() {
        val sent = whole.lasting
        val left = OwedNote(account, listOf(id(2)), listOf(record(4)))
        val now = sent + OwedNote(account, listOf(id(9)), listOf(record(8)))
        assertEquals(listOf(id(2), id(9)) to listOf(id(4), id(8)), now.without(sent, left).let { note -> note.forgets to note.records.map { it.id } })
        assertTrue(sent.without(sent, OwedNote(account)).isEmpty)
        // The rest too: once it is up it goes, and a newer one does not.
        assertTrue(whole.without(whole, OwedNote(account)).isEmpty)
        val newer = OwedNote(account, rest = "a newer name".encodeToByteArray())
        assertArrayEquals(newer.rest, (whole + newer).without(whole, OwedNote(account)).rest)
    }

    /** The record is on its way when the person deletes the message: that it went up does not mean that the forget did. */
    @Test fun aForgetThatComesWhileItsRecordGoesUpStays() {
        val sent = OwedNote(account, listOf(id(1)), listOf(record(3), record(4)))
        val now = sent + OwedNote(account, listOf(id(3)))
        for (left in listOf(OwedNote(account), OwedNote(account, records = listOf(record(3))))) {
            assertEquals(listOf(id(3)) to emptyList<ID16>(), now.without(sent, left).let { note -> note.forgets to note.records.map { it.id } })
        }
    }

    @Test fun onlyWhatIsRightAtAnyTimeLasts() {
        assertEquals(Triple(whole.forgets, listOf(id(3) to "record 3", id(4) to ""), null), shown(whole.lasting))
        assertTrue(OwedNote(account, rest = byteArrayOf(1)).lasting.isEmpty)
        assertFalse(whole.isEmpty)
    }

    @Test fun aLaterFormIsKnownByItsFirstByteAndAnyOtherIsDamage() {
        assertEquals((2..31).toList(), (-128..127).filter { OwedNote.isOfLaterVersion(byteArrayOf(it.toByte(), 7)) })
        assertEquals(false, OwedNote.isOfLaterVersion(ByteArray(0)))
    }
}
