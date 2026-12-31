package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Each check of a link by itself. A pin asks most of them a second time in another way, so a missing one would not show there; but the chain
 * that a server shows is judged by these alone.
 */
class ListSuccessionTests {
    private val ana = TestAccount(1, device = id(0x11))
    private val first = ana.head
    private val second = ana.publish(listOf(id(0x12)))
    private val signed = CheckedSignatures()

    private fun forged(list: SignedDeviceList) = SignedDeviceList(list.dl, second.sig.also { it[0] = (it[0].toInt() xor 1).toByte() })
    private fun why(next: SignedDeviceList, prev: SignedDeviceList = first, removedEver: Set<ID16> = emptySet(), signed: CheckedSignatures = this.signed) =
        (ListSuccession.check(next, prev, removedEver, emptySet(), emptySet(), signed) as? ListSuccession.Breaks)?.why

    @Test fun `a list follows only its own account's`() {
        assertEquals(null, why(second))
        val ben = TestAccount(2, device = id(0x21))
        // The right version and the right hash before it, signed by its own key.
        val stranger = SignedDeviceList.signing(
            DeviceList.of(ben.id, ben.key.publicKey, 2u, first.listHash, 1u, listOf(DeviceList.Entry(id(0x21), ben.devices.getValue(id(0x21)).publicKey, 2u))), ben.key,
        )
        assertEquals(ListRefusal.WrongAccount, why(stranger))
    }

    @Test fun `a device that was removed does not come back`() {
        assertEquals(ListRefusal.RemovedDeviceReturned, why(second, removedEver = setOf(id(0x12))))
        assertEquals(ListRefusal.RemovedDeviceReturned, why(second, removedEver = setOf(id(0x11))))
        assertEquals(null, why(second, removedEver = setOf(id(0x13))))
    }

    @Test fun `a wrong signature holds nowhere, also when it was checked before`() {
        assertEquals(ListRefusal.BadSignature, why(forged(second)))
        assertEquals(ListRefusal.BadSignature, why(forged(second), signed = CheckedSignatures(listOf(first, forged(second)))))
        expect(ListSuccession.holdsFromFirst(listOf(first, second), CheckedSignatures(listOf(first, second))))
        expect(ListSuccession.holdsFromFirst(listOf(first), signed))
        expect(!ListSuccession.holdsFromFirst(listOf(forged(first)), signed), "the first list, with none after it")
        expect(!ListSuccession.holdsFromFirst(listOf(forged(first)), CheckedSignatures(listOf(forged(first)))))
        expect(!ListSuccession.holdsFromFirst(emptyList(), signed))
        expect(!ListSuccession.holdsFromFirst(listOf(second), signed), "not from the first")
    }
}
