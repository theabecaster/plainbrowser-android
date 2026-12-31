package com.plainbrowser.core.messagescore

// The one rule for a friend's pin (docs/research/messages-trust-serial.md of the iPhone, section 3). Pure: in one transaction the engine reads
// the pin and the account's record, asks here, and writes what comes back. The rows (L, R, P, S) are the design's and stay as they are there.

/** How the account's settings record marks a friend's key (protocol 9B `trust`). */
enum class TrustMark {
    /** A person matched the key's code. */
    Checked,

    /** A person accepted it without a code. */
    Accepted,

    /** Taken by itself, for a friend nobody checked. */
    Auto,
}

/** A friend's entry in the account's record, with this phone's changes that are still to be sent. [key] is base64url; one that is no key still says someone chose. */
data class TrustEntry(val key: String, val mark: TrustMark) {
    constructor(key: Bytes32, mark: TrustMark) : this(Base64URL.encode(key.raw), mark)

    fun names(key: Bytes32): Boolean = this.key == Base64URL.encode(key.raw)
    override fun toString() = "TrustEntry"
}

/**
 * A choice for the account's record, and in [basis] the entry it was made against (section 4 there): two phones choose at once, and a lost
 * answer sends one choice twice. [isRepair] is a mark that this phone has and the record lost: it goes back only where nothing changed since.
 */
data class TrustChoice(val key: String, val mark: TrustMark, val basis: TrustEntry?, val isRepair: Boolean = false) {
    constructor(key: Bytes32, mark: TrustMark, basis: TrustEntry?, isRepair: Boolean = false) : this(Base64URL.encode(key.raw), mark, basis, isRepair)

    /** The entry after this choice is put on [entry]. */
    fun appliedTo(entry: TrustEntry?): TrustEntry? {
        val new = TrustEntry(key, mark)
        if (isRepair) return if (entry == basis) new else entry
        if (entry?.mark != TrustMark.Checked) return new
        val takes = when (mark) {
            TrustMark.Checked -> entry.key == key || entry == basis
            TrustMark.Accepted -> entry.key != key && entry == basis
            TrustMark.Auto -> false
        }
        return if (takes) new else entry
    }

    override fun toString() = "TrustChoice"
}

/** What the caller fetched because the rule asked for it. */
sealed interface FetchedLists {
    data object NotAsked : FetchedLists

    /** The server refused, so it is decided without. */
    data object Refused : FetchedLists
    class Lists(lists: List<SignedDeviceList>) : FetchedLists {
        val lists: List<SignedDeviceList> = java.util.List.copyOf(lists)

        override fun equals(other: Any?) = other is Lists && lists == other.lists
        override fun hashCode() = lists.hashCode()
        override fun toString(): String = javaClass.simpleName
    }
}

/** [between] are the lists after the version [after] that the rule named, [full] is the whole chain from version 1. */
data class TrustEvidence(val between: FetchedLists = FetchedLists.NotAsked, val after: ULong = 0u, val full: FetchedLists = FetchedLists.NotAsked)

sealed interface TrustEvent {
    /** A list from a `device_list` row, a 409 or a fetch. */
    data class NewList(val list: SignedDeviceList, val source: Place, val evidence: TrustEvidence) : TrustEvent

    /** The account's record names a key for this friend. */
    data class Record(val evidence: TrustEvidence) : TrustEvent

    /** A person accepts the change they see, by the hash of its newest list. */
    data class Accept(val shown: Bytes32) : TrustEvent

    /** A code matched [key]. [list] is the first list of someone new; [shown] is the hash of the change that waited. */
    data class Code(val key: Bytes32, val list: SignedDeviceList?, val shown: Bytes32?) : TrustEvent

    /** A friend is added without a code. */
    data class Add(val list: SignedDeviceList, val evidence: TrustEvidence) : TrustEvent

    /** The account is gone; its last list, when the server still shows it. */
    data class Deleted(val list: SignedDeviceList?) : TrustEvent

    /** Lists from before the first one held. */
    class EarlierLists(lists: List<SignedDeviceList>) : TrustEvent {
        val lists: List<SignedDeviceList> = java.util.List.copyOf(lists)

        override fun equals(other: Any?) = other is EarlierLists && lists == other.lists
        override fun hashCode() = lists.hashCode()
        override fun toString(): String = javaClass.simpleName
    }

    /** At the start of the app, for a change that waits. */
    data object Look : TrustEvent

    /** The own account: the list that this device signed or found. */
    data class Enrolled(val list: SignedDeviceList) : TrustEvent
}

/** What the rule may ask. The time is given. [entry] and [sharesActiveChat] are read only when a row needs them, since they cost a read of the store. */
class TrustContext(
    val nowMs: ULong,
    val isOwn: Boolean = false,
    val signed: CheckedSignatures = CheckedSignatures(),
    val sharesActiveChat: () -> Boolean = { false },
    val entry: () -> TrustEntry?,
)

data class TrustDecision(
    /** The row of the design that decided. */
    val row: String,
    /** The pin from now on; null when there is none. */
    val pin: ContactTrust?,
    val outcome: ListOutcome = ListOutcome.Unchanged,
    val notice: Notice? = null,
    val choice: TrustChoice? = null,
    /** Nothing was decided: fetch this and ask again. */
    val need: Need? = null,
    /** A change was taken, so what waited for it goes on. */
    val tookChange: Boolean = false,
    /** The event does not fit the pin (another change came, another key): the caller asks again. */
    val isStale: Boolean = false,
    /** The record's entry is still to be compared with the pin. */
    val comparesRecord: Boolean = false,
    /** The comparison with the record is done, and the same one is not made again. */
    val isCompared: Boolean = false,
) {
    sealed interface Need {
        data class Lists(val after: ULong) : Need
        data object FullChain : Need
    }

    /** The line a change leaves when nobody has to accept it. [isQuiet] is "Leo's key changed." with Check Code, else the settled line. */
    data class Notice(val isQuiet: Boolean, val isDevicesOnly: Boolean)
}

object TrustRule {
    fun decide(pin: ContactTrust?, event: TrustEvent, context: TrustContext): TrustDecision {
        // A change that nobody accepted, and the change is lost: the pin's own key is the question.
        val held = if (pin?.state == KeyState.Changed) pin.heldForReview(Place.Asked(context.nowMs)) else pin
        return when (event) {
            is TrustEvent.NewList -> newList(event.list, event.source, event.evidence, held, context)
            is TrustEvent.Record -> {
                val entry = if (held == null || context.isOwn) null else context.entry()
                if (held == null || entry == null) TrustDecision("R16", held) else compare(held, entry, event.evidence, context)
            }
            is TrustEvent.Accept -> accept(event.shown, held, context)
            is TrustEvent.Code -> matched(event, held, context)
            is TrustEvent.Add -> when {
                held == null -> firstContact(event.list, Place.Asked(context.nowMs), event.evidence, context)
                held.state == KeyState.Changed || held.pinnedKey != event.list.list.accountKey -> TrustDecision("P15", held, isStale = true)
                else -> TrustDecision("P14", held)
            }
            is TrustEvent.Deleted -> {
                if (held != null || event.list == null) TrustDecision("S1", held?.markedDeleted())
                else TrustDecision("S2", ContactTrust.firstContact(event.list, context.signed)?.markedDeleted())
            }
            is TrustEvent.EarlierLists -> {
                val longer = held?.withHistory(event.lists, context.signed)
                TrustDecision("S3", longer ?: held, isStale = held != null && longer == null)
            }
            TrustEvent.Look -> look(held, context)
            is TrustEvent.Enrolled -> pinned("S6", event.list, context) ?: badSignature(held)
        }
    }

    /** Whether the record says what the pin says already (R2, R4, R15), so there is nothing to decide. */
    fun agrees(pin: ContactTrust, entry: TrustEntry): Boolean =
        if (pin.state == KeyState.Changed) pin.candidate != null && settled(pin, entry, "R15") == null
        else entry.names(pin.pinnedKey) && (entry.mark == TrustMark.Checked) == (pin.state == KeyState.Verified)

    // Lists (section 3.2)

    private fun newList(list: SignedDeviceList, source: Place, evidence: TrustEvidence, before: ContactTrust?, context: TrustContext): TrustDecision {
        if (before == null) {
            return if (context.isOwn) pinned("S5", list, context) ?: badSignature(null) else firstContact(list, source, evidence, context)
        }
        // The newest list this phone has, or the one that waits: nothing new, whatever else waits.
        if (source is Place.Asked && (list.listHash == before.head.listHash || list.listHash == before.candidate?.head?.listHash)) return TrustDecision("L5", before)
        val places = ListPlaces(source, if (source is Place.Row) list.listHash else null, context.nowMs)
        var now = before.offer(listOf(list), places, context.signed)
        val missing = now.refusal as? ListRefusal.MissingVersions
        if (missing != null) when (val between = evidence.between) {
            FetchedLists.NotAsked -> return needing(TrustDecision.Need.Lists(missing.after), before, now.outcome)
            FetchedLists.Refused -> {}
            is FetchedLists.Lists -> {
                val isIn = between.lists.any { it.list.version == list.list.version }
                now = before.offer(if (isIn) between.lists else between.lists + list, places, context.signed)
                // The pin went back while they were fetched: asked again from where it is now. Else the server left a gap, and would again.
                val again = (now.refusal as? ListRefusal.MissingVersions)?.after
                if (again != null && again < evidence.after) return needing(TrustDecision.Need.Lists(again), before, now.outcome)
            }
        }
        if (now.refusal == ListRefusal.Fork) when (val full = evidence.full) {
            FetchedLists.NotAsked -> return needing(TrustDecision.Need.FullChain, before, now.outcome)
            FetchedLists.Refused -> {}
            is FetchedLists.Lists -> {
                now = before.offerServerChain(full.lists, places, context.signed)
                // It leaves the change that waits and not the pin: the newer change waits instead.
                if (now.refusal == ListRefusal.Fork && before.state == KeyState.Changed) now = before.held(full.lists, places)
            }
        }
        val (pin, outcome) = now
        return when (outcome) {
            is ListOutcome.Refused -> {
                val row = when (outcome.why) {
                    ListRefusal.ServerBehind -> "L7"
                    is ListRefusal.MissingVersions, ListRefusal.Fork -> "L8"
                    else -> "L1"
                }
                TrustDecision(row, before, outcome)
            }
            ListOutcome.Unchanged -> TrustDecision(if (pin == before) "L5" else "L6", pin, outcome)
            is ListOutcome.Accepted -> TrustDecision("L9", pin, outcome)
            is ListOutcome.Changed -> changed(pin, before, outcome, context.entry, context.isOwn)
        }
    }

    private val Offered.refusal: ListRefusal? get() = (outcome as? ListOutcome.Refused)?.why

    /** [pin] holds a change that just came. Whether it waits: only for friends whom a person checked. */
    private fun changed(
        pin: ContactTrust, before: ContactTrust, outcome: ListOutcome.Changed, readEntry: () -> TrustEntry?, isOwn: Boolean,
    ): TrustDecision {
        if (isOwn) return TrustDecision("L17", pin, outcome)
        val newKey = checkNotNull(pin.candidate).head.list.accountKey
        val entry = readEntry()
        if (before.state == KeyState.Changed) {
            val held = if (before.asksAboutTheKey && newKey == pin.pinnedKey) pin.askingAboutTheKey() else pin
            return settled(held, entry, "L18") ?: TrustDecision("L17", held, ListOutcome.Changed(checkNotNull(held.candidate).prompt))
        }
        val wasChecked = before.state == KeyState.Verified
        val isGuarded = wasChecked || entry?.mark == TrustMark.Checked
        if (newKey != pin.pinnedKey) {
            if (entry != null && entry.names(newKey)) when (entry.mark) {
                TrustMark.Checked -> return take(pin, "L10", verified = true)
                TrustMark.Accepted -> return take(pin, "L11", verified = false)
                TrustMark.Auto -> if (!wasChecked) return take(pin, "L14", verified = false, isQuiet = true)
            }
            if (!isGuarded) return take(pin, "L14", verified = false, isQuiet = true).copy(choice = TrustChoice(newKey, TrustMark.Auto, entry))
        } else if (!isGuarded) {
            return takenFork(pin, entry, "L15")
        }
        val held = pin.noting(friendChecked = true, pinChecked = wasChecked || entry == TrustEntry(pin.pinnedKey, TrustMark.Checked))
        return TrustDecision(if (newKey == pin.pinnedKey) "L16" else if (wasChecked) "L13" else "L12", held, outcome)
    }

    /** Another device list on the same key, of a friend whom nobody checked: a phone that was restored. */
    private fun takenFork(pin: ContactTrust, entry: TrustEntry?, row: String): TrustDecision =
        take(pin, row, verified = false, isQuiet = true)
            .copy(choice = if (entry == null) TrustChoice(pin.pinnedKey, TrustMark.Auto, null) else null)

    private fun firstContact(list: SignedDeviceList, source: Place, evidence: TrustEvidence, context: TrustContext): TrustDecision {
        val first = pinned("L4", list, context) ?: return badSignature(null)
        val pin = checkNotNull(first.pin)
        val entry = context.entry() ?: return first
        if (entry.names(pin.pinnedKey)) return if (entry.mark == TrustMark.Checked) first.copy(row = "L2", pin = pin.markedVerified()) else first
        if (entry.mark != TrustMark.Checked) return first.copy(comparesRecord = true)
        // Someone checked another key of theirs: decided before this one is ever trusted.
        val compared = compare(pin, entry, evidence, context)
        if (compared.need != null) return compared.copy(pin = null)
        // The lists around it were asked for; its own row gives this one its place.
        val placed = if (source is Place.Row) compared.pin?.offer(listOf(list), ListPlaces(source, list.listHash, context.nowMs), context.signed)?.pin else compared.pin
        val waits = if (placed?.state == KeyState.Changed) ListOutcome.Changed(placed.candidate?.prompt ?: ChangePrompt.IdentityChanged) else null
        return compared.copy(row = "L3", pin = placed, outcome = waits ?: first.outcome)
    }

    private fun pinned(row: String, list: SignedDeviceList, context: TrustContext): TrustDecision? =
        ContactTrust.firstContact(list, context.signed)?.let { TrustDecision(row, it, ListOutcome.Accepted(list.list.deviceIDs.toList(), emptyList())) }

    private fun badSignature(pin: ContactTrust?) = TrustDecision("L1", pin, ListOutcome.Refused(ListRefusal.BadSignature))

    // The record (section 3.3)

    private fun compare(pin: ContactTrust, entry: TrustEntry, evidence: TrustEvidence, context: TrustContext): TrustDecision {
        val isNamedChecked = entry.mark == TrustMark.Checked
        fun done(row: String, now: ContactTrust = pin) = TrustDecision(row, now, isCompared = true)
        if (pin.state == KeyState.Changed) {
            return settled(pin, entry, if (pin.isHeldForReview) "R14" else if (isNamedChecked) "R13" else "R12") ?: done("R15")
        }
        val isChecked = pin.state == KeyState.Verified
        fun repaired(row: String) = done(row).copy(choice = TrustChoice(pin.pinnedKey, TrustMark.Checked, entry, isRepair = true))
        if (entry.names(pin.pinnedKey)) {
            return when {
                isChecked -> if (isNamedChecked) done("R4") else repaired("R3")
                isNamedChecked -> done("R1", pin.markedVerified())
                else -> done("R2")
            }
        }

        // The record names another key. Where that one stands against the pin decides.
        val source = Place.Asked(context.nowMs)
        fun waits(row: String, held: ContactTrust) =
            done(row, held).copy(outcome = ListOutcome.Changed(held.candidate?.prompt ?: ChangePrompt.IdentityChanged))
        fun review(row: String) = waits(row, pin.heldForReview(source))
        fun heldAt(key: Bytes32, lists: List<SignedDeviceList>): TrustDecision {
            val held = ContactTrust.heldAt(key, lists, source, context.signed)?.keepingPlaces(pin) ?: return review("R5")
            return waits("R5", if (pin.deleted) held.markedDeleted() else held)
        }

        val key = Base64URL.decode(entry.key)?.let(Bytes32::of) ?: return if (isNamedChecked) review("R8") else done("R11")
        val local = pin.history + pin.chain
        if (local.any { it.list.accountKey == key }) {
            return if (isChecked) repaired("R6") else if (isNamedChecked) heldAt(key, local) else done("R9")
        }
        if (evidence.full == FetchedLists.NotAsked) return needing(TrustDecision.Need.FullChain, pin, ListOutcome.Unchanged)
        val full = (evidence.full as? FetchedLists.Lists)?.lists?.takeIf { ContactTrust.holdsFromFirst(it, pin.accountID, context.signed) }.orEmpty()
        val here = full.indexOfFirst { it.listHash == pin.head.listHash }
        // Nothing to read it from. A checked friend's pin waits for a person and is never taken on the server's word; anyone else's goes on,
        // and is looked at again with the next record.
        if (here < 0) return if (isNamedChecked) review("R8") else TrustDecision("R11", pin)
        if (full.take(here).any { it.list.accountKey == key }) {
            if (isChecked) return repaired("R6")
            if (isNamedChecked) return heldAt(key, full.take(here + 1))
            // It changed since the account last took their key, and nobody checked it: it goes on, and the chats say so once there is one here.
            if (!context.sharesActiveChat()) return TrustDecision("R9n", pin)
            return done("R9n").copy(notice = TrustDecision.Notice(isQuiet = true, isDevicesOnly = false), choice = TrustChoice(pin.pinnedKey, TrustMark.Auto, entry))
        }
        val later = full.drop(here + 1)
        if (later.none { it.list.accountKey == key }) return if (isNamedChecked) review("R8") else done("R11")
        // The account has a later key: the lists that lead to it go through the rules for lists.
        val (moved, outcome) = pin.offer(later, ListPlaces(source), context.signed)
        val row = if (isNamedChecked) "R7" else "R10"
        if (outcome !is ListOutcome.Changed) return if (isNamedChecked) review(row) else done(row)
        return changed(moved, pin, outcome, { entry }, context.isOwn).copy(row = row, isCompared = true)
    }

    // What a person does, and the rest (section 3.4)

    private fun accept(shown: Bytes32, pin: ContactTrust?, context: TrustContext): TrustDecision {
        val change = pin?.candidate ?: return TrustDecision("P5", pin)
        if (change.head.listHash != shown) return TrustDecision("P4", pin, isStale = true)
        val key = change.head.list.accountKey
        val isOfDevices = change.prompt == ChangePrompt.DevicesChanged
        val keepsMark = isOfDevices && change.pinWasVerified
        val out = take(pin, if (!isOfDevices) "P1" else if (keepsMark) "P2" else "P3", verified = keepsMark)
        if (context.isOwn) return out
        val entry = context.entry()
        return out.copy(
            choice = when {
                keepsMark -> chosen(key, TrustMark.Checked, entry)
                // Other devices say nothing new of a key that the record has an entry for.
                isOfDevices && entry != null -> null
                else -> chosen(key, TrustMark.Accepted, entry)
            },
        )
    }

    private fun matched(event: TrustEvent.Code, pin: ContactTrust?, context: TrustContext): TrustDecision {
        val key = event.key
        val choice = chosen(key, TrustMark.Checked, context.entry())
        if (pin == null) {
            val first = event.list?.takeIf { it.list.accountKey == key }?.let { pinned("P12", it, context) }
            return first?.copy(pin = first.pin?.markedVerified(), choice = choice) ?: TrustDecision("P15", null, isStale = true)
        }
        if (pin.state != KeyState.Changed && pin.pinnedKey == key) return TrustDecision("P6", pin.markedVerified(), choice = choice)
        val head = pin.candidate?.head
        if (pin.canSettleByKey && head != null && head.list.accountKey == key && head.listHash == event.shown) {
            return take(pin, if (pin.isHeldForReview) "P8" else "P7", verified = true).copy(choice = choice)
        }
        return TrustDecision(if (pin.state == KeyState.Changed) "P9" else "P15", pin, isStale = true)
    }

    private fun look(pin: ContactTrust?, context: TrustContext): TrustDecision {
        val nothing = TrustDecision("S4", pin)
        val change = pin?.candidate
        if (change == null || context.isOwn) return nothing
        val entry = context.entry()
        settled(pin, entry, "S4")?.let { return it }
        if (change.wasVerified || entry?.mark == TrustMark.Checked) return nothing
        if (change.prompt == ChangePrompt.DevicesChanged) return takenFork(pin, entry, "S4")
        val key = change.head.list.accountKey
        val says = entry == TrustEntry(key, TrustMark.Auto)
        return take(pin, "S4", verified = false, isQuiet = true).copy(choice = if (says) null else TrustChoice(key, TrustMark.Auto, entry))
    }

    // Parts

    /** A key that a person accepted or checked elsewhere settles the change that waits here; never a change of devices alone, never a key taken by itself. */
    private fun settled(pin: ContactTrust, entry: TrustEntry?, row: String): TrustDecision? {
        val head = pin.candidate?.head
        if (entry == null || entry.mark == TrustMark.Auto || !pin.canSettleByKey || head == null || !entry.names(head.list.accountKey)) return null
        return take(pin, row, verified = entry.mark == TrustMark.Checked).copy(isCompared = true)
    }

    private fun take(pin: ContactTrust, row: String, verified: Boolean, isQuiet: Boolean = false): TrustDecision {
        val new = pin.accepted(verified)
        val old = pin.head.list.deviceIDs
        val now = new.head.list.deviceIDs
        val isOfDevices = pin.candidate?.prompt == ChangePrompt.DevicesChanged
        return TrustDecision(
            row, new, ListOutcome.Accepted((now - old).sorted(), (old - now).sorted()), TrustDecision.Notice(isQuiet, isOfDevices), tookChange = true,
        )
    }

    /** A person's choice, unless the record says it already. */
    private fun chosen(key: Bytes32, mark: TrustMark, entry: TrustEntry?): TrustChoice? =
        if (entry != null && entry.names(key) && (entry.mark == mark || entry.mark == TrustMark.Checked)) null else TrustChoice(key, mark, entry)

    private fun needing(need: TrustDecision.Need, pin: ContactTrust, outcome: ListOutcome) = TrustDecision("fetch", pin, outcome, need = need)
}

/** The change that waits asks about the pinned key itself, not about another key or another device list. */
internal val ContactTrust.asksAboutTheKey: Boolean
    get() = candidate.let { it != null && it.prompt == ChangePrompt.IdentityChanged && it.head.list.accountKey == pinnedKey }

/**
 * Whether knowing the key settles the change that waits: a code that matched, or the account's record. Not for another device list on the same
 * key, of which the key says nothing.
 */
val ContactTrust.canSettleByKey: Boolean
    get() {
        val change = candidate
        if (change == null || change.prompt != ChangePrompt.IdentityChanged) return false
        return change.head.list.accountKey != pinnedKey || change.chain.any { it.listHash == head.listHash }
    }
