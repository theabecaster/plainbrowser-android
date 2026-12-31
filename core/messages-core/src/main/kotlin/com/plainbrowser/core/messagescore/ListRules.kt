package com.plainbrowser.core.messagescore

/** Where in the queue something was learned. For a removed device it says from when on nothing of it is trusted (protocol 5). */
sealed interface Place {
    /**
     * The number of the `device_list` row in the queue: the device left there. A queue may begin anew, with the numbers from 1. [beginning] counts that on this phone, and all of a
     * later one comes after all of an earlier one.
     */
    data class Row(val q: ULong, val beginning: ULong) : Place, Comparable<Row> {
        override fun compareTo(other: Row): Int = compareValuesBy(this, other, Row::beginning, Row::q)
    }

    /** From first contact, a 409 or a fetch: at once for sending, for receiving when the row comes, and at the latest 30 days after. */
    data class Asked(val atMs: ULong) : Place
}

/**
 * Where each list of an offer came from. A `device_list` row gives its place to the list it carried, [row], and to no other: those that were
 * fetched around it are [Place.Asked] until their own rows come. Without a [row] all have the one [source].
 */
internal class ListPlaces(val source: Place, val row: Bytes32? = null, private val nowMs: ULong = 0u) {
    fun of(list: SignedDeviceList): Place = if (row == null || list.listHash == row) source else Place.Asked(nowMs)
}

/** Signatures that were checked before a transaction on the store, by the hash of the list, which covers the signature. Others are checked when met. */
class CheckedSignatures(lists: Iterable<SignedDeviceList> = emptyList()) {
    private val passed: Set<Bytes32> = lists.filter { it.isSignedByOwnKey }.mapTo(HashSet()) { it.listHash }

    internal fun holds(list: SignedDeviceList): Boolean = list.listHash in passed || list.isSignedByOwnKey
}

sealed interface ListRefusal {
    data object WrongAccount : ListRefusal
    data object BadSignature : ListRefusal

    /** An older version that this phone does not know. */
    data object Rollback : ListRefusal

    /** An older list of the accepted chain itself: the server is behind. The pin stays. */
    data object ServerBehind : ListRefusal

    /** Not a continuation of the accepted chain. The caller fetches the server's whole chain for [ContactTrust.offerServerChain]. */
    data object Fork : ListRefusal
    data class MissingVersions(val after: ULong) : ListRefusal
    data object RemovedDeviceReturned : ListRefusal
    data object KeptDeviceChanged : ListRefusal
    data object BadAddedIn : ListRefusal

    /** Signed by a key that was replaced: refused for ever (protocol 6). */
    data object RetiredKey : ListRefusal
    data object BadReplacement : ListRefusal
    data object BadChain : ListRefusal
}

/** What a person is asked about. The order is part of the stored pin ([StoredPin]). */
enum class ChangePrompt {
    /** Another account key. */
    IdentityChanged,

    /** The same key with another chain. */
    DevicesChanged,
}

sealed interface ListOutcome {
    /** Accepted before. The row of a list that was learned elsewhere still gives its removals their place. */
    data object Unchanged : ListOutcome
    class Accepted(added: List<ID16>, removed: List<ID16>) : ListOutcome {
        val added: List<ID16> = java.util.List.copyOf(added)
        val removed: List<ID16> = java.util.List.copyOf(removed)

        override fun equals(other: Any?) = other is Accepted && added == other.added && removed == other.removed
        override fun hashCode() = 31 * added.hashCode() + removed.hashCode()
        override fun toString(): String = javaClass.simpleName
    }

    /** Nothing of this friend is trusted until a person accepts. */
    data class Changed(val prompt: ChangePrompt) : ListOutcome
    data class Refused(val why: ListRefusal) : ListOutcome
}

/** What a list must be to follow another (protocol 5 "A newer list", 6). */
internal object ListSuccession {
    sealed interface Link
    class Follows(added: List<ID16>, removed: List<ID16>, val isReplacement: Boolean) : Link {
        val added: List<ID16> = java.util.List.copyOf(added)
        val removed: List<ID16> = java.util.List.copyOf(removed)
    }
    class Breaks(val why: ListRefusal) : Link

    fun check(
        next: SignedDeviceList, prev: SignedDeviceList, removedEver: Set<ID16>, everSeen: Set<ID16>, earlierKeys: Set<Bytes32>, signed: CheckedSignatures,
    ): Link {
        val a = prev.list
        val b = next.list
        if (b.accountID != a.accountID) return Breaks(ListRefusal.WrongAccount)
        if (b.version != a.version + 1uL || b.prevHash != prev.listHash) return Breaks(ListRefusal.Fork)
        if (!signed.holds(next)) return Breaks(ListRefusal.BadSignature)
        val before = a.deviceIDs
        val after = b.deviceIDs
        if (after.any { it in removedEver }) return Breaks(ListRefusal.RemovedDeviceReturned)
        val removed = (before - after).sorted()
        if (b.accountKey != a.accountKey) {
            // A replacement: a key this chain never had, and one device, with an id that nobody had.
            if (b.accountKey in earlierKeys) return Breaks(ListRefusal.RetiredKey)
            val only = b.devices.singleOrNull()
            if (only == null || only.addedIn != b.version || only.deviceID in everSeen || only.deviceID in before) return Breaks(ListRefusal.BadReplacement)
            return Follows(emptyList(), removed, isReplacement = true)
        }
        val added = mutableListOf<ID16>()
        for (d in b.devices) {
            val kept = a.device(d.deviceID)
            when {
                kept != null -> if (kept != d) return Breaks(ListRefusal.KeptDeviceChanged)
                d.addedIn != b.version -> return Breaks(ListRefusal.BadAddedIn)
                // It was in an earlier list and left, so it is not new.
                d.deviceID in everSeen -> return Breaks(ListRefusal.RemovedDeviceReturned)
                else -> added += d.deviceID
            }
        }
        return Follows(added, removed, isReplacement = false)
    }

    /** A whole chain from version 1, link by link, each list under its own key (protocol 5 "Forks"). */
    fun holdsFromFirst(chain: List<SignedDeviceList>, signed: CheckedSignatures): Boolean {
        val first = chain.firstOrNull() ?: return false
        if (first.list.version != 1uL || !signed.holds(first)) return false
        val removedEver = HashSet<ID16>()
        val everSeen = HashSet(first.list.deviceIDs)
        val keys = HashSet<Bytes32>()
        for ((prev, next) in chain.zipWithNext()) {
            val link = check(next, prev, removedEver, everSeen, keys, signed)
            if (link !is Follows) return false
            removedEver += link.removed
            if (link.isReplacement) keys += prev.list.accountKey
            everSeen += next.list.deviceIDs
        }
        return true
    }
}
