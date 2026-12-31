package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

/** The Swift TrustChoiceTests, name by name: a choice that reaches the account's record late, and the places removed devices keep. */
open class TrustChoiceTests {
    protected open fun row(q: Int) = Place.Row(q.toULong(), 0u)
    private val k = TrustEntry("K", TrustMark.Checked)
    private val j = TrustEntry("J", TrustMark.Checked)

    @Test fun aCheckReplacesEverythingButAnotherPhonesLaterCheck() {
        val choice = TrustChoice("K", TrustMark.Checked, null)
        assertEquals(k, choice.appliedTo(null))
        assertEquals(k, choice.appliedTo(k))
        assertEquals(k, choice.appliedTo(TrustEntry("J", TrustMark.Accepted)))
        assertEquals(k, choice.appliedTo(TrustEntry("J", TrustMark.Auto)))
        assertEquals(j, choice.appliedTo(j))
        assertEquals(k, TrustChoice("K", TrustMark.Checked, j).appliedTo(j))
    }

    @Test fun aRepairGoesOnlyWhereNothingChanged() {
        val lost = TrustEntry("J", TrustMark.Accepted)
        val choice = TrustChoice("K", TrustMark.Checked, lost, isRepair = true)
        assertEquals(k, choice.appliedTo(lost))
        assertEquals(null, choice.appliedTo(null))
        assertEquals(j, choice.appliedTo(j))
        assertEquals(TrustEntry("L", TrustMark.Accepted), choice.appliedTo(TrustEntry("L", TrustMark.Accepted)))
    }

    @Test fun anAcceptNeverTakesAwayACheckItDidNotSee() {
        val accepted = TrustEntry("K", TrustMark.Accepted)
        val choice = TrustChoice("K", TrustMark.Accepted, null)
        assertEquals(accepted, choice.appliedTo(null))
        assertEquals(accepted, choice.appliedTo(TrustEntry("K", TrustMark.Auto)))
        assertEquals(k, choice.appliedTo(k))
        assertEquals(j, choice.appliedTo(j))
        assertEquals(accepted, TrustChoice("K", TrustMark.Accepted, j).appliedTo(j))
        assertEquals(k, TrustChoice("K", TrustMark.Accepted, k).appliedTo(k))
    }

    @Test fun aKeyTakenByItselfNeverReplacesACheck() {
        val choice = TrustChoice("K", TrustMark.Auto, j)
        assertEquals(j, choice.appliedTo(j))
        assertEquals(TrustEntry("K", TrustMark.Auto), choice.appliedTo(null))
        assertEquals(TrustEntry("K", TrustMark.Auto), choice.appliedTo(TrustEntry("J", TrustMark.Accepted)))
    }

    // Lists

    private fun decide(pin: ContactTrust?, event: TrustEvent, entry: TrustEntry? = null) = TrustRule.decide(pin, event, TrustContext(nowMs = 9u) { entry })
    private fun newList(list: SignedDeviceList, source: Place, evidence: TrustEvidence = TrustEvidence()) = TrustEvent.NewList(list, source, evidence)
    private val record = TrustEvent.Record(TrustEvidence())
    private fun ContactTrust.sender(device: ID16, queue: Int, at: ULong = 9u) = senderDevice(device, row(queue), at)
    private fun checked(list: SignedDeviceList) = TrustEntry(list.list.accountKey, TrustMark.Checked)

    @Test fun aGapInTheServersAnswerIsFinal() {
        val ana = TestAccount(1, device = id(0x11))
        val pin = ContactTrust.firstContact(ana.head)
        ana.publish(listOf(id(0x12)))
        val third = ana.publish(listOf(id(0x13)))
        assertEquals(TrustDecision.Need.Lists(1u), decide(pin, newList(third, row(5))).need)
        val gap = TrustEvidence(FetchedLists.Lists(listOf(third)), after = 1u)
        val final = decide(pin, newList(third, row(5), gap))
        expect(final.need == null && final.row == "L8" && final.pin == pin)
        // The pin went back meanwhile: now the lists before the answer are missing.
        assertNotEquals(null, decide(pin, newList(third, row(5), gap.copy(after = 2u))).need)
    }

    @Test fun theAcceptedListAgainIsNothingNewWhileAnotherWaits() {
        val ana = TestAccount(1, device = id(0x11))
        val first = ana.head
        val second = ana.replaceKey(id(0x12))
        val pin = ContactTrust.firstContact(first).markedVerified().offer(listOf(second), row(100)).pin
        assertEquals(KeyState.Changed, pin.state)
        for (list in listOf(first, second)) {
            val same = decide(pin, newList(list, asked(9u)))
            expect(same.row == "L5" && same.outcome == ListOutcome.Unchanged && same.pin == pin && same.need == null)
        }
    }

    @Test fun twoDevicesDroppedByOneListLeaveAtTheEarlierPlace() {
        for (isFirstEarlier in listOf(true, false)) {
            val ana = TestAccount(1, device = id(0x11))
            val first = ana.publish(listOf(id(0x12)))
            // Their own chain drops one of them at 50; the server's chain, taken at 100, drops both at once.
            val own = ana.copy()
            val (early, late) = if (isFirstEarlier) id(0x11) to id(0x12) else id(0x12) to id(0x11)
            val dropped = own.publish(removing = setOf(early))
            val second = ana.replaceKey(id(0x13))
            val pin = ContactTrust.firstContact(first).offer(listOf(dropped), row(50)).pin
                .held(listOf(first, second), ListPlaces(row(100), second.listHash)).pin.accepted(verified = false)
            assertEquals(mapOf(early to row(50), late to row(100)), pin.removed)

            val entry = checked(first)
            val held = need(decide(pin, record, entry).pin)
            expect(held.state == KeyState.Changed && held.pinnedKey == first.list.accountKey)
            assertEquals(held, stored(held))
            val accepted = need(decide(stored(held), TrustEvent.Accept(second.listHash), entry).pin)
            for (device in listOf(early, late)) {
                assertEquals(row(50), accepted.removed[device])
                assertEquals(SenderDevice.Trusted(need(first.list.device(device)).deviceKey), accepted.sender(device, 49))
                assertEquals(pin.sender(early, 75), accepted.sender(device, 75), "as any removed device")
            }
        }
    }

    @Test fun aDeviceGoneBeforeTheHeldListKeepsItsPlace() {
        val ana = TestAccount(1, device = id(0x11))
        val start = ContactTrust.firstContact(ana.publish(listOf(id(0x12))))
        val gone = need(start.head.list.device(id(0x11))).deviceKey
        val dropped = start.offer(listOf(ana.publish(removing = setOf(id(0x11)))), row(50)).pin
        val last = ana.replaceKey(id(0x13))
        val pin = dropped.offer(listOf(last), row(100)).pin.accepted(verified = false)
        val entry = TrustEntry(start.pinnedKey, TrustMark.Checked)
        val held = need(decide(pin, record, entry).pin)
        expect(held.state == KeyState.Changed && held.removed[id(0x11)] == row(50))
        val accepted = need(decide(stored(held), TrustEvent.Accept(last.listHash), entry).pin)
        assertEquals(pin.removed, accepted.removed)
        assertEquals(SenderDevice.Trusted(gone), accepted.sender(id(0x11), 49))
        assertEquals(SenderDevice.Unknown, accepted.sender(id(0x11), 51))
    }

    @Test fun aPlaceAndATimeTogetherAcceptNothingMore() {
        val ana = TestAccount(1, device = id(0x11))
        val one = id(0x11)
        val two = id(0x12)
        val first = ana.publish(listOf(two))
        val dropped = ana.copy().publish(removing = setOf(one))
        val second = ana.replaceKey(id(0x13))
        val pin = ContactTrust.firstContact(first).offer(listOf(dropped), row(50)).pin
            .held(listOf(first, second), ListPlaces(asked(1u))).pin.accepted(verified = false)
        assertEquals(mapOf(one to row(50), two to asked(1u)), pin.removed)
        val late = 2_592_000_002uL
        val held = need(decide(pin, record, checked(first)).pin)
        val accepted = need(decide(stored(held), TrustEvent.Accept(second.listHash), checked(first)).pin)
        for (q in listOf(1, 49, 50, 99, 200)) {
            for (device in listOf(one, two)) assertEquals(SenderDevice.Unknown, accepted.sender(device, q, late))
            assertEquals(pin.sender(id(0x13), q, late), accepted.sender(id(0x13), q, late))
        }
        assertEquals(pin.sendDevices, accepted.sendDevices)
    }

    @Test fun anotherForkKeepsThePlaceOfARemoval() {
        val ana = TestAccount(1, device = id(0x11))
        val first = ana.head
        val other = ana.copy()
        val second = ana.replaceKey(id(0x12))
        val pin = ContactTrust.firstContact(first).offer(listOf(second), row(50)).pin.accepted(verified = false)
        val held = need(decide(pin, record, checked(first)).pin)
        val fork = other.replaceKey(id(0x13))
        fun forked(lists: List<SignedDeviceList>, places: ListPlaces, from: ContactTrust = held): ContactTrust =
            from.held(lists, places).also { expect(it.outcome is ListOutcome.Changed) }.pin
        for (source in listOf(row(100), asked(5u))) {
            val again = forked(listOf(first, fork), ListPlaces(source)).accepted(verified = false)
            assertEquals(fork, again.head)
            // A place and a time together are the start of the queue.
            val key = first.list.devices[0].deviceKey
            assertEquals(if (source is Place.Row) SenderDevice.Trusted(key) else SenderDevice.Unknown, again.sender(id(0x11), 49))
            assertEquals(SenderDevice.Unknown, again.sender(id(0x11), 75))
        }
        // The fork goes on past the list that dropped it, and the row of that list comes while it waits.
        val next = other.publish(listOf(id(0x14)))
        val again = forked(listOf(first, fork, next), ListPlaces(row(100))).offer(listOf(fork), row(90)).pin.accepted(verified = false)
        assertEquals(next, again.head)
        assertEquals(SenderDevice.Unknown, again.sender(id(0x11), 75))
        // The fork left the pin itself, and only the row of its head came: the list that dropped the device keeps the earlier place.
        val mine = TestAccount(1, device = id(0x11))
        val theirs = mine.copy()
        val start = mine.head
        val own = mine.publish(listOf(id(0x12)))
        val left = theirs.replaceKey(id(0x13))
        val last = theirs.publish(listOf(id(0x14)))
        val pinned = ContactTrust.firstContact(start).offer(listOf(own), asked(5u)).pin
        assertEquals(own, pinned.head)
        val done = forked(listOf(start, left, last), ListPlaces(row(50), left.listHash, 6u), from = pinned).offer(listOf(last), row(100)).pin
        assertEquals(SenderDevice.Unknown, done.accepted(verified = false).sender(id(0x11), 75))
    }

    @Test fun aRemovalKeepsItsPlaceWhenThePinGoesBack() {
        val ana = TestAccount(1, device = id(0x11))
        val first = ana.head
        val second = ana.replaceKey(id(0x12))
        val pin = ContactTrust.firstContact(first).offer(listOf(second), row(100)).pin.accepted(verified = false)
        assertEquals(row(100), pin.removed[id(0x11)])
        val held = need(decide(pin, record, checked(first)).pin)
        expect(held.state == KeyState.Changed && held.pinnedKey == first.list.accountKey)
        assertEquals(row(100), decide(held, TrustEvent.Accept(second.listHash), checked(first)).pin?.removed?.get(id(0x11)))
    }

    @Test fun `a device that came and went after the held list keeps its row`() {
        val ana = TestAccount(1, device = id(0x11))
        val first = ana.head
        val second = ana.replaceKey(id(0x12))
        val third = ana.publish(listOf(id(0x13)))
        val fourth = ana.publish(removing = setOf(id(0x13)))
        val pin = ContactTrust.firstContact(first).offer(listOf(second), row(100)).pin.accepted(verified = false)
            .offer(listOf(third), row(110)).pin.offer(listOf(fourth), row(120)).pin
        val places = mapOf(id(0x11) to row(100), id(0x13) to row(120))
        assertEquals(places, pin.removed)
        val held = need(decide(pin, record, checked(first)).pin)
        expect(held.state == KeyState.Changed && held.head == first)
        assertEquals(places, decide(held, TrustEvent.Accept(fourth.listHash), checked(first)).pin?.removed)
    }

    @Test fun `a fork of the change that waits waits instead of it`() {
        val ana = TestAccount(1, device = id(0x11))
        val first = ana.head
        val other = ana.copy()
        val second = ana.replaceKey(id(0x12))
        val fork = other.replaceKey(id(0x13))
        val pin = ContactTrust.firstContact(first).markedVerified().offer(listOf(second), row(50)).pin
        assertEquals(second, pin.candidate?.head)
        assertEquals(TrustDecision.Need.FullChain, decide(pin, newList(fork, row(60))).need)
        val full = TrustEvidence(full = FetchedLists.Lists(listOf(first, fork)))
        val now = decide(pin, newList(fork, row(60), full))
        assertEquals("L17", now.row)
        assertEquals(ListOutcome.Changed(ChangePrompt.IdentityChanged), now.outcome)
        val held = need(now.pin)
        expect(held.state == KeyState.Changed && held.head == first && held.candidate?.head == fork && held.candidate?.wasVerified == true)
        // Both drop the first device: it left where the first change came.
        val accepted = need(decide(held, TrustEvent.Accept(fork.listHash)).pin)
        assertEquals(fork, accepted.head)
        assertEquals(mapOf(id(0x11) to row(50)), accepted.removed)
    }
}
