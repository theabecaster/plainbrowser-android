package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Who gets a message, and who gets one again: the last two of the iPhone's `TrustTests`, and the cases of plan 05, MS-022 and MS-027. */
class AudienceTests {
    private val now = 1_796_342_400_000uL
    private val day = MessagesRules.dayMs
    private val ana = TestAccount(1, id(0x11))
    private val ben = TestAccount(2, id(0x21)).also { it.publish(adding = listOf(id(0x22))) }
    private val cat = TestAccount(3, id(0x31))
    private val people = listOf(ana, ben, cat)
    private val trust = people.associate { it.id to ContactTrust.firstContact(it.head) }.toMutableMap()

    /** What the server offers of each device: null for nothing at all. The windows of the others hold [now]. */
    private val offers = HashMap<ID16, AudiencePlanner.Offered?>()
    private val dormant = AudiencePlanner.Offered(dormant = true, prekeys = emptyList())

    private fun prekey(owner: TestAccount, device: ID16, start: ULong = now - 5u, listVersion: ULong = 1u) =
        SignedPrekey.signing(Prekey(owner.id, device, listVersion, PrekeyPrivate().publicKey, start), owner.devices.getValue(device))
    private fun offered(vararg prekeys: SignedPrekey) = AudiencePlanner.Offered(false, prekeys.toList())
    private fun offer(account: ID16, device: ID16) =
        if (device in offers) offers[device] else people.first { it.id == account }.let { offered(prekey(it, device)) }

    private fun plan(members: List<ID16> = listOf(cat.id, ben.id, ana.id), allowance: ULong = 0u) =
        AudiencePlanner.plan(members, ana.id, trust::get, ::offer, now, allowance)
    private fun audience(members: List<ID16> = listOf(cat.id, ben.id, ana.id), allowance: ULong = 0u) = (plan(members, allowance) as AudiencePlan.Ready).audience
    private fun Audience.devices() = targets.map { it.device }

    private fun later(owner: TestAccount, device: ID16, minutes: Int = 20) = offered(prekey(owner, device, now + minutes.toULong() * 60_000u))

    @Test fun aMemberWithNoUsablePrekeyIsWaitedFor() {
        // Ben's only windows start 20 minutes ahead of the sender's clock.
        for (d in listOf(id(0x21), id(0x22))) offers[d] = later(ben, d)
        val plan = audience(listOf(ana.id, ben.id), MessagesRules.prekeyClockAllowanceMs)
        assertEquals(listOf(ben.id), plan.waiting)
        assertEquals(listOf(id(0x11)), plan.devices())
        // Within the allowance it is sealed to.
        offers[id(0x21)] = later(ben, id(0x21), 10)
        audience(listOf(ana.id, ben.id), MessagesRules.prekeyClockAllowanceMs).let { assertEquals(emptyList<ID16>() to listOf(id(0x11), id(0x21)), it.waiting to it.devices()) }
    }

    @Test fun audienceExcludesChangedAccountsAndSkipsDormantDevices() {
        offers[id(0x22)] = AudiencePlanner.Offered(true, listOf(prekey(ben, id(0x22))))
        val all = audience()
        assertEquals(listOf(id(0x11), id(0x21), id(0x31)), all.devices())
        assertEquals(listOf(ana.id, ben.id, cat.id), all.targets.map { it.account })
        expect(all.excluded.isEmpty() && all.waiting.isEmpty())
        for (t in all.targets) assertEquals(t.device, t.prekey.prekey.deviceID)
        // Cat has a new key: left out until somebody accepts it. Nothing is sealed to an account that is gone.
        trust[cat.id] = trust.getValue(cat.id).offer(listOf(cat.replaceKey(id(0x77))), row(1)).pin
        trust[ben.id] = trust.getValue(ben.id).markedDeleted()
        audience().let { assertEquals(listOf(ana.id) to listOf(cat.id), it.targets.map { t -> t.account } to it.excluded) }
        assertEquals(AudiencePlan.NeedList(id(9)), plan(listOf(cat.id, ben.id, ana.id, id(9))))
        // Gone and changed: gone, so it is not named as left out.
        trust[cat.id] = trust.getValue(cat.id).markedDeleted()
        assertEquals(emptyList<ID16>(), audience().excluded)
    }

    @Test fun `one device that is reached is enough of an account`() {
        offers[id(0x22)] = later(ben, id(0x22))
        audience().let { assertEquals(emptyList<ID16>() to listOf(id(0x11), id(0x21), id(0x31)), it.waiting to it.devices()) }
        // None is reached, and the ones that are away or have nothing are not waited for.
        offers[id(0x21)] = dormant
        assertEquals(listOf(ben.id), audience().waiting)
        offers[id(0x22)] = null
        audience().let { assertEquals(emptyList<ID16>() to listOf(id(0x11), id(0x31)), it.waiting to it.devices()) }
        // A device without a prekey is one that is not ready.
        offers[id(0x21)] = offered()
        assertEquals(listOf(ben.id), audience().waiting)
        // One's own devices never make a message wait.
        offers[id(0x11)] = later(ana, id(0x11))
        assertEquals(listOf(ben.id), audience().waiting)
    }

    @Test fun `a newer list and a change of one's own stop the plan`() {
        offers[id(0x31)] = offered(prekey(cat, id(0x31), listVersion = 2u))
        assertEquals(AudiencePlan.NeedNewerList(cat.id), plan())
        trust[ana.id] = trust.getValue(ana.id).heldAsChanged()
        assertEquals(AudiencePlan.NeedList(ana.id), plan())
        assertEquals(listOf(emptyList<SealTarget>(), emptyList<ID16>(), emptyList<ID16>()), audience(emptyList()).let { listOf(it.targets, it.excluded, it.waiting) })
    }

    @Test fun `a plan stays as it was`() {
        val plan = audience()
        for (list in listOf(plan.targets, plan.excluded, plan.waiting, offered(prekey(ana, id(0x11))).prekeys)) assertThrows<UnsupportedOperationException> { (list as MutableList<*>).clear() }
        assertEquals(listOf("Audience", "SealTarget", "Offered", "Ready"), listOf(plan, plan.targets[0], dormant, plan()).map { it.toString() })
    }

    // Again

    @Test fun `a message is asked for again three times in a week`() {
        fun request(attempts: Int, last: ULong?, first: ULong = now, at: ULong) = ResendRules.request(attempts, last, first, at)
        assertEquals(ResendRequest.Send, request(0, null, at = now))
        assertEquals(ResendRequest.Wait(now + day), request(1, now, at = now + 1u))
        assertEquals(ResendRequest.Wait(now + day), request(1, now, at = now + day - 1u))
        assertEquals(ResendRequest.Send, request(1, now, at = now + day))
        assertEquals(ResendRequest.Send, request(2, now + day, at = now + 2u * day))
        assertEquals(ResendRequest.GiveUp, request(3, now, at = now + 2u * day))
        assertEquals(ResendRequest.Send, request(1, now, at = now + 7u * day - 1u))
        assertEquals(ResendRequest.GiveUp, request(1, now, at = now + 7u * day))
        // Given up for good, not for a day.
        assertEquals(ResendRequest.GiveUp, request(3, now, at = now + 1u))
        // A clock that went back, and one at the end of the numbers.
        assertEquals(ResendRequest.Send, request(0, null, at = 0u))
        assertEquals(ResendRequest.Wait(now + day), request(1, now, at = 0u))
        val end = ULong.MAX_VALUE
        assertEquals(ResendRequest.Wait(end), request(1, end - 10u, first = end - 10u, at = end - 1u))
    }

    @Test fun `only a device that was sealed to gets an answer`() {
        val pin = trust.getValue(ana.id)
        fun may(device: ID16 = id(0x11), of: ContactTrust = pin, answers: Int = 0, gone: Boolean = false, at: ULong = now, audience: Set<ID16> = setOf(id(0x11))) =
            ResendRules.mayAnswer(device, of, audience, now, at, gone, answers)
        expect(may() && may(answers = 2) && may(at = now + 7u * day) && may(at = 0u))
        expect(!may(id(0x55)) && !may(answers = 3) && !may(gone = true) && !may(at = now + 7u * day + 1u))
        expect(!may(cat.firstDevice, trust.getValue(cat.id)))
        // Sealed to then, and removed since; or its account changed, or is gone.
        val without = ana.copy().also { it.publish(adding = listOf(id(0x12)), removing = setOf(id(0x11))) }
        expect(!may(of = pin.offer(listOf(without.head), row(1)).pin))
        expect(!may(of = pin.heldAsChanged()) && !may(of = pin.markedDeleted()))
    }
}
