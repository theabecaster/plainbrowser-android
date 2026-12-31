package com.plainbrowser.core.messagescore

/** What was stored is no pin, or does not agree with itself. The caller falls back to [StoredPin.ofChain]. */
class StoredPinException : MessagesRefusal("the stored pin")

/**
 * A pin as this phone stores it: every part of it, so that a restart reads back what was there. Nothing is offered again, which would turn a
 * key that a person accepted into a question. The bytes are Android's own (docs/decisions.md); the iPhone has JSON for this, and neither
 * leaves its phone. Reading checks every signature and link again, and that the parts agree. The place of a removal and what a change
 * remembers are this phone's word alone: a pin protects from the server, not from who can write to the store.
 */
object StoredPin {
    private const val LABEL = "plain.android.pin.v1"
    private val byID = compareBy<Map.Entry<ID16, *>> { it.key }

    fun encode(pin: ContactTrust): ByteArray = ByteWriter(4096).apply {
        label(LABEL)
        id(pin.accountID)
        b32(pin.pinnedKey)
        u8(pin.state.ordinal)
        flag(pin.deleted)
        lists(pin.chain)
        lists(pin.history)
        all(pin.removed.entries.sortedWith(byID)) { (device, place) -> id(device); place(place) }
        all(pin.knownDevices.entries.sortedWith(byID)) { (device, key) -> id(device); b32(key) }
        all(pin.historyDevices.entries.sortedWith(byID)) { (device, key) -> id(device); b32(key) }
        all(pin.retiredKeys.sortedBy { it.hex }) { b32(it) }
        flag(pin.candidate != null)
        pin.candidate?.let { c ->
            lists(c.chain)
            place(c.source)
            u8(c.prompt.ordinal)
            all(c.places.entries.sortedBy { it.key }) { (version, place) -> u64(version); place(place) }
            u64(c.baseVersion)
            flag(c.wasVerified)
            flag(c.pinWasVerified)
        }
    }.data

    fun decode(bytes: ByteArray): ContactTrust {
        val pin = try {
            read(ByteReader(bytes))
        } catch (_: CanonicalException) {
            throw StoredPinException()
        }
        if (!agrees(pin) || !encode(pin).contentEquals(bytes)) throw StoredPinException()
        return pin
    }

    /**
     * A pin of a stored chain alone, when the rest is lost. The chain is the accepted one as it stands. Devices of it that are gone, and those
     * in [removed], count as removed from the start.
     */
    fun ofChain(chain: List<SignedDeviceList>, state: KeyState, removed: Set<ID16>): ContactTrust {
        if (chain.isEmpty() || !isRun(chain, chain[0].list.accountID)) throw StoredPinException()
        val head = chain.last().list
        val known = chain.flatMap { it.list.devices }.associate { it.deviceID to it.deviceKey }
        val gone = known.keys.filter { it !in head.deviceIDs || it in removed }
        return ContactTrust(
            head.accountID, head.accountKey, state, chain.toList(), removed = gone.associateWith { Place.Asked(0u) }, knownDevices = known,
            retiredKeys = chain.map { it.list.accountKey }.toSet() - head.accountKey,
        )
    }

    private fun read(r: ByteReader): ContactTrust = r.run {
        label(LABEL)
        val account = id()
        val pinnedKey = b32()
        val state = one(KeyState.entries)
        val deleted = flag()
        val chain = lists()
        val history = lists()
        val removed = all { id() to place() }.toMap()
        val known = all { id() to b32() }.toMap()
        val historyDevices = all { id() to b32() }.toMap()
        val retired = all { b32() }.toSet()
        val candidate = if (!flag()) null else {
            ContactTrust.Candidate(lists(), place(), one(ChangePrompt.entries), all { u64() to place() }.toMap(), u64(), flag(), flag())
        }
        finish()
        ContactTrust(account, pinnedKey, state, chain, history, removed, known, historyDevices, retired, candidate, deleted)
    }

    /** What the signed lists say must be what the other parts say. A change that waits is on its own: a fork may give a device another key. */
    private fun agrees(pin: ContactTrust): Boolean {
        val chain = pin.chain
        val history = pin.history
        if (chain.isEmpty() || !isRun(history + chain, pin.accountID)) return false
        val head = pin.head.list
        val earlierKeys = chain.map { it.list.accountKey }.toSet() - pin.pinnedKey
        val waiting = pin.candidate
        return head.accountKey == pin.pinnedKey &&
            pin.pinnedKey !in pin.retiredKeys && pin.retiredKeys.containsAll(earlierKeys) &&
            chain.all { list -> list.list.devices.all { pin.knownDevices[it.deviceID] == it.deviceKey } } &&
            history.all { list -> list.list.devices.all { pin.historicalDeviceKey(it.deviceID) == it.deviceKey } } &&
            head.deviceIDs.none { it in pin.removed } &&
            (waiting == null || pin.state == KeyState.Changed && waiting.chain.isNotEmpty() && isRun(waiting.chain, pin.accountID))
    }

    /** Lists of one account, without a gap, each linked to the one before and signed by its own key. */
    private fun isRun(lists: List<SignedDeviceList>, account: ID16): Boolean =
        lists.all { it.list.accountID == account && it.isSignedByOwnKey } &&
            lists.zipWithNext().all { (a, b) -> b.list.version == a.list.version + 1uL && b.list.prevHash == a.listHash }

    private fun <T> ByteWriter.all(items: Collection<T>, write: (T) -> Unit) {
        u32(items.size.toUInt())
        items.forEach(write)
    }

    private fun ByteWriter.flag(on: Boolean) = u8(if (on) 1 else 0)

    /** One without a beginning was written before they were counted, and is of the first. */
    private fun ByteWriter.place(place: Place) = when (place) {
        is Place.Row -> if (place.beginning == 0uL) { u8(0); u64(place.q) } else { u8(2); u64(place.beginning); u64(place.q) }
        is Place.Asked -> { u8(1); u64(place.atMs) }
    }

    private fun ByteWriter.lists(lists: List<SignedDeviceList>) = all(lists) {
        val dl = it.dl
        u32(dl.size.toUInt())
        bytes(dl)
        bytes(it.sig)
    }

    /** A count that is too high ends at the end of the bytes. */
    private fun <T> ByteReader.all(read: () -> T): List<T> {
        val out = mutableListOf<T>()
        for (at in 0u until u32()) out += read()
        return out
    }

    private fun <T> ByteReader.one(all: List<T>): T = all.getOrNull(u8()) ?: throw CanonicalException(CanonicalError.BadEnum)
    private fun ByteReader.flag(): Boolean = one(listOf(false, true))
    private fun ByteReader.place(): Place = when (u8()) {
        0 -> Place.Row(u64(), 0u)
        1 -> Place.Asked(u64())
        2 -> u64().let { Place.Row(u64(), it) }
        else -> throw CanonicalException(CanonicalError.BadEnum)
    }

    private fun ByteReader.lists(): List<SignedDeviceList> = all {
        val size = u32()
        if (size > Int.MAX_VALUE.toUInt()) throw CanonicalException(CanonicalError.BadLength)
        SignedDeviceList(bytes(size.toInt()), bytes(Crypto.SIGNATURE_SIZE))
    }
}
