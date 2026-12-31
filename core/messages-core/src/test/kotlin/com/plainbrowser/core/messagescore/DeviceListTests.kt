package com.plainbrowser.core.messagescore

import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.assertTimeout

/** Device lists, prekeys and safety numbers: those parts of the Swift KeysAndBytesTests and StrictRulesTests, and the cases of the pinned code. */
class DeviceListTests {
    private val shared = fixture("protocol-vectors.json")
    private val list = shared.row("device_list")
    private fun key(row: Row, name: String): Bytes32 = need(Bytes32.of(row.hex(name)))
    private fun idOf(row: Row, name: String): ID16 = need(ID16.of(row.hex(name)))
    private fun signed(row: Row) = SignedDeviceList(row.hex("dl"), row.hex("sig"))
    private fun flipped(bytes: ByteArray, at: Int) = bytes.clone().also { it[at] = (it[at].toInt() xor 1).toByte() }

    @Test fun deviceListVector() {
        val a1 = list.row("device_a1")
        val a2 = list.row("device_a2")
        val account = AccountKey(Secret.owning(list.hex("account_key_seed")))
        assertEquals(key(list, "account_key"), account.publicKey)
        assertEquals(key(a1, "device_key"), DeviceKey(Secret.owning(a1.hex("device_key_seed"))).publicKey)

        val v1 = signed(list.row("v1"))
        expect(v1.isSignedByOwnKey)
        assertEquals(list.row("v1").text("list_hash"), v1.listHash.hex)
        expect(v1.list.version == 1uL && v1.list.prevHash.isZero && v1.list.devices.size == 1)
        assertEquals(idOf(a1, "device_id"), v1.list.devices[0].deviceID)
        // The same bytes from the fields.
        val entry = DeviceList.Entry(idOf(a1, "device_id"), key(a1, "device_key"), 1u)
        val rebuilt = DeviceList.of(idOf(list, "account_id"), account.publicKey, 1u, Bytes32.zero, v1.list.issuedAt, listOf(entry))
        assertArrayEquals(list.row("v1").hex("dl"), rebuilt.encoded())

        val v2 = signed(list.row("v2"))
        expect(v2.isSignedByOwnKey)
        assertEquals(list.row("v2").text("list_hash"), v2.listHash.hex)
        assertEquals(v1.listHash, v2.list.prevHash)
        assertEquals(listOf(idOf(a1, "device_id"), idOf(a2, "device_id")), v2.list.devices.map { it.deviceID })
        assertEquals(listOf(1uL, 2uL), v2.list.devices.map { it.addedIn })
        assertArrayEquals(v2.dl, v2.list.encoded())

        val ours = SignedDeviceList.signing(v2.list, account)
        expect(ours.isSignedByOwnKey && ours.dl.contentEquals(v2.dl))
        refuses(CanonicalError.BadValue) { SignedDeviceList.signing(v2.list, AccountKey()) }
        expect(!SignedDeviceList(v1.dl, flipped(v1.sig, 10)).isSignedByOwnKey)
        expect(!SignedDeviceList(flipped(v1.dl, 25), v1.sig).isSignedByOwnKey)
    }

    @Test fun deviceListParserIsStrict() {
        val good = list.row("v2").hex("dl")
        refuses(CanonicalError.TrailingBytes) { DeviceList.parse(good + 0) }
        refuses(CanonicalError.Truncated) { DeviceList.parse(good.copyOf(good.size - 1)) }
        refuses(CanonicalError.BadLabel) { DeviceList.parse(flipped(good, 1)) }
        val parsed = DeviceList.parse(good)
        val (a, b) = parsed.devices
        fun raw(vararg entries: DeviceList.Entry, version: ULong = 2u, prev: Bytes32 = parsed.prevHash) = ByteWriter().apply {
            label("plain.devicelist.v1"); id(parsed.accountID); b32(parsed.accountKey); u64(version); b32(prev); u64(parsed.issuedAt); u8(entries.size)
            for (e in entries) { id(e.deviceID); b32(e.deviceKey); u64(e.addedIn) }
        }.data
        assertArrayEquals(good, DeviceList.parse(raw(a, b)).encoded())
        refuses(CanonicalError.Unsorted) { DeviceList.parse(raw(b, a)) }
        refuses(CanonicalError.Unsorted) { DeviceList.parse(raw(a, a)) }
        refuses(CanonicalError.BadCount) { DeviceList.parse(raw()) }
        refuses(CanonicalError.BadCount) { DeviceList.parse(raw(*Array(6) { DeviceList.Entry(id(it), a.deviceKey, 1u) })) }
        refuses(CanonicalError.BadValue) { DeviceList.parse(raw(a, version = 0u)) }
        refuses(CanonicalError.BadValue, "version 1 with a previous hash") { DeviceList.parse(raw(a, version = 1u)) }
        refuses(CanonicalError.BadValue) { DeviceList.parse(raw(DeviceList.Entry(a.deviceID, a.deviceKey, 3u))) }
        refuses(CanonicalError.BadLength) { SignedDeviceList(good, ByteArray(63)) }
        refuses(CanonicalError.BadLength, "the signature comes first") { SignedDeviceList(ByteArray(0), ByteArray(65)) }
    }

    @Test fun rollbackVectorParses() {
        val row = shared.row("device_list_rollback").row("v3")
        val v3 = signed(row)
        expect(v3.isSignedByOwnKey && v3.list.version == 3uL)
        assertEquals(row.text("list_hash"), v3.listHash.hex)
        assertEquals(list.row("v2").text("list_hash"), v3.list.prevHash.hex)
        assertEquals(listOf(idOf(list.row("device_a1"), "device_id")), v3.list.devices.map { it.deviceID })
    }

    @Test fun prekeyVector() {
        val p = shared.row("prekey")
        val private = PrekeyPrivate(Secret.owning(p.hex("prekey_private")))
        assertEquals(key(p, "prekey_pub"), private.publicKey)
        assertEquals(idOf(p, "prekey_id"), private.prekeyID)
        val signed = SignedPrekey(p.hex("pk"), p.hex("sig"))
        expect(signed.isSignedBy(key(p, "device_key")))
        expect(!signed.isSignedBy(key(list.row("device_a1"), "device_key")))
        assertEquals(idOf(p, "prekey_id"), signed.prekey.prekeyID)
        assertEquals(p.number("not_before") to p.number("not_after"), signed.prekey.notBefore to signed.prekey.notAfter)
        val rebuilt = Prekey(idOf(p, "account_id"), idOf(p, "device_id"), p.number("list_version"), private.publicKey, p.number("not_before"))
        assertArrayEquals(signed.pk, rebuilt.encoded())
        val device = DeviceKey(Secret.owning(p.hex("device_key_seed")))
        expect(SignedPrekey.signing(rebuilt, device).isSignedBy(device.publicKey))
        refuses(CanonicalError.BadValue, "the window is exactly 7 days") { Prekey.parse(flipped(signed.pk, signed.pk.size - 1)) }
        refuses(CanonicalError.TrailingBytes) { Prekey.parse(signed.pk + 0) }
        expect(signed.prekey.contains(p.number("not_before")) && !signed.prekey.contains(p.number("not_after")))
        refuses(CanonicalError.BadLength) { SignedPrekey(signed.pk, ByteArray(63)) }
        refuses(CanonicalError.BadValue, "a window past the end of time") { Prekey(id(1), id(2), 1u, Bytes32.zero, ULong.MAX_VALUE - 5u) }
        assertEquals(ULong.MAX_VALUE, Prekey(id(1), id(2), 1u, Bytes32.zero, ULong.MAX_VALUE - 604_800_000u).notAfter)
    }

    @Test fun safetyNumberVector() {
        val s = shared.row("safety_number")
        val a = idOf(s, "account_a")
        val b = idOf(s, "account_b")
        val keyA = key(s, "account_key_a")
        val keyB = key(s, "account_key_b")
        assertEquals(s.text("fingerprint_a"), SafetyNumber.fingerprint(a, keyA))
        assertEquals(s.text("fingerprint_b"), SafetyNumber.fingerprint(b, keyB))
        assertEquals(s.text("safety_number"), SafetyNumber.number(a, keyA, b, keyB))
        assertEquals(s.text("safety_number"), SafetyNumber.number(b, keyB, a, keyA))
        assertEquals(s.text("code_fingerprint_a_base64url"), SafetyNumber.codeFingerprint(keyA))
    }

    @Test fun `more safety numbers of the iPhone`() = vectors("safety-more.json") { file ->
        assertEquals(5, file.rows("cases").size)
        file.each("cases") {
            val a = idOf(it, "account_a")
            val b = idOf(it, "account_b")
            val keyA = key(it, "key_a")
            assertEquals(it.text("fingerprint_a"), SafetyNumber.fingerprint(a, keyA))
            assertEquals(it.text("fingerprint_b"), SafetyNumber.fingerprint(b, key(it, "key_b")))
            assertEquals(it.text("number"), SafetyNumber.number(a, keyA, b, key(it, "key_b")))
            assertEquals(it.text("k_a"), SafetyNumber.codeFingerprint(keyA))
        }
    }

    @Test fun `the fingerprints of codes, as the iPhone writes them`() = vectors("key-fingerprint.json") { file ->
        assertEquals(6, file.rows("cases").size)
        file.each("cases") { assertEquals(it.text("k"), SafetyNumber.codeFingerprint(key(it, "account_key"))) }
    }

    @Test fun `a prekey is chosen as the iPhone chooses it`() = vectors("prekey-cases.json") { file ->
        val account = idOf(file, "account")
        val device = DeviceList.Entry(idOf(file, "device"), key(file, "device_key"), 1u)
        val rows = file.row("prekeys")
        val prekeys = rows.names().toList().associateWith { name ->
            val row = rows.row(name)
            SignedPrekey(row.hex("pk"), row.hex("sig")).also {
                assertEquals(row.text("prekey_id"), it.prekey.prekeyID.hex, name)
                assertEquals(row.number("not_before") to row.number("not_after"), it.prekey.notBefore to it.prekey.notAfter, name)
                assertEquals(row.number("list_version"), it.prekey.listVersion, name)
                assertArrayEquals(it.pk, it.prekey.encoded(), name)
                row.done()
            }
        }
        rows.done()
        assertEquals(7, prekeys.size)
        file.each("selections") { row ->
            val offered = row.texts("offered").map(prekeys::getValue)
            val said = when (val choice = PrekeyRules.select(offered, device, account, 2u, row.number("now"), row.number("ahead_allowance"))) {
                is PrekeyChoice.Use -> prekeys.entries.single { it.value === choice.prekey }.key
                PrekeyChoice.NeedNewerList -> "none, needNewerList"
                PrekeyChoice.NoCurrentPrekey -> "none, noCurrentPrekey"
            }
            assertEquals(row.text("is"), said, row.toString())
        }
        file.each("refused") { row -> refuses(errorNamed(row.text("error")), row.text("name")) { Prekey.parse(row.hex("pk")) } }
        file.each("windows") { row ->
            val existing = row.numbers("has").map { Prekey(account, device.deviceID, 1u, Bytes32.zero, it) }
            assertEquals(row.numbers("is"), PrekeyRules.windowsToCreate(existing, row.number("now")), row.text("name"))
        }
        val held = file.rows("held").map { row -> PrekeyRules.Held(idOf(row, "id"), row.number("not_after")).also { row.done() } }
        file.each("deletable") { row ->
            assertEquals("the third, at row 10", row.text("retired"))
            val retired = listOf(PrekeyRules.Retired(held[2].id, 10u))
            assertEquals(row.texts("is"), PrekeyRules.deletable(held, retired, row.number("queue_committed"), row.number("now")).map { it.hex }, row.toString())
        }
        checkSignatures(file, prekeys.values.map { hexOf(it.sig) })
    }

    /** 200,000 of each: a search through a list for each one takes far longer. */
    @Tag("timing")
    @Test fun `many prekeys to delete are found fast, in the order they are held`() {
        val held = (0..<200_000).map { PrekeyRules.Held(ID16(1u, 1_000_000uL - it.toULong()), ULong.MAX_VALUE) }
        val retired = (0..<200_000).map { PrekeyRules.Retired(ID16(2u, it.toULong()), 1u) } + listOf(PrekeyRules.Retired(held[7].id, 1u), PrekeyRules.Retired(held[3].id, 1u))
        val found = assertTimeout(java.time.Duration.ofSeconds(2)) { PrekeyRules.deletable(held, retired, 1u, 0u) }
        assertEquals(listOf(held[3].id, held[7].id), found)
    }

    @Test fun `windows end where time does`() {
        assertEquals(emptyList<ULong>(), PrekeyRules.windowsToCreate(emptyList(), ULong.MAX_VALUE))
        assertEquals(listOf(ULong.MAX_VALUE - 604_800_000u), PrekeyRules.windowsToCreate(emptyList(), ULong.MAX_VALUE - 604_800_000u))
    }

    @Test fun `past the last version there is no next list`() {
        val last = TestAccount(1).run {
            val list = DeviceList.of(id, key.publicKey, ULong.MAX_VALUE, Bytes32.zero, 1u, head.list.devices)
            SignedDeviceList.signing(list, key)
        }
        refuses(CanonicalError.BadValue) { DeviceListBuilder.next(last, listOf(DeviceListBuilder.NewDevice(id(9), Bytes32.zero)), nowMs = 1u) }
        refuses(CanonicalError.BadValue) { DeviceListBuilder.replacement(last, Bytes32.zero, DeviceListBuilder.NewDevice(id(9), Bytes32.zero), nowMs = 1u) }
    }

    /** Whatever comes, a list or a prekey is read back to the very same bytes or refused with [CanonicalException]. */
    @Test fun `changed and random bytes are refused or read exactly`() {
        val random = Random(20261227)
        val goods = listOf(list.row("v1").hex("dl"), list.row("v2").hex("dl"), shared.row("prekey").hex("pk"))
        var read = 0
        repeat(60_000) { n ->
            val good = goods[n % 3]
            val bytes = when (random.nextInt(4)) {
                0 -> good.copyOf(random.nextInt(good.size + 60))
                1 -> random.nextBytes(random.nextInt(400))
                else -> good.clone().also { b -> repeat(1 + random.nextInt(3)) { b[random.nextInt(b.size)] = random.nextInt().toByte() } }
            }
            for (parse in listOf<(ByteArray) -> ByteArray>({ DeviceList.parse(it).encoded() }, { Prekey.parse(it).encoded() })) {
                val back = try { parse(bytes) } catch (_: CanonicalException) { null }
                if (back != null) { read++; assertArrayEquals(bytes, back) }
            }
        }
        expect(read > 1000, "$read read")
    }

    @Test fun `nothing that is given or got changes a signed list`() {
        val source = list.row("v1")
        val dl = source.hex("dl")
        val sig = source.hex("sig")
        val signed = SignedDeviceList(dl, sig)
        dl.fill(0); sig.fill(0); signed.dl.fill(0); signed.sig.fill(0)
        assertEquals(source.text("dl"), hexOf(signed.dl))
        expect(signed.isSignedByOwnKey)
        assertEquals(signed, signed(source))
        assertEquals(signed.hashCode(), signed(source).hashCode())
        assertNotEquals(signed, SignedDeviceList(signed.dl, flipped(signed.sig, 0)))
    }

    @Test fun `the devices are sorted when a list is made, and counted before they are read`() {
        val devices = listOf(id(3), id(1), id(0xF0), id(2)).map { DeviceList.Entry(it, Bytes32.zero, 1u) }
        val made = assertDoesNotThrow<DeviceList> { DeviceList.of(id(1), Bytes32.zero, 1u, Bytes32.zero, 1u, devices) }
        assertEquals(listOf(id(1), id(2), id(3), id(0xF0)), made.devices.map { it.deviceID })
        // Of two things wrong the version is named first, as in Swift.
        refuses(CanonicalError.BadValue) { DeviceList.of(id(1), Bytes32.zero, 0u, Bytes32.zero, 1u, emptyList()) }
        // The count is the byte before the first device: 20 + 16 + 32 + 8 + 32 + 8 bytes stand before it.
        val bytes = made.encoded()
        assertEquals(4, bytes[116].toInt())
        for (count in listOf(0, 6, 255)) refuses(CanonicalError.BadCount, "$count") { DeviceList.parse(bytes.clone().also { it[116] = count.toByte() }) }
        refuses(CanonicalError.Truncated) { DeviceList.parse(bytes.clone().also { it[116] = 5 }) }
    }

    @Test fun `two lists are equal when all six parts are`() {
        val entry = DeviceList.Entry(id(1), Bytes32.zero, 1u)
        val key = AccountKey().publicKey
        fun list(
            account: ID16 = id(7), accountKey: Bytes32 = Bytes32.zero, version: ULong = 2u, before: Bytes32 = Bytes32.zero, at: ULong = 5u,
            devices: List<DeviceList.Entry> = listOf(entry),
        ) = DeviceList.of(account, accountKey, version, before, at, devices)
        val one = list()
        assertEquals(one, DeviceList.parse(one.encoded()))
        assertEquals(one.hashCode(), DeviceList.parse(one.encoded()).hashCode())
        val others = mapOf(
            "account" to list(account = id(8)), "key" to list(accountKey = key), "version" to list(version = 3u), "before" to list(before = key), "time" to list(at = 6u),
            "devices" to list(devices = listOf(entry, entry.copy(deviceID = id(2)))), "another key of a device" to list(devices = listOf(entry.copy(deviceKey = key))),
        )
        for ((what, other) in others) assertNotEquals(one, other, what)
    }

    @Test fun `building refuses with a reason`() {
        fun why(work: () -> Unit) = assertThrows<DeviceListBuildException> { work() }
        val me = TestAccount(1, device = id(1))
        val new = DeviceListBuilder.NewDevice(id(9), Bytes32.zero)
        assertEquals(DeviceListBuildError.UnknownDevice, why { DeviceListBuilder.next(me.head, removing = setOf(id(2)), nowMs = 1u) }.error)
        assertEquals(DeviceListBuildError.DeviceIDReused, why { DeviceListBuilder.next(me.head, listOf(new.copy(id = id(1))), nowMs = 1u) }.error)
        assertEquals(DeviceListBuildError.DeviceIDReused, why { DeviceListBuilder.next(me.head, listOf(new), everRemoved = setOf(id(9)), nowMs = 1u) }.error)
        assertEquals(DeviceListBuildError.DeviceIDReused, why { DeviceListBuilder.replacement(me.head, me.key.publicKey, new, nowMs = 1u) }.error, "the same key")
        assertEquals(DeviceListBuildError.DeviceIDReused, why { DeviceListBuilder.replacement(me.head, Bytes32.zero, new.copy(id = id(1)), nowMs = 1u) }.error)
        assertEquals(DeviceListBuildError.DeviceIDReused, why { DeviceListBuilder.replacement(me.head, Bytes32.zero, new, setOf(id(9)), nowMs = 1u) }.error)
        me.publish(listOf(id(5), id(4), id(3), id(2)))
        val full = why { DeviceListBuilder.next(me.head, listOf(new), nowMs = 1u) }
        assertEquals(DeviceListBuildError.TooManyDevices to listOf(id(1), id(2), id(3), id(4), id(5), id(9)), full.error to full.devices)
    }
}

/** The name an error has in Swift. */
fun errorNamed(swift: String): CanonicalError = CanonicalError.entries.single { it.name.replaceFirstChar(Char::lowercase) == swift }

/**
 * The `signatures` of such a file are how its writer keeps them from one run to the next: those of the rows above, and before a row was made
 * wrong on purpose the good one, [wrong] in all.
 */
fun checkSignatures(file: Row, ofRows: List<String>, wrong: Int = 0) {
    val kept = file.row("signatures").run { names().map { name -> text(name).also { expect(name.length == 64 && it.length == 128) } } }
    assertEquals(ofRows.size, kept.size)
    assertEquals(wrong, (kept - ofRows.toSet()).size)
}
