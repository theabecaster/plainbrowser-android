package com.plainbrowser.core.messagescore

import java.util.Random
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** The stored pin (MS-012): Android's own bytes, checked like something from outside. */
class StoredPinTests {
    private val ana = TestAccount(1, device = id(0x11))
    private val first = ana.head
    private val fork = ana.copy()
    private val second = ana.publish(listOf(id(0x12)))
    private val third = ana.publish(removing = setOf(id(0x11)))
    private val replaced = ana.replaceKey(id(0x13))
    private val again = ana.replaceKey(id(0x14))

    /** Every part filled: two lists of history, a removal with a row and one that was asked, a retired key and a change that waits. */
    private val pin: ContactTrust = need(
        ContactTrust.firstContact(second).offer(listOf(third), row(7)).pin.offer(listOf(replaced), asked(3u)).pin.accepted(verified = true)
            .withHistory(listOf(first)),
    ).offer(listOf(again), row(9)).pin

    private fun isRefused(what: String, pin: ContactTrust) = assertThrows<StoredPinException>(what) { StoredPin.decode(StoredPin.encode(pin)) }

    @Test fun `every part comes back`() {
        expect(pin.history.isNotEmpty() && pin.removed.size == 2 && pin.retiredKeys.isNotEmpty() && pin.candidate != null)
        for (each in listOf(pin, pin.markedDeleted(), pin.accepted(verified = false), pin.accepted(verified = true).markedDeleted(), pin.copy(candidate = null))) {
            val bytes = StoredPin.encode(each)
            val back = StoredPin.decode(bytes)
            assertEquals(each, back)
            assertArrayEquals(bytes, StoredPin.encode(back))
        }
        val far = pin.copy(removed = pin.removed + (id(0x11) to Place.Row(ULong.MAX_VALUE, ULong.MAX_VALUE)))
        assertEquals(far, StoredPin.decode(StoredPin.encode(far)), "numbers above 2^63")
    }

    @Test fun `parts that disagree are refused`() {
        val stranger = TestAccount(2)
        val change = need(pin.candidate)
        val key = AccountKey().publicKey
        isRefused("another account", pin.copy(accountID = id(2)))
        isRefused("another pinned key", pin.copy(pinnedKey = first.list.accountKey))
        isRefused("a pinned key that no list has", pin.copy(pinnedKey = key, retiredKeys = pin.retiredKeys + pin.pinnedKey))
        isRefused("the pinned key is retired", pin.copy(retiredKeys = pin.retiredKeys + pin.pinnedKey))
        isRefused("an earlier key is not", pin.copy(retiredKeys = emptySet()))
        isRefused("no list", pin.copy(chain = emptyList()))
        isRefused("a gap in the chain", pin.copy(chain = listOf(second, replaced)))
        isRefused("a history that does not lead to the chain", pin.copy(history = listOf(second)))
        isRefused("a list of someone else", pin.copy(history = emptyList(), chain = listOf(stranger.head), pinnedKey = stranger.key.publicKey))
        isRefused("a wrong signature", pin.copy(chain = pin.chain.dropLast(1) + SignedDeviceList(replaced.dl, third.sig)))
        isRefused("another key of a device", pin.copy(knownDevices = pin.knownDevices + (id(0x13) to key)))
        isRefused("a device without its key", pin.copy(knownDevices = pin.knownDevices - id(0x13)))
        val thin = need(ContactTrust.firstContact(third).withHistory(listOf(first, second)))
        isRefused("another key of a device that only the history has", thin.copy(historyDevices = thin.historyDevices + (id(0x11) to key)))
        isRefused("a device of the newest list is removed", pin.copy(removed = pin.removed + (id(0x13) to row(1))))
        isRefused("a change that does not wait", pin.copy(state = KeyState.Tofu))
        isRefused("a change without a list", pin.copy(candidate = change.copy(chain = emptyList())))
        isRefused("a change of someone else", pin.copy(candidate = change.copy(chain = listOf(stranger.head))))
        isRefused("a change with a gap", pin.copy(candidate = change.copy(chain = listOf(second, again))))
        isRefused("a change with a wrong signature", pin.copy(candidate = change.copy(chain = change.chain.dropLast(1) + SignedDeviceList(again.dl, third.sig))))
    }

    /** What is read is the pin that was written, or a refusal of one kind. */
    @Test fun `changed bytes are refused or are another good pin`() {
        val good = StoredPin.encode(pin)
        val random = Random(20261227)
        for (n in 0 until good.size step 7) assertThrows<StoredPinException> { StoredPin.decode(good.copyOf(n)) }
        assertThrows<StoredPinException> { StoredPin.decode(good + 0) }
        assertThrows<StoredPinException> { StoredPin.decode(ByteArray(0)) }
        var read = 0
        repeat(1500) {
            val bytes = good.clone().also { b -> b[random.nextInt(b.size)] = random.nextInt().toByte() }
            val back = try { StoredPin.decode(bytes) } catch (_: StoredPinException) { null }
            if (back != null) { read++; assertArrayEquals(bytes, StoredPin.encode(back)) }
        }
        expect(read in 1..700, "$read read")
    }

    @Test fun `a chain alone gives a pin that accepts it`() {
        val chain = listOf(first, second, third, replaced)
        val alone = StoredPin.ofChain(chain, KeyState.Verified, emptySet())
        expect(alone.state == KeyState.Verified && alone.pinnedKey == replaced.list.accountKey && alone.head == replaced)
        assertEquals(mapOf(id(0x11) to asked(0u), id(0x12) to asked(0u)), alone.removed)
        assertEquals(setOf(first.list.accountKey), alone.retiredKeys)
        assertEquals(identityChanged, alone.offer(listOf(again), row(3)).outcome)
        val stolen = StoredPin.ofChain(listOf(first, second), KeyState.Tofu, setOf(id(0x12), id(0x99)))
        assertEquals(mapOf(id(0x12) to asked(0u)), stolen.removed)
        val forged = SignedDeviceList(second.dl, third.sig)
        for (wrong in listOf(emptyList(), listOf(first, third), listOf(forged), listOf(first, forged), listOf(first, fork.replaceKey(id(5)), third))) {
            assertThrows<StoredPinException> { StoredPin.ofChain(wrong, KeyState.Tofu, emptySet()) }
        }
    }
}
