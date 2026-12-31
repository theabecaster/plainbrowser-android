package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows

/** The Swift TrustTests, name by name: chains of lists, pins, rollback, removed devices and replaced keys (protocol 5 and 6). */
open class TrustTests {
    protected open fun row(q: Int) = Place.Row(q.toULong(), 0u)
    private val shared = fixture("protocol-vectors.json")
    private val now = 1_796_342_400_000uL
    private val monthMs = 2_592_000_000uL
    private val weekMs = 604_800_000uL

    private fun vector(row: Row) = SignedDeviceList(row.hex("dl"), row.hex("sig"))
    private val v1 get() = vector(shared.row("device_list").row("v1"))
    private val v2 get() = vector(shared.row("device_list").row("v2"))
    private val v3 get() = vector(shared.row("device_list_rollback").row("v3"))
    private val deviceA2 get() = need(ID16.of(shared.row("device_list").row("device_a2").hex("device_id")))

    private fun ContactTrust.sender(device: ID16, queue: Int?, at: ULong = now) = senderDevice(device, queue?.let(::row), at)
    private fun trusted(key: Bytes32): SenderDevice = SenderDevice.Trusted(key)
    private fun entry(device: ID16, key: Bytes32, addedIn: Int) = DeviceList.Entry(device, key, addedIn.toULong())
    private fun newKey() = DeviceKey().publicKey

    @Test fun rollbackVector() {
        val trust = pinned(v1)
        assertEquals(KeyState.Tofu, trust.pin.state)
        assertEquals(refused(ListRefusal.MissingVersions(1u)), trust.offer(asked(now), v3))
        assertEquals(accepted(removed = listOf(deviceA2)), trust.offer(asked(now), v2, v3))
        val before = trust.pin
        assertEquals(refused(ListRefusal.ServerBehind), trust.offer(asked(now), v2))
        assertEquals(before, trust.pin)
        assertEquals(3uL, trust.pin.head.list.version)
    }

    @Test fun firstContactAndPassportCode() {
        val ana = TestAccount(1)
        val fingerprint = SafetyNumber.codeFingerprint(ana.key.publicKey)
        assertEquals(KeyState.Verified, ContactTrust.firstContact(ana.head, fingerprint).state)
        fun why(work: () -> Unit) = assertThrows<PinException> { work() }.error
        assertEquals(PinError.FingerprintMismatch, why { ContactTrust.firstContact(ana.head, SafetyNumber.codeFingerprint(AccountKey().publicKey)) })
        val forged = SignedDeviceList(ana.head.dl, ByteArray(64))
        assertEquals(PinError.BadSignature, why { ContactTrust.firstContact(forged) })
        assertEquals(PinError.BadSignature, why { ContactTrust.firstContact(forged, fingerprint) })
    }

    @Test fun aNewerListMustExtendTheChain() {
        val ana = TestAccount(1)
        val trust = pinned(ana.head)
        val d1 = ana.firstDevice
        val d2 = id(0x22)
        val first = ana.head
        val second = ana.publish(listOf(d2))
        assertEquals(accepted(listOf(d2)), trust.offer(row(4), second))
        assertEquals(ListOutcome.Unchanged, trust.offer(row(5), second))

        assertEquals(refused(ListRefusal.WrongAccount), trust.offer(row(6), TestAccount(2).head))
        fun signed(devices: List<DeviceList.Entry>, prev: SignedDeviceList = second) = SignedDeviceList.signing(
            DeviceList.of(ana.id, ana.key.publicKey, prev.list.version + 1u, prev.listHash, 9u, devices), ana.key,
        )
        val kept = second.list.devices
        val good = signed(kept + entry(id(0x33), newKey(), 3))
        assertEquals(refused(ListRefusal.BadSignature), trust.offer(row(6), SignedDeviceList(good.dl, second.sig)))
        val swapped = signed(listOf(entry(d1, newKey(), 1), need(second.list.device(d2))))
        assertEquals(refused(ListRefusal.KeptDeviceChanged), trust.offer(row(6), swapped))
        assertEquals(refused(ListRefusal.BadAddedIn), trust.offer(row(6), signed(kept + entry(id(0x33), newKey(), 2))))
        // The same version with other bytes, and a prev_hash that leads elsewhere.
        val other = signed(first.list.devices + entry(id(0x44), newKey(), 2), prev = first)
        assertEquals(refused(ListRefusal.Fork), trust.offer(row(6), other))
        assertEquals(refused(ListRefusal.Fork), trust.offer(row(6), signed(kept, prev = other)))
        expect(trust.pin.head == second && trust.pin.state == KeyState.Tofu)

        val third = ana.publish(removing = setOf(d2))
        assertEquals(accepted(removed = listOf(d2)), trust.offer(row(7), third))
        val back = signed(third.list.devices + entry(d2, newKey(), 4), prev = third)
        assertEquals(refused(ListRefusal.RemovedDeviceReturned), trust.offer(row(8), back))
    }

    @Test fun revocationTakesEffectAtAPlaceInTheQueue() {
        val ana = TestAccount(1)
        val d1 = ana.firstDevice
        val d2 = id(0x22)
        ana.publish(listOf(d2))
        val trust = pinned(ana.head)
        val key2 = ana.devices.getValue(d2).publicKey
        val third = ana.publish(removing = setOf(d2))

        // Learned from a 409: for sending at once, for receiving when the row comes.
        assertEquals(accepted(removed = listOf(d2)), trust.offer(asked(now), third))
        assertEquals(listOf(d1), trust.pin.sendDevices?.map { it.deviceID })
        assertEquals(trusted(key2), trust.pin.sender(d2, 10))
        assertEquals(SenderDevice.Unknown, trust.pin.sender(d2, null), "only the newest list counts outside of the queue")
        assertEquals(ListOutcome.Unchanged, trust.offer(row(12), third))
        assertEquals(row(12), trust.pin.removed[d2])
        assertEquals(trusted(key2), trust.pin.sender(d2, 11))
        assertEquals(SenderDevice.Unknown, trust.pin.sender(d2, 12))
        assertEquals(SenderDevice.Unknown, trust.pin.sender(d2, 13))
        assertEquals(key2, trust.pin.commitActorKey(d2, row(11), now))
        assertEquals(null, trust.pin.commitActorKey(d2, row(13), now))
        assertEquals(key2, trust.pin.historicalDeviceKey(d2))

        // A removal whose row never comes is final after 30 days.
        val late = pinned(v1)
        late.offer(asked(now), v2, v3)
        assertNotEquals(SenderDevice.Unknown, late.pin.sender(deviceA2, 99, now + monthMs - 1u))
        assertEquals(SenderDevice.Unknown, late.pin.sender(deviceA2, 99, now + monthMs))
        assertNotEquals(SenderDevice.Unknown, late.pin.sender(deviceA2, 99, now - monthMs - 1u), "a clock that went back")
    }

    @Test fun aLosingListShownByAHostileServerIsAForkThenChanged() {
        val ana = TestAccount(1)
        val first = ana.head
        val loser = ana.copy()
        val honest = ana.publish(listOf(id(0x22)))
        val hostile = loser.publish(listOf(id(0x66)))   // signed, lost at the server, never published
        val trust = pinned(first)
        assertEquals(accepted(listOf(id(0x22))), trust.offer(row(3), honest))
        assertEquals(refused(ListRefusal.Fork), trust.offer(asked(now), hostile))
        expect(trust.pin.state == KeyState.Tofu && trust.pin.head == honest)

        assertEquals(devicesChanged, trust.offerServerChain(asked(now), first, hostile))
        expect(trust.pin.state == KeyState.Changed && trust.pin.sendDevices == null && trust.pin.pinnedKey == ana.key.publicKey)
        assertEquals(SenderDevice.Candidate(loser.devices.getValue(id(0x66)).publicKey), trust.pin.sender(id(0x66), 9))
        assertEquals(SenderDevice.Unknown, trust.pin.sender(id(0x22), 9))
        trust.accept(verified = false)
        expect(trust.pin.state == KeyState.Tofu && trust.pin.head == hostile)
        expect(id(0x22) in trust.pin.removed)
        assertEquals(trusted(loser.devices.getValue(id(0x66)).publicKey), trust.pin.sender(id(0x66), 9))
        assertEquals(refused(ListRefusal.BadChain), pinned(first).offerServerChain(asked(now), hostile))
    }

    @Test fun keyReplacementNeedsAcceptAndTheOldKeyNeverReturns() {
        val ana = TestAccount(1)
        val old = ana.copy()
        val d1 = ana.firstDevice
        val trust = pinned(ana.head)
        val replaced = ana.replaceKey(id(0x77))
        assertEquals(identityChanged, trust.offer(row(20), replaced))
        expect(trust.pin.state == KeyState.Changed && trust.pin.pinnedKey == old.key.publicKey && trust.pin.sendDevices == null)
        assertEquals(null, trust.pin.commitActorKey(id(0x77), row(21), now))
        assertEquals(null, trust.pin.currentDeviceKey(d1))
        // Lists that go on from the change belong to the change, not to the pin.
        val next = ana.publish(listOf(id(0x78)))
        assertEquals(identityChanged, trust.offer(row(22), next))
        expect(trust.pin.knowsDevice(id(0x78)) && !trust.pin.knowsDevice(id(0x79)))
        trust.accept(verified = true)
        expect(trust.pin.state == KeyState.Verified && trust.pin.pinnedKey == ana.key.publicKey && trust.pin.head == next)
        assertEquals(row(20), trust.pin.removed[d1])
        assertNotEquals(SenderDevice.Unknown, trust.pin.sender(d1, 19))
        assertEquals(SenderDevice.Unknown, trust.pin.sender(d1, 20))
        assertEquals(null, trust.pin.currentDeviceKey(d1))
        assertEquals(ana.devices.getValue(id(0x77)).publicKey, trust.pin.currentDeviceKey(id(0x77)))
        // A list of the replaced key is refused for ever.
        val version = next.list.version + 1u
        val ofOldKey = SignedDeviceList.signing(
            DeviceList.of(ana.id, old.key.publicKey, version, next.listHash, 5u, listOf(DeviceList.Entry(id(0x79), newKey(), version))), old.key,
        )
        assertEquals(refused(ListRefusal.RetiredKey), trust.offer(row(30), ofOldKey))
        val stale = old.copy()
        stale.publish(listOf(id(0x7A)))
        assertEquals(refused(ListRefusal.RetiredKey), trust.offerServerChain(asked(now), old.head, stale.head))
        // A replacement brings exactly one device, and a new id.
        val key = AccountKey()
        val bad = SignedDeviceList.signing(DeviceList.of(ana.id, key.publicKey, 2u, old.head.listHash, 5u, listOf(entry(d1, newKey(), 2))), key)
        assertEquals(refused(ListRefusal.BadReplacement), pinned(old.head).offer(row(2), bad))
    }

    @Test fun theStoredPinReadsBackAsItWas() {
        val ana = TestAccount(1)
        val old = ana.copy()
        val d1 = ana.firstDevice
        val trust = pinned(ana.head)
        val replaced = ana.replaceKey(id(0x77))
        assertEquals(identityChanged, trust.offer(row(20), replaced))
        val waiting = stored(trust.pin)
        expect(waiting == trust.pin && waiting.state == KeyState.Changed)
        assertEquals(row(20), waiting.candidate?.places?.get(2u))
        trust.accept(verified = false)
        val back = stored(trust.pin)
        assertEquals(trust.pin, back)
        expect(back.state == KeyState.Tofu && back.pinnedKey == ana.key.publicKey && back.removed[d1] == row(20))
        assertEquals(listOf(id(0x77)), back.sendDevices?.map { it.deviceID })
        assertEquals(setOf(old.key.publicKey), back.retiredKeys)
        // The chain alone, offered again from its first list, would be a question again.
        assertEquals(identityChanged, pinned(old.head).offer(asked(0u), replaced))
        val chainAlone = StoredPin.ofChain(listOf(old.head, replaced), KeyState.Tofu, emptySet())
        expect(chainAlone.state == KeyState.Tofu && chainAlone.pinnedKey == ana.key.publicKey && chainAlone.retiredKeys == setOf(old.key.publicKey))
        assertNotEquals(SenderDevice.Unknown, chainAlone.sender(id(0x77), 30))
        assertEquals(SenderDevice.Unknown, chainAlone.sender(d1, 30))
        // One that does not agree with itself is refused.
        for ((what, wrong) in mapOf(
            "another pinned key" to back.copy(pinnedKey = old.key.publicKey),
            "another key of a device" to back.copy(knownDevices = back.knownDevices + (id(0x77) to newKey())),
            "the earlier key is not retired" to back.copy(retiredKeys = emptySet()),
        )) assertThrows<StoredPinException>(what) { stored(wrong) }
    }

    @Test fun aForkCandidateWithAReusedDeviceIdIsStored() {
        val ana = TestAccount(1)
        val trust = pinned(ana.head)
        val list = DeviceListBuilder.first(ana.id, ana.key.publicKey, DeviceListBuilder.NewDevice(ana.firstDevice, newKey()), nowMs = 9u)
        assertEquals(devicesChanged, trust.offerServerChain(asked(now), SignedDeviceList.signing(list, ana.key)))
        assertEquals(trust.pin, stored(trust.pin))
    }

    @Test fun aRemovalLearnedTwiceSettlesAtItsRow() {
        val ana = TestAccount(1)
        val d1 = ana.firstDevice
        ana.publish(listOf(id(0x21)))
        val trust = pinned(ana.head)
        val removing = ana.publish(removing = setOf(d1))
        assertEquals(accepted(removed = listOf(d1)), trust.offer(asked(now), removing))
        assertEquals(asked(now), trust.pin.removed[d1])
        val before = trust.pin
        assertEquals(ListOutcome.Unchanged, trust.offer(row(40), removing))
        assertNotEquals(before, trust.pin)
        assertEquals(row(40), trust.pin.removed[d1])
        assertEquals(asked(now), before.removed[d1], "a pin is a value")
        assertEquals(row(40), stored(trust.pin).removed[d1])
    }

    @Test fun candidateRemovalsKeepTheirQueuePositions() {
        val ana = TestAccount(1)
        val d1 = ana.firstDevice
        val trust = pinned(ana.head)
        val second = ana.replaceKey(id(0x77))
        assertEquals(identityChanged, trust.offer(asked(now), second))
        assertEquals(ListOutcome.Unchanged, trust.offer(row(20), second))
        trust.accept(verified = false)
        assertEquals(row(20), trust.pin.removed[d1])
        assertNotEquals(SenderDevice.Unknown, trust.pin.sender(d1, 19))
        assertEquals(SenderDevice.Unknown, trust.pin.sender(d1, 21))
    }

    @Test fun candidateChainRemovalsUseEachRowsPosition() {
        val ana = TestAccount(1)
        val trust = pinned(ana.head)
        val second = ana.replaceKey(id(0x77))
        val third = ana.publish(listOf(id(0x78)))
        val fourth = ana.publish(removing = setOf(id(0x77)))
        assertEquals(identityChanged, trust.offer(row(20), second))
        assertEquals(identityChanged, trust.offer(row(25), third))
        assertEquals(identityChanged, trust.offer(row(30), fourth))
        trust.accept(verified = false)
        assertEquals(row(30), trust.pin.removed[id(0x77)])
        assertNotEquals(SenderDevice.Unknown, trust.pin.sender(id(0x77), 29))
        assertEquals(SenderDevice.Unknown, trust.pin.sender(id(0x77), 30))
        assertEquals(fourth, trust.pin.head)
    }

    @Test fun pendingAndForkCandidateRemovalsKeepTheirOwnPositions() {
        val ana = TestAccount(1)
        val d1 = ana.firstDevice
        val trust = pinned(ana.head)
        val second = ana.replaceKey(id(0x77))
        val third = ana.publish(listOf(id(0x78)))
        trust.offer(asked(now), second)
        trust.offer(row(30), third)
        trust.accept(verified = false)
        assertEquals(asked(now), trust.pin.removed[d1])

        // In a fork that goes on while it waits, a device leaves at the later list that drops it, and the old chain's where the fork came.
        val ben = TestAccount(2)
        val b1 = ben.head
        val hostile = ben.copy()
        val honest = ben.publish(listOf(id(0x22)))
        val h2 = hostile.publish(listOf(id(0x66)))
        val t = pinned(b1)
        t.offer(row(3), honest)
        assertEquals(devicesChanged, t.offerServerChain(row(20), b1, h2))
        val h3 = hostile.publish(removing = setOf(id(0x66)))
        assertEquals(devicesChanged, t.offer(row(30), h3))
        t.accept(verified = false)
        assertEquals(row(20), t.pin.removed[id(0x22)])
        assertEquals(row(30), t.pin.removed[id(0x66)])
    }

    @Test fun historyWalksBackByHashAcrossKeys() {
        val ana = TestAccount(1)
        val first = ana.head
        val d1 = ana.firstDevice
        val second = ana.replaceKey(id(0x77))
        val third = ana.publish(listOf(id(0x78)))
        val trust = ContactTrust.firstContact(third)
        assertEquals(null, trust.historicalDeviceKey(d1))
        assertEquals(null, trust.withHistory(listOf(first)), "not linked to the third")
        val longer = need(trust.withHistory(listOf(first, second)))
        assertEquals(first.list.devices[0].deviceKey, longer.historicalDeviceKey(d1))
        assertEquals(first.list.devices[0].deviceKey, longer.bootstrapDeviceKey(d1))
        assertEquals(null, longer.heldForReview(asked(now)).bootstrapDeviceKey(d1))
        // A change waits, and what it is was lost.
        assertEquals(null, longer.heldAsChanged().bootstrapDeviceKey(d1))
        assertEquals(SenderDevice.Unknown, longer.sender(d1, 1), "history is for old commits, never for envelopes")
        assertEquals(refused(ListRefusal.ServerBehind), Pinned(longer).offer(asked(now), second))
        assertEquals(longer, stored(longer))
    }

    @Test fun enrollmentListOfAReturningPhone() {
        val me = TestAccount(1)
        val old = me.firstDevice
        val other = id(0x22)
        val gone = id(0x33)
        me.publish(listOf(other, gone))
        val server = me.head
        val own = pinned(server)
        own.offer(row(3), me.publish(removing = setOf(gone)))
        // The server went back to the list that still has the removed one.
        val new = DeviceListBuilder.NewDevice(id(0x99), newKey())
        val list = DeviceListBuilder.enrollment(server, new, old, own.pin.removed.keys, nowMs = now)
        assertEquals(listOf(other, id(0x99)), list.devices.map { it.deviceID })
        expect(list.version == server.list.version + 1u && list.prevHash == server.listHash)

        val full = TestAccount(2)
        full.publish(listOf(id(1), id(2), id(3), id(4)))
        val tooMany = assertThrows<DeviceListBuildException> { DeviceListBuilder.enrollment(full.head, new, null, emptySet(), nowMs = 1u) }
        assertEquals(DeviceListBuildError.TooManyDevices, tooMany.error)
        val replaced = assertDoesNotThrow<DeviceList> { DeviceListBuilder.enrollment(full.head, new, null, emptySet(), replacing = id(4), nowMs = 1u) }
        expect(replaced.devices.size == 5 && replaced.device(id(4)) == null)
        val single = TestAccount(3)
        val empty = assertThrows<DeviceListBuildException> { DeviceListBuilder.next(single.head, removing = setOf(single.firstDevice), nowMs = 1u) }
        assertEquals(DeviceListBuildError.WouldBeEmpty, empty.error)
    }

    @Test fun ownChainBehindIsAdoptedWithoutAPrompt() {
        val me = TestAccount(1)
        val first = me.head
        val own = pinned(first)
        own.offer(row(2), me.publish(listOf(id(0x22))))
        val adopted = need(own.pin.adoptingOwnChain(listOf(first)))
        expect(adopted.head == first && adopted.state == KeyState.Tofu && id(0x22) in adopted.removed)
        assertEquals(null, adopted.adoptingOwnChain(listOf(TestAccount(1).head)), "a chain of another key")
        assertEquals(null, own.pin.adoptingOwnChain(emptyList()))
        assertEquals(null, own.pin.adoptingOwnChain(listOf(me.head)), "not from the first list")
    }

    private fun prekey(account: ID16, device: ID16, key: DeviceKey, start: ULong, listVersion: ULong = 1u) =
        SignedPrekey.signing(Prekey(account, device, listVersion, PrekeyPrivate().publicKey, start), key)

    @Test fun prekeySelectionWindowsAndDeletion() {
        val ana = TestAccount(1)
        val device = ana.head.list.devices[0]
        val dk = ana.devices.getValue(device.deviceID)
        fun prekey(start: ULong, listVersion: ULong = 1u, key: DeviceKey = dk, account: ID16 = ana.id) = prekey(account, device.deviceID, key, start, listVersion)
        val current = prekey(now - 1000u)
        val next = prekey(now - 1000u + weekMs)
        fun select(vararg offered: SignedPrekey, at: ULong = now) = PrekeyRules.select(offered.toList(), device, ana.id, 1u, at)
        assertEquals(PrekeyChoice.Use(current), select(next, current))
        assertEquals(PrekeyChoice.Use(next), select(current, next, at = now + weekMs))
        assertEquals(PrekeyChoice.NoCurrentPrekey, select(next))
        assertEquals(PrekeyChoice.NoCurrentPrekey, select(prekey(now - 1000u, key = DeviceKey())))
        assertEquals(PrekeyChoice.NoCurrentPrekey, select(prekey(now - 1000u, account = id(9))))
        assertEquals(PrekeyChoice.NeedNewerList, select(prekey(now - 1000u, listVersion = 2u)))

        assertEquals((0uL..4uL).map { now + it * weekMs }, PrekeyRules.windowsToCreate(emptyList(), now))
        val held = listOf(current.prekey, next.prekey)
        assertEquals((2uL..4uL).map { now - 1000u + it * weekMs }, PrekeyRules.windowsToCreate(held, now))
        assertEquals(now + 3u * weekMs, PrekeyRules.windowsToCreate(held, now + 3u * weekMs).first())

        val hardMs = 2_595_600_000uL
        val mine = listOf(PrekeyRules.Held(id(1), now), PrekeyRules.Held(id(2), now), PrekeyRules.Held(id(3), now - hardMs))
        val retired = listOf(PrekeyRules.Retired(id(1), 17u), PrekeyRules.Retired(id(2), 18u))
        assertEquals(listOf(id(1), id(3)), PrekeyRules.deletable(mine, retired, 17u, now))
        assertEquals(emptyList<ID16>(), PrekeyRules.deletable(mine, retired, 16u, now - 1u))
    }

    @Test fun prekeySelectionAllowsASlowClockWithinTheAllowance() {
        val ana = TestAccount(1)
        val device = ana.head.list.devices[0]
        val minute = 60_000uL
        val allowance = 600_000uL
        fun prekey(start: ULong) = prekey(ana.id, device.deviceID, ana.devices.getValue(device.deviceID), start)
        fun select(vararg offered: SignedPrekey, at: ULong, allowance: ULong = 600_000u) =
            PrekeyRules.select(offered.toList(), device, ana.id, 1u, at, allowance)
        val first = prekey(now)
        val second = prekey(now + weekMs)
        assertEquals(PrekeyChoice.Use(first), select(second, first, at = now - 5u * minute), "5 minutes slow")
        assertEquals(PrekeyChoice.NoCurrentPrekey, select(first, at = now - 5u * minute, allowance = 0u), "the server's time is known")
        assertEquals(PrekeyChoice.Use(first), select(second, first, at = now + 5u * minute), "5 minutes fast")
        assertEquals(PrekeyChoice.Use(first), select(first, at = now - allowance))
        assertEquals(PrekeyChoice.NoCurrentPrekey, select(first, at = now - allowance - 1u))
        val early = prekey(now + 2u * minute)
        val late = prekey(now + 4u * minute)
        assertEquals(PrekeyChoice.Use(early), select(late, early, at = now))
        assertEquals(PrekeyChoice.Use(early), select(early, late, at = now))
        assertEquals(PrekeyChoice.NoCurrentPrekey, select(prekey(now - weekMs), at = now + minute), "over")
        assertEquals(PrekeyChoice.NoCurrentPrekey, select(prekey(now - weekMs), at = now + minute, allowance = ULong.MAX_VALUE), "over, however slow the clock")
        val current = prekey(now - 1000u)
        assertEquals(PrekeyChoice.Use(current), select(prekey(now + 2u * minute), current, at = now))
    }

    @Test fun `a list of a retired key is refused for its key, not fetched as a fork`() {
        val ana = TestAccount(1, device = id(0x11))
        val first = ana.head
        val old = ana.copy()
        val pin = ContactTrust.firstContact(first).offer(listOf(ana.replaceKey(id(0x12))), row(10)).pin.accepted(verified = false)
        old.publish(listOf(id(0x13)))
        val third = old.publish(listOf(id(0x14)))
        assertEquals(Offered(pin, refused(ListRefusal.RetiredKey)), pin.offer(listOf(third), row(20)))
    }

    @Test fun `earlier lists are read only when their own key signed them`() {
        val ana = TestAccount(1, device = id(0x11))
        val first = ana.head
        val forged = SignedDeviceList(first.dl, ByteArray(64) { 1 })
        fun second(after: SignedDeviceList) =
            SignedDeviceList.signing(DeviceListBuilder.next(after, listOf(DeviceListBuilder.NewDevice(id(0x12), DeviceKey().publicKey)), emptySet(), nowMs = 2u), ana.key)
        assertEquals(listOf(first), ContactTrust.firstContact(second(first)).withHistory(listOf(first))?.history)
        assertEquals(null, ContactTrust.firstContact(second(forged)).withHistory(listOf(forged)))
    }

    @Test fun `nothing is sealed to an account that is gone`() {
        val pin = ContactTrust.firstContact(TestAccount(1, device = id(0x11)).head)
        assertEquals(listOf(id(0x11)), pin.sendDevices?.map { it.deviceID })
        assertEquals(null, pin.markedDeleted().sendDevices)
    }
}

fun stored(pin: ContactTrust): ContactTrust = StoredPin.decode(StoredPin.encode(pin))
