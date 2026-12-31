package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/** A place in the queue is that of one queue among several. */
class QueueOrderTests {
    @Test fun `the queue comes before the number`() {
        val rows = listOf(Place.Row(0u, 0u), Place.Row(ULong.MAX_VALUE, 0u), Place.Row(1u, 1u), Place.Row(2u, 1u), Place.Row(1u, ULong.MAX_VALUE))
        for (a in rows.indices) for (b in rows.indices) assertEquals(a.compareTo(b), rows[a].compareTo(rows[b]), "$a $b")
    }

    /** The places of a store from before the queues were counted: a number, and nothing that says which queue. They are of the first one, and are written as they were. */
    @Test fun `a stored place without a queue is of the first`() {
        val ana = TestAccount(1)
        val gone = ana.firstDevice
        val pin = ContactTrust.firstContact(ana.head)
        val dropped = ana.publish(listOf(id(0x22)), removing = setOf(gone))
        fun stored(place: Place) = StoredPin.encode(pin.offer(listOf(dropped), place).pin)
        val before = stored(Place.Row(7u, 0u))
        val at = before.toList().windowed(16 + 9).indexOf(gone.bytes.toList() + listOf<Byte>(0, 0, 0, 0, 0, 0, 0, 0, 7))
        assertEquals(true, at > 0, "the device, 0 for a row, and its number")
        assertEquals(Place.Row(7u, 0u), StoredPin.decode(before).removed[gone])
        val later = stored(Place.Row(7u, 3u))
        assertEquals(before.size + 8, later.size)
        assertEquals(Place.Row(7u, 3u), StoredPin.decode(later).removed[gone])
        assertArrayEquals(later, StoredPin.encode(StoredPin.decode(later)))
        // There is one way to write each place.
        later[at + 16 + 8] = 0
        val _ = assertThrows(StoredPinException::class.java) { StoredPin.decode(later) }
        before[at + 16] = 3
        val _ = assertThrows(StoredPinException::class.java) { StoredPin.decode(before) }
    }
}
