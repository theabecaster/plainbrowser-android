package com.plainbrowser.core.messagescore

/** The order is part of the stored pin ([StoredPin]). */
enum class KeyState { Tofu, Verified, Changed }

/** What [ContactTrust.senderDevice] knows of a device that signed something. */
sealed interface SenderDevice {
    data class Trusted(val key: Bytes32) : SenderDevice

    /** From a change that waits for a person: what it signed is held, never shown. */
    data class Candidate(val key: Bytes32) : SenderDevice
    data object Unknown : SenderDevice
}

enum class PinError { BadSignature, FingerprintMismatch }

class PinException(val error: PinError) : MessagesRefusal(error.name)

/** A pin after something was offered to it, and what became of it. */
data class Offered(val pin: ContactTrust, val outcome: ListOutcome)

/**
 * What a phone knows of the identity of one account, a friend's or its own: the pinned key, the accepted chain of lists and every removal
 * (protocol 5 and 6). A value: every change makes a new one, and [TrustRule] decides which. Its parts come from the iPhone's `Trust.swift`,
 * one by one, so that both refuse the same lists.
 */
class ContactTrust internal constructor(
    val accountID: ID16,
    val pinnedKey: Bytes32,
    val state: KeyState,
    chain: List<SignedDeviceList>,
    history: List<SignedDeviceList> = emptyList(),
    removed: Map<ID16, Place> = emptyMap(),
    knownDevices: Map<ID16, Bytes32>,
    historyDevices: Map<ID16, Bytes32> = emptyMap(),
    retiredKeys: Set<Bytes32> = emptySet(),
    val candidate: Candidate? = null,
    /** The account is gone. Nothing is sealed to it, and its messages stay. */
    val deleted: Boolean = false,
) {
    // Copies that nobody can change, here and in Candidate: a data class would hand out what it was given.

    /** The accepted lists from the first one this phone saw, without a gap. */
    val chain: List<SignedDeviceList> = java.util.List.copyOf(chain)

    /** The lists before [chain], for old commits only, never for an envelope. */
    val history: List<SignedDeviceList> = java.util.List.copyOf(history)
    val removed: Map<ID16, Place> = java.util.Map.copyOf(removed)

    /** Every device that is or was in an accepted list. */
    val knownDevices: Map<ID16, Bytes32> = java.util.Map.copyOf(knownDevices)
    internal val historyDevices: Map<ID16, Bytes32> = java.util.Map.copyOf(historyDevices)
    val retiredKeys: Set<Bytes32> = java.util.Set.copyOf(retiredKeys)

    internal fun copy(
        accountID: ID16 = this.accountID, pinnedKey: Bytes32 = this.pinnedKey, state: KeyState = this.state, chain: List<SignedDeviceList> = this.chain,
        history: List<SignedDeviceList> = this.history, removed: Map<ID16, Place> = this.removed, knownDevices: Map<ID16, Bytes32> = this.knownDevices,
        historyDevices: Map<ID16, Bytes32> = this.historyDevices, retiredKeys: Set<Bytes32> = this.retiredKeys, candidate: Candidate? = this.candidate,
        deleted: Boolean = this.deleted,
    ) = ContactTrust(accountID, pinnedKey, state, chain, history, removed, knownDevices, historyDevices, retiredKeys, candidate, deleted)

    private fun parts() = listOf(accountID, pinnedKey, state, chain, history, removed, knownDevices, historyDevices, retiredKeys, candidate, deleted)
    override fun equals(other: Any?) = this === other || other is ContactTrust && parts() == other.parts()
    override fun hashCode() = parts().hashCode()

    /** A change that waits for a person. */
    class Candidate internal constructor(
        chain: List<SignedDeviceList>,
        val source: Place,
        val prompt: ChangePrompt,
        places: Map<ULong, Place>,
        /** The version of the list that made it a change: the devices of the old chain leave there. */
        val baseVersion: ULong,
        /** The friend was checked when the change came, so it waits for a person, also after a restart. */
        val wasVerified: Boolean,
        /** The pinned key itself was checked: an Accept of other devices on that key keeps the mark. */
        val pinWasVerified: Boolean,
    ) {
        /** The chain that is the accepted one after an Accept. */
        val chain: List<SignedDeviceList> = java.util.List.copyOf(chain)

        /** How each list came, by version: what it dropped leaves there. */
        val places: Map<ULong, Place> = java.util.Map.copyOf(places)

        val head: SignedDeviceList get() = chain.last()

        internal fun copy(
            chain: List<SignedDeviceList> = this.chain, prompt: ChangePrompt = this.prompt, places: Map<ULong, Place> = this.places,
            wasVerified: Boolean = this.wasVerified, pinWasVerified: Boolean = this.pinWasVerified,
        ) = Candidate(chain, source, prompt, places, baseVersion, wasVerified, pinWasVerified)

        private fun parts() = listOf(chain, source, prompt, places, baseVersion, wasVerified, pinWasVerified)
        override fun equals(other: Any?) = this === other || other is Candidate && parts() == other.parts()
        override fun hashCode() = parts().hashCode()
        override fun toString(): String = javaClass.simpleName
    }

    val head: SignedDeviceList get() = chain.last()

    override fun toString() = "ContactTrust"

    /** A safety number or a code matched the pinned key. */
    fun markedVerified(): ContactTrust = if (state == KeyState.Tofu) copy(state = KeyState.Verified) else this
    fun markedDeleted(): ContactTrust = copy(deleted = true)

    /** Read from the store with a change that nobody accepted, and the change is lost: nothing is trusted until a list is offered and accepted. */
    fun heldAsChanged(): ContactTrust = copy(state = KeyState.Changed)

    private fun held(version: ULong): SignedDeviceList? = (chain + history).firstOrNull { it.list.version == version }

    // Lists

    /** Lists from a `device_list` row, a 409 or a fetch, with those between the accepted one and it. Lists that this phone has may be among them. */
    fun offer(lists: List<SignedDeviceList>, source: Place): Offered = offer(lists, ListPlaces(source), CheckedSignatures())

    internal fun offer(lists: List<SignedDeviceList>, places: ListPlaces, signed: CheckedSignatures): Offered {
        val unchanged = Offered(this, ListOutcome.Unchanged)
        val target = lists.maxByOrNull { it.list.version } ?: return unchanged
        if (lists.any { it.list.accountID != accountID }) return refused(ListRefusal.WrongAccount)
        val base = candidate?.chain ?: chain
        val baseHead = base.last()
        val version = target.list.version
        val place = places.of(target)

        // The row of an accepted list gives its removals their place, whatever waits meanwhile.
        if (place is Place.Row && (history + chain).any { it.listHash == target.listHash }) {
            return Offered(copy(removed = HashMap(removed).also { settle(it, held(version - 1uL), target, place) }), ListOutcome.Unchanged)
        }
        if (version <= baseHead.list.version) {
            val mine = base.firstOrNull { it.list.version == version } ?: held(version) ?: return refused(ListRefusal.Rollback)
            if (mine.listHash != target.listHash) return refused(ListRefusal.Fork)
            if (place is Place.Row) {
                // The row of a list that waits gives it its place, unless an earlier one is known for what it drops.
                val waiting = candidate ?: return unchanged
                val known = waiting.places[version]
                if (known is Place.Row && known < place) return unchanged
                return Offered(copy(candidate = waiting.copy(places = waiting.places + (version to place))), ListOutcome.Unchanged)
            }
            return if (version == baseHead.list.version) unchanged else refused(ListRefusal.ServerBehind)
        }

        val extension = mutableListOf<SignedDeviceList>()
        for (wanted in baseHead.list.version + 1uL..version) {
            extension += lists.firstOrNull { it.list.version == wanted } ?: return refused(ListRefusal.MissingVersions(baseHead.list.version))
        }

        var prev = baseHead
        val removedEver = HashSet(removed.keys)
        val seen = knownDevices.keys + historyDevices.keys + base.flatMap { it.list.deviceIDs }
        val everSeen = HashSet(seen)
        val earlierKeys = HashSet(retiredKeys + (history + base).map { it.list.accountKey })
        val added = mutableListOf<ID16>()
        val left = mutableListOf<Pair<ID16, Place>>()
        var replaced = false
        for (next in extension) {
            if (next.list.accountKey in retiredKeys) return refused(ListRefusal.RetiredKey)
            earlierKeys -= prev.list.accountKey
            when (val link = ListSuccession.check(next, prev, removedEver, everSeen, earlierKeys, signed)) {
                is ListSuccession.Breaks -> return refused(link.why)
                is ListSuccession.Follows -> {
                    added += link.added
                    left += link.removed.map { it to places.of(next) }
                    removedEver += link.removed
                    replaced = replaced || link.isReplacement
                }
            }
            earlierKeys += prev.list.accountKey
            everSeen += next.list.deviceIDs
            prev = next
        }

        if (replaced || candidate != null) {
            // Another account key never takes the pin's place by itself, and lists that go on from a change that waits belong to the change.
            val prompt = if (replaced) ChangePrompt.IdentityChanged else checkNotNull(candidate).prompt
            val waiting = Candidate(
                chain = base + extension, source = candidate?.source ?: places.of(extension[0]), prompt = prompt,
                places = candidate?.places.orEmpty() + extension.associate { it.list.version to places.of(it) },
                baseVersion = candidate?.baseVersion ?: extension[0].list.version,
                wasVerified = candidate?.wasVerified ?: (state == KeyState.Verified),
                pinWasVerified = candidate?.pinWasVerified ?: (state == KeyState.Verified),
            )
            return Offered(copy(candidate = waiting, state = KeyState.Changed), ListOutcome.Changed(prompt))
        }

        val removals = HashMap(removed)
        for ((device, where) in left) remove(removals, device, where)
        val pin = copy(chain = chain + extension, knownDevices = knownDevices + extension.flatMap { it.keys() }, removed = removals)
        // A device that came and went within these lists was never of use here.
        val gone = left.map { it.first }
        return Offered(pin, ListOutcome.Accepted(added - gone.toSet(), gone))
    }

    private fun refused(why: ListRefusal) = Offered(this, ListOutcome.Refused(why))

    /**
     * After a fork: the server's chain, fetched from version 1 (protocol 5 "Forks"). One that holds link by link and leaves the accepted
     * chain is a change that waits. It never moves the pin by itself.
     */
    fun offerServerChain(full: List<SignedDeviceList>, source: Place): Offered = offerServerChain(full, ListPlaces(source), CheckedSignatures())

    internal fun offerServerChain(full: List<SignedDeviceList>, places: ListPlaces, signed: CheckedSignatures): Offered {
        val serverHead = full.lastOrNull()
        if (serverHead == null || full.any { it.list.accountID != accountID }) return refused(ListRefusal.WrongAccount)
        if (!ListSuccession.holdsFromFirst(full, signed)) return refused(ListRefusal.BadChain)
        if (serverHead.list.accountKey in retiredKeys) return refused(ListRefusal.RetiredKey)
        val pairs = full.mapNotNull { list -> held(list.list.version)?.let { it to list } }
        // The server's newest list is older than the first one of this phone.
        if (pairs.isEmpty()) return refused(ListRefusal.Rollback)
        if (pairs.any { (mine, theirs) -> mine.listHash != theirs.listHash }) return held(full, places)
        val isNewer = full.any { it.list.version > head.list.version }
        return offer(if (isNewer) full else listOf(serverHead), places, signed)
    }

    /** The server's chain left the accepted one, or the change that waits: its head waits now. [fork] was checked link by link. */
    internal fun held(fork: List<SignedDeviceList>, places: ListPlaces): Offered {
        val serverHead = fork.last()
        val source = places.of(serverHead)
        if (serverHead.list.deviceIDs.any { it in removed }) return refused(ListRefusal.RemovedDeviceReturned)
        val prompt = if (serverHead.list.accountKey == pinnedKey) ChangePrompt.DevicesChanged else ChangePrompt.IdentityChanged
        val rows = hashMapOf(serverHead.list.version to source)
        // The list that a row carried keeps the place of the row, also when the server's chain goes on after it.
        for (list in fork) if (places.row == list.listHash) rows[list.list.version] = places.of(list)
        val waiting = Candidate(
            chain = fork.toList(), source = source, prompt = prompt, places = rows + earlierPlaces(fork, source, rows), baseVersion = serverHead.list.version,
            wasVerified = candidate?.wasVerified == true || state == KeyState.Verified,
            pinWasVerified = candidate?.pinWasVerified == true || state == KeyState.Verified,
        )
        return Offered(copy(candidate = waiting, state = KeyState.Changed), ListOutcome.Changed(prompt))
    }

    /**
     * A fork takes the place of a change that waits. The devices that both drop keep the place the first one gave them, which may be all this
     * phone still knows of when they left: by the version of the fork's list that drops them, or of its head when none of its lists had them.
     */
    private fun earlierPlaces(fork: List<SignedDeviceList>, source: Place, rows: Map<ULong, Place>): Map<ULong, Place> {
        if (candidate == null) return emptyMap()
        val stays = fork.last().list.deviceIDs
        val known = accepted(verified = false).removed.filterKeys { it !in removed && it !in stays }
        if (known.isEmpty()) return emptyMap()
        val out = HashMap<ULong, Place>()
        fun note(removals: Collection<Place>, version: ULong) {
            if (removals.isNotEmpty()) out[version] = checkNotNull(strictest(removals + (rows[version] ?: source)))
        }
        for ((before, list) in fork.zipWithNext()) note(before.droppedBy(list).mapNotNull { known[it] }, list.list.version)
        note(known.values, fork.last().list.version)
        return out
    }

    /**
     * Accept, or Verify after a code matched: the change becomes the pin. Every device that its newest list has not is removed, at the row
     * that dropped it, or as asked (protocol 6). Ids that were removed in either chain stay refused.
     */
    fun accepted(verified: Boolean): ContactTrust {
        val change = candidate ?: return this
        val newHead = change.head.list
        val kept = newHead.deviceIDs
        val lists = change.chain
        // The change goes on from the accepted chain (another key), or takes its place (a fork).
        val continues = lists.size > chain.size && lists[chain.size - 1].listHash == head.listHash && lists[0].listHash == chain[0].listHash
        val known = HashMap(knownDevices)
        for (list in lists) for ((device, key) in list.keys()) if (device in kept || device !in known) known[device] = key

        val removals = HashMap(removed)
        // Each device leaves at the list that dropped it. In a fork only the lists that came while it waited have a place of their own.
        for ((before, list) in lists.drop(if (continues) chain.size - 1 else 0).zipWithNext()) {
            val version = list.list.version
            val place = change.places[version] ?: if (continues) change.source else null
            if (place != null && (continues || version > change.baseVersion)) for (device in before.droppedBy(list)) remove(removals, device, place)
        }
        // Everything else that the new head has not left where the change itself came.
        val basePlace = change.places[change.baseVersion] ?: change.source
        for (device in knownDevices.keys + lists.flatMap { it.list.deviceIDs }) if (device !in kept && device !in removals) removals[device] = basePlace
        val history = if (lists[0].list.version == 1uL) emptyList() else history
        for (list in lists) {
            val row = change.places[list.list.version] as? Place.Row ?: continue
            val version = list.list.version - 1uL
            settle(removals, (lists + history).firstOrNull { it.list.version == version }, list, row)
            // The head of a fork came later than the place that is known for this list: never that late.
            val before = lists.firstOrNull { it.list.version == version }
            if (continues || before == null) continue
            for (device in before.droppedBy(list)) {
                val late = removals[device]
                if (device !in removed && late is Place.Row && row < late) removals[device] = row
            }
        }
        return copy(
            pinnedKey = newHead.accountKey, state = if (verified) KeyState.Verified else KeyState.Tofu, chain = lists,
            // Lists from before the change's first one are history only when it goes on from them.
            history = history, historyDevices = if (lists[0].list.version == 1uL) emptyMap() else historyDevices,
            removed = removals, knownDevices = known, retiredKeys = retiredKeys + (lists.map { it.list.accountKey } + pinnedKey).filter { it != newHead.accountKey },
            candidate = null,
        )
    }

    /**
     * The removals [pin] knows keep their place when the pin goes back to an earlier key: their rows are done and never come again. This is
     * the result of [heldAt].
     */
    internal fun keepingPlaces(pin: ContactTrust): ContactTrust {
        val waiting = candidate ?: return this
        // A device that the list held again still has leaves with the list that dropped it. Two that one list dropped at different places
        // both leave at the earlier one, never later than known.
        val live = head.list.deviceIDs
        val places = HashMap(waiting.places)
        for ((before, list) in waiting.chain.zipWithNext()) {
            strictest(before.droppedBy(list).filter { it in live }.mapNotNull { pin.removed[it] })?.let { places[list.list.version] = it }
        }
        // Every other one is gone, and keeps its own.
        val gone = pin.removed.filterKeys { it !in live }
        return copy(
            candidate = waiting.copy(places = places), removed = removed + gone, knownDevices = pin.knownDevices.filterKeys { it in gone } + knownDevices,
        )
    }

    /** The pin itself is the question ([heldForReview]): its devices are not trusted for anything new, a conversation's beginning included. */
    val isHeldForReview: Boolean get() = candidate?.head?.listHash == head.listHash

    /**
     * The account checked a key that none of this friend's lists has: the whole accepted chain waits for a person. Nothing of the friend is
     * trusted meanwhile.
     */
    fun heldForReview(source: Place): ContactTrust {
        if (candidate != null) return this
        val waiting = Candidate(chain, source, ChangePrompt.IdentityChanged, emptyMap(), head.list.version, wasVerified = true, state == KeyState.Verified)
        return copy(candidate = waiting, state = KeyState.Changed)
    }

    /** What a hold remembers when the account's record says more than the pin's own state. */
    internal fun noting(friendChecked: Boolean, pinChecked: Boolean): ContactTrust =
        copy(candidate = candidate?.run { copy(wasVerified = wasVerified || friendChecked, pinWasVerified = pinWasVerified || pinChecked) })

    /** The change that waits asks about the key itself still ([heldForReview]). */
    internal fun askingAboutTheKey(): ContactTrust = copy(candidate = candidate?.copy(prompt = ChangePrompt.IdentityChanged))

    /**
     * The own account only, when a device enrolls: the server's chain, under this account's own key, is taken without a question when it is
     * behind this phone's or another (protocol 5). Null when it is not taken.
     */
    fun adoptingOwnChain(full: List<SignedDeviceList>): ContactTrust? {
        val serverHead = full.lastOrNull()?.list ?: return null
        if (serverHead.accountID != accountID || serverHead.accountKey != pinnedKey || !ListSuccession.holdsFromFirst(full, CheckedSignatures())) return null
        val kept = serverHead.deviceIDs
        val removals = HashMap(removed)
        // What this phone's chain removed stays removed; the next list removes it again (DeviceListBuilder.enrollment).
        for (device in knownDevices.keys) if (device !in kept) remove(removals, device, Place.Asked(0u))
        return copy(
            chain = full.toList(), history = emptyList(), historyDevices = emptyMap(), removed = removals,
            knownDevices = full.reversed().flatMap { it.keys() }.toMap() + knownDevices,
            candidate = null, state = if (state == KeyState.Changed) KeyState.Tofu else state,
        )
    }

    /**
     * With earlier lists of this account, for old commits. They go back from the first one held by `prev_hash`, each signed by its own key.
     * Null when one does not fit.
     */
    fun withHistory(lists: List<SignedDeviceList>): ContactTrust? = withHistory(lists, CheckedSignatures())

    internal fun withHistory(lists: List<SignedDeviceList>, signed: CheckedSignatures): ContactTrust? {
        var earliest = history.firstOrNull() ?: chain[0]
        val fitting = ArrayDeque<SignedDeviceList>()
        for (list in lists.sortedByDescending { it.list.version }) {
            if (list.list.version >= earliest.list.version) continue
            val fits = list.list.accountID == accountID && list.list.version == earliest.list.version - 1uL &&
                list.listHash == earliest.list.prevHash && signed.holds(list)
            if (!fits) return null
            fitting.addFirst(list)
            earliest = list
        }
        return copy(history = fitting + history, historyDevices = historyDevices + fitting.reversed().flatMap { it.keys() })
    }

    // Lookups

    private fun isRemoved(device: ID16, at: Place.Row, nowMs: ULong): Boolean = when (val place = removed[device]) {
        null -> false
        is Place.Row -> place <= at
        is Place.Asked -> nowMs >= place.atMs && nowMs - place.atMs >= MessagesRules.pendingRemovalFinalMs
    }

    /** Who signed an envelope at the row [queue]. Null is one that did not come from the queue, a push's: only the accepted list counts then. */
    fun senderDevice(device: ID16, queue: Place.Row?, nowMs: ULong): SenderDevice {
        if (state == KeyState.Changed) return candidate?.head?.list?.device(device)?.let { SenderDevice.Candidate(it.deviceKey) } ?: SenderDevice.Unknown
        val key = when {
            queue == null -> head.list.device(device)?.deviceKey
            isRemoved(device, queue, nowMs) -> null
            else -> knownDevices[device]
        }
        return key?.let { SenderDevice.Trusted(it) } ?: SenderDevice.Unknown
    }

    /** Who signed the `commit` at the row [queue], by the same rule. Null while a change waits, and then the row waits too. */
    fun commitActorKey(device: ID16, queue: Place.Row, nowMs: ULong): Bytes32? = (senderDevice(device, queue, nowMs) as? SenderDevice.Trusted)?.key

    /** The key of a device in any list, for the commits a conversation began with, which were signed long ago (protocol 10). */
    fun historicalDeviceKey(device: ID16): Bytes32? = knownDevices[device] ?: historyDevices[device]

    /** The same, but nothing from a pin whose own key is the question. */
    fun bootstrapDeviceKey(device: ID16): Bytes32? = if (isHeldForReview || state == KeyState.Changed && candidate == null) null else historicalDeviceKey(device)

    /**
     * The key of a device in the accepted list, for commits that were fetched and have no place in the queue: a device that left, maybe a
     * stolen one, never signs one of those. Null while a change waits.
     */
    fun currentDeviceKey(device: ID16): Bytes32? = if (state == KeyState.Changed) null else head.list.device(device)?.deviceKey

    /** Whether the device was ever in a list that this phone has, one that waits included. */
    fun knowsDevice(device: ID16): Boolean =
        historicalDeviceKey(device) != null || candidate?.chain?.any { it.list.device(device) != null } == true

    /** The devices to seal to. Null when nothing may be sent: a change waits, or the account is gone. */
    val sendDevices: List<DeviceList.Entry>? get() = if (state == KeyState.Changed || deleted) null else head.list.devices

    companion object {
        /**
         * First contact: the list is signed by its own key and pinned. With the fingerprint of a Passport code that matches it is verified at
         * once; one that does not refuses the friend.
         */
        fun firstContact(list: SignedDeviceList, codeFingerprint: String? = null): ContactTrust {
            val pin = firstContact(list, CheckedSignatures()) ?: throw PinException(PinError.BadSignature)
            if (codeFingerprint == null) return pin
            if (SafetyNumber.codeFingerprint(pin.pinnedKey) != codeFingerprint) throw PinException(PinError.FingerprintMismatch)
            return pin.markedVerified()
        }

        internal fun firstContact(list: SignedDeviceList, signed: CheckedSignatures): ContactTrust? =
            if (signed.holds(list)) ContactTrust(list.list.accountID, list.list.accountKey, KeyState.Tofu, listOf(list), knownDevices = list.keys().toMap()) else null

        /**
         * The account checked [key], and this phone's pin has a later key that nobody accepted. The pin goes back to the last list that [key]
         * signed, with the lists before it as history, and what follows waits, as if it had just come. [full] is a run of the friend's lists
         * without a gap. Null when [key] signed none of them, or the last one.
         */
        internal fun heldAt(key: Bytes32, full: List<SignedDeviceList>, source: Place, signed: CheckedSignatures): ContactTrust? {
            val at = full.indexOfLast { it.list.accountKey == key }
            val isRun = full.zipWithNext().all { (a, b) -> b.list.version == a.list.version + 1uL && b.list.prevHash == a.listHash }
            if (at < 0 || at == full.lastIndex || !isRun) return null
            val first = firstContact(full[at], signed) ?: return null
            val (pin, outcome) = (first.withHistory(full.take(at), signed) ?: first).offer(full.drop(at + 1), ListPlaces(source), signed)
            return if (outcome is ListOutcome.Changed) pin.noting(friendChecked = true, pinChecked = true) else null
        }

        /** A chain the server showed that may be read at all: this account's, from version 1, each list linked and signed. */
        internal fun holdsFromFirst(full: List<SignedDeviceList>, account: ID16, signed: CheckedSignatures): Boolean =
            full.all { it.list.accountID == account } && ListSuccession.holdsFromFirst(full, signed)

        /** A row in the queue, once known, stays; one that was asked keeps its time until the row comes. */
        private fun remove(removals: MutableMap<ID16, Place>, device: ID16, place: Place) {
            val known = removals[device]
            if (known == null || known is Place.Asked && place is Place.Row) removals[device] = place
        }

        /** The row of a list that was accepted before: what it dropped left there. */
        private fun settle(removals: MutableMap<ID16, Place>, before: SignedDeviceList?, list: SignedDeviceList, row: Place.Row) {
            for (device in before?.droppedBy(list).orEmpty()) if (removals[device] is Place.Asked) removals[device] = row
        }

        /**
         * One place for removals of which a list can have only one: never later than any of them. A row and a time do not compare, since a
         * time is final for every row after 30 days, so together they are the start of the first queue.
         */
        private fun strictest(removals: Collection<Place>): Place? {
            val row = removals.filterIsInstance<Place.Row>().minOrNull()
            val time = removals.filterIsInstance<Place.Asked>().minOfOrNull { it.atMs }
            return when {
                row == null -> time?.let { Place.Asked(it) }
                time == null -> row
                else -> Place.Row(0u, 0u)
            }
        }

        internal fun SignedDeviceList.keys(): List<Pair<ID16, Bytes32>> = list.devices.map { it.deviceID to it.deviceKey }
        private fun SignedDeviceList.droppedBy(next: SignedDeviceList): Set<ID16> = list.deviceIDs - next.list.deviceIDs
    }
}
