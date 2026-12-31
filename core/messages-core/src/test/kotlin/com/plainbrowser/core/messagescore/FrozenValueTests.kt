package com.plainbrowser.core.messagescore

import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * Swift's arrays, dictionaries and `Data` are values. Here a list that was signed or pinned must stay as it was, whatever the caller does with
 * what it gave, or with what it got.
 */
class FrozenValueTests {
    private val ana = TestAccount(1, device = id(0x11))
    private val first = ana.head
    private val second = ana.publish(listOf(id(0x12)))
    private val third = ana.publish(removing = setOf(id(0x11)))
    private val replaced = ana.replaceKey(id(0x13))
    private val again = ana.replaceKey(id(0x14))
    private val devices = second.list.devices

    /** Also when it is empty. */
    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
    private fun isFrozen(what: String, collection: Any?) {
        assertThrows<UnsupportedOperationException>(what) {
            when (collection) {
                is Map<*, *> -> (collection as java.util.Map<*, *>).clear()
                else -> (collection as java.util.Collection<*>).clear()
            }
        }
    }

    private fun areFrozen(what: String, pin: ContactTrust) {
        val parts = mapOf(
            "chain" to pin.chain, "history" to pin.history, "removed" to pin.removed, "knownDevices" to pin.knownDevices,
            "historyDevices" to pin.historyDevices, "retiredKeys" to pin.retiredKeys,
        ) + pin.sendDevices?.let { mapOf("sendDevices" to it) }.orEmpty() + pin.candidate?.let { mapOf("waiting chain" to it.chain, "places" to it.places) }.orEmpty()
        for ((name, part) in parts) isFrozen("$what: $name", part)
    }

    @Test fun `nothing in a signed list can be changed`() {
        val signed = SignedDeviceList(second.dl, second.sig)
        assertThrows<UnsupportedOperationException> { Collections.swap(signed.list.devices, 0, 1) }
        isFrozen("parsed", signed.list.devices)
        val mine = devices.toMutableList()
        val made = DeviceList.of(second.list.accountID, second.list.accountKey, 2u, second.list.prevHash, 5u, mine)
        mine.clear()
        assertEquals(devices, made.devices)
        isFrozen("made", made.devices)
        // The set of ids is new each time.
        (signed.list.deviceIDs as MutableSet<ID16>).clear()
        assertEquals(setOf(id(0x11), id(0x12)), signed.list.deviceIDs)
    }

    @Test fun `nothing in a pin can be changed, however it was made`() {
        val start = ContactTrust.firstContact(second)
        val gone = start.offer(listOf(third), row(7)).pin
        val waits = gone.offer(listOf(replaced), asked(3u)).pin
        val taken = waits.accepted(verified = true)
        val long = need(taken.withHistory(listOf(first)))
        val pins = mapOf(
            "first contact" to start, "offered" to gone, "waits" to waits, "accepted" to taken, "with history" to long, "waits again" to long.offer(listOf(again), row(9)).pin,
            "stored" to stored(long.offer(listOf(again), row(9)).pin), "of a chain" to StoredPin.ofChain(listOf(first, second), KeyState.Tofu, setOf(id(0x12))),
            "held" to taken.heldForReview(row(1)), "forked" to start.offerServerChain(listOf(first, second), row(2)).pin,
            "own" to need(start.adoptingOwnChain(listOf(first, second))), "deleted" to long.markedDeleted(),
        )
        for ((what, pin) in pins) areFrozen(what, pin)
    }

    @Test fun `a pin keeps none of the collections it was made of`() {
        val waits = ContactTrust.firstContact(second).offer(listOf(third), row(7)).pin.offer(listOf(replaced), asked(3u)).pin
        val chain = waits.chain.toMutableList()
        val history = mutableListOf(first)
        val removed = HashMap(waits.removed)
        val known = HashMap(waits.knownDevices)
        val old = hashMapOf(id(0x11) to devices[0].deviceKey)
        val retired = hashSetOf(first.list.accountKey)
        val waiting = need(waits.candidate).chain.toMutableList()
        val places = HashMap(need(waits.candidate).places)
        fun made() = waits.copy(
            chain = chain, history = history, removed = removed, knownDevices = known, historyDevices = old, retiredKeys = retired,
            candidate = need(waits.candidate).copy(chain = waiting, places = places),
        )
        val pin = made()
        val same = made()
        for (list in listOf(chain, history, waiting)) list.clear()
        for (map in listOf(removed, known, old, places)) map.clear()
        retired.clear()
        assertEquals(same, pin)
        assertEquals(waits.chain, pin.chain)
        assertEquals(listOf(first), pin.history)
        assertEquals(waits.removed, pin.removed)
        assertEquals(waits.knownDevices, pin.knownDevices)
        assertEquals(mapOf(id(0x11) to devices[0].deviceKey), pin.historyDevices)
        assertEquals(setOf(first.list.accountKey), pin.retiredKeys)
        assertEquals(waits.candidate, pin.candidate)
        areFrozen("made", pin)
    }

    @Test fun `what the rules are given and what they say stays as it is`() {
        val lists = mutableListOf(first, second)
        val fetched = FetchedLists.Lists(lists)
        val earlier = TrustEvent.EarlierLists(lists)
        val added = mutableListOf(id(1))
        val removed = mutableListOf(id(2))
        val outcome = ListOutcome.Accepted(added, removed)
        val refusal = DeviceListBuildException(DeviceListBuildError.TooManyDevices, added)
        lists.clear(); added.clear(); removed.clear()
        assertEquals(listOf(first, second), fetched.lists)
        assertEquals(listOf(first, second), earlier.lists)
        assertEquals(listOf(id(1)) to listOf(id(2)), outcome.added to outcome.removed)
        assertEquals(listOf(id(1)), refusal.devices)
        val parts = mapOf("fetched" to fetched.lists, "earlier" to earlier.lists, "added" to outcome.added, "removed" to outcome.removed, "refusal" to refusal.devices)
        for ((what, part) in parts) isFrozen(what, part)
        // Values still: the same content is equal.
        assertEquals(ListOutcome.Accepted(listOf(id(1)), listOf(id(2))), outcome)
        assertEquals(FetchedLists.Lists(listOf(first, second)), fetched)
        assertEquals(TrustEvent.EarlierLists(listOf(first, second)), earlier)
        val others = listOf(ListOutcome.Accepted(listOf(id(1)), emptyList()), ListOutcome.Accepted(emptyList(), listOf(id(2))), ListOutcome.Unchanged)
        for (other in others) expect(outcome != other)
        expect(fetched != FetchedLists.Lists(listOf(first)) && earlier != TrustEvent.EarlierLists(listOf(first)))
    }

    @Test fun `nothing in a JSON value can be changed`() {
        val read = StrictJSON.parse("""{"a":[1,{}],"b":[]}""".toByteArray())
        val array = need(read.member("a")) as JSONValue.Array
        isFrozen("object", (read as JSONValue.Object).members)
        isFrozen("array", array.items)
        isFrozen("empty object", (array.items[1] as JSONValue.Object).members)
        isFrozen("empty array", (need(read.member("b")) as JSONValue.Array).items)
        isFrozen("sorted", (read.sorted() as JSONValue.Object).members)
        val members = mutableListOf(JSONValue.Member("a", JSONValue.Null))
        val items = mutableListOf<JSONValue>(JSONValue.Null)
        val made = JSONValue.Object(members)
        val list = JSONValue.Array(items)
        members.clear(); items.clear()
        assertEquals("{\"a\":null}", String(made.serialized()))
        assertEquals("[null]", String(list.serialized()))
        assertEquals(StrictJSON.parse("{\"a\":null}".toByteArray()), made)
        expect(made != JSONValue.Object(emptyList()) && list != JSONValue.Array(emptyList()) && (JSONValue.Array(emptyList()) as JSONValue) != JSONValue.Object(emptyList()))
    }

    /** Another thread changes the caller's array all the time between two values that both can be read. */
    private fun whileChanging(bytes: ByteArray, at: Int, other: Byte, rounds: Int, work: () -> Unit) {
        val one = bytes[at]
        val stop = AtomicBoolean()
        val changing = thread { while (!stop.get()) { bytes[at] = other; Thread.onSpinWait(); if (stop.get()) break; bytes[at] = one } }
        try { repeat(rounds) { work() } } finally { stop.set(true); changing.join() }
    }

    @Test fun `what is read is what was signed, also from an array that another thread uses`() {
        val dl = second.dl
        // The last byte of the time stands before the count (DeviceListTests); any value of it can be read.
        whileChanging(dl, 115, 77, 200_000) {
            val signed = SignedDeviceList(dl, second.sig)
            expect(signed.list.encoded().contentEquals(signed.dl))
        }
        val prekey = Prekey(id(1), id(2), 1u, PrekeyPrivate().publicKey, 5u)
        val pk = prekey.encoded()
        // The first letter of the account's id: the label "plain.prekey.v1" and its length stand before it.
        whileChanging(pk, 16, 77, 200_000) {
            val signed = SignedPrekey(pk, second.sig)
            expect(signed.prekey.encoded().contentEquals(signed.pk))
        }
    }

    @Test fun `JSON is read from the bytes that were checked`() {
        val bytes = "[\"\u00e9\"]".toByteArray()
        val good = StrictJSON.parse(bytes.clone())
        whileChanging(bytes, 3, 0x28, 400_000) {
            try { assertEquals(good, StrictJSON.parse(bytes)) } catch (refused: JSONException) { assertEquals(JSONError.InvalidUTF8, refused.error) }
        }
    }
}
