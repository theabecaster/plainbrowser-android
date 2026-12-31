package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * A friend whose key changes twice, and two servers' lies about her: the same key with other devices, and another key, both leaving her chain
 * after version 2. [full] has one more list under the second key, which makes far more pins.
 */
private class Story(full: Boolean) {
    val main: List<SignedDeviceList>
    val devicesFork: List<SignedDeviceList>
    val keyFork: List<SignedDeviceList>
    val sameKeyThird: SignedDeviceList
    val lists: List<SignedDeviceList>
    val signed: CheckedSignatures
    private val names: Map<Bytes32, String>

    init {
        val ana = TestAccount(1, device = id(0x11))
        val first = ana.head
        val second = ana.publish(listOf(id(0x12)))
        val devices = ana.copy()
        val other = ana.copy()
        sameKeyThird = ana.copy().publish(listOf(id(0x23)))
        main = listOfNotNull(
            first, second, ana.replaceKey(id(0x13)), if (full) ana.publish(listOf(id(0x14))) else null, ana.replaceKey(id(0x15)),
        )
        devicesFork = listOf(first, second, devices.publish(listOf(id(0x21))), devices.publish(listOf(id(0x22))))
        keyFork = listOf(first, second, other.replaceKey(id(0x31)))
        lists = main + devicesFork.drop(2) + keyFork.drop(2) + sameKeyThird
        signed = CheckedSignatures(lists)
        names = lists.map { it.listHash }.zip(main.map { "m${it.list.version}" } + listOf("d3", "d4", "k3", "s3")).toMap()
    }

    val keys = listOf(main[0], main[2], main.last(), keyFork[2]).map { it.list.accountKey } + AccountKey().publicKey
    private val chains = listOf(main, main.dropLast(1), main.take(2), devicesFork, keyFork)
    val entries: List<TrustEntry?> =
        listOf(null) + keys.flatMap { key -> TrustMark.entries.map { TrustEntry(key, it) } } + TrustEntry("no key", TrustMark.Checked)

    /** With the chains that hold [list], and one that does not: a server that contradicts itself. */
    private fun evidence(list: SignedDeviceList? = null): List<TrustEvidence> {
        val shown = if (list == null) chains else chains.filter { list in it } + chains.filter { list !in it }.take(1)
        return listOf(TrustEvidence(), TrustEvidence(FetchedLists.Refused, full = FetchedLists.Refused)) +
            (shown + listOf(main.reversed())).map { TrustEvidence(FetchedLists.Lists(it), full = FetchedLists.Lists(it)) }
    }

    /** The server showed a list, and a chain that does not hold it. */
    fun contradicts(event: TrustEvent): Boolean =
        event is TrustEvent.NewList && event.evidence.full.let { it is FetchedLists.Lists && event.list !in it.lists }

    val events: List<TrustEvent> = buildList {
        add(TrustEvent.Look)
        add(TrustEvent.Deleted(null))
        add(TrustEvent.Deleted(main[3]))
        add(TrustEvent.EarlierLists(main))
        add(TrustEvent.EarlierLists(main.take(1)))
        for (list in lists) {
            add(TrustEvent.Accept(list.listHash))
            add(TrustEvent.Add(list, TrustEvidence(FetchedLists.Refused, full = FetchedLists.Lists(main))))
            for (evidence in evidence(list)) {
                add(TrustEvent.NewList(list, Place.Row(40u + list.list.version, 0u), evidence))
                add(TrustEvent.NewList(list, asked(9u), evidence))
            }
        }
        for (evidence in evidence()) add(TrustEvent.Record(evidence))
        for (key in keys) {
            add(TrustEvent.Code(key, null, null))
            for (list in lists) if (list.list.accountKey == key) add(TrustEvent.Code(key, list, list.listHash))
        }
    }

    private fun name(list: SignedDeviceList?) = list?.let { names[it.listHash] ?: "?" } ?: "-"
    private fun name(pin: ContactTrust?): String = if (pin == null) "none" else {
        val waits = pin.candidate?.let { " waits ${it.chain.map(::name)} ${it.prompt} friend ${it.wasVerified} pin ${it.pinWasVerified}" }
        "${pin.state} ${(pin.history + pin.chain).map(::name)}${waits.orEmpty()}"
    }

    private fun name(lists: FetchedLists) = if (lists is FetchedLists.Lists) lists.lists.joinToString(",") { name(it) } else lists.toString()

    /** One combination in words, for a failure. */
    fun tell(pin: ContactTrust?, event: TrustEvent, entry: TrustEntry?, again: TrustDecision?): String {
        val what = when (event) {
            is TrustEvent.NewList -> "list ${name(event.list)} ${event.source} full ${name(event.evidence.full)}"
            is TrustEvent.Record -> "record full ${name(event.evidence.full)}"
            is TrustEvent.Accept -> "accept ${names[event.shown]}"
            is TrustEvent.Code -> "code K${keys.indexOf(event.key)} ${name(event.list)}"
            is TrustEvent.Add -> "add ${name(event.list)}"
            else -> event.javaClass.simpleName
        }
        val says = if (entry == null) "no entry" else "K${keys.indexOfFirst(entry::names)} ${entry.mark}"
        return "${name(pin)} + $what + $says" + again?.let { "; again ${it.row} ${name(it.pin)}" }.orEmpty()
    }
}

/** What tells two pins apart for the rule. The places of removals and the keys of devices do not. */
private fun shape(t: ContactTrust?): List<Any?> = listOf(
    t?.state, t?.chain?.first(), t?.head, t?.candidate?.head, t?.candidate?.chain?.size, t?.history?.size, t?.candidate?.prompt,
    t?.candidate?.wasVerified, t?.candidate?.pinWasVerified, t?.deleted,
)

/**
 * The Swift TrustRuleTests: the rule over every state it can reach from nothing, with every event and every entry, against the statements of
 * the design (docs/research/messages-trust-serial.md of the iPhone, 3.5).
 */
class TrustRuleTests {
    private val story = Story(full = System.getenv("PLAIN_SLOW_TESTS") == "1")

    private fun decide(pin: ContactTrust?, event: TrustEvent, entry: TrustEntry?) =
        TrustRule.decide(pin, event, TrustContext(nowMs = 9u, signed = story.signed, sharesActiveChat = { true }) { entry })

    /** Nothing, and pins as they may be in the store: held with the change lost, and held for a friend nobody checked. */
    private fun stored(): List<ContactTrust?> {
        val key = ContactTrust.firstContact(story.main[1]).offer(listOf(story.main[2]), asked(1u)).pin
        val devices = StoredPin.ofChain(story.devicesFork, KeyState.Tofu, emptySet()).offerServerChain(story.main.take(2) + story.sameKeyThird, asked(1u)).pin
        return listOf(null, ContactTrust.firstContact(story.main[0]).heldAsChanged(), key, devices)
    }

    private class Found {
        val rows = HashSet<String>()
        val broken = LinkedHashMap<String, String>()
        val pins = HashMap<List<Any?>, ContactTrust?>()
        var combinations = 0
    }

    private fun isTrusted(pin: ContactTrust?) = pin != null && pin.state != KeyState.Changed

    /** The rows after which the record's entry is not compared again. */
    private val compared = (1..10).map { "R$it" } + (12..15).map { "R$it" } + listOf("R9n", "L3", "L18")

    private fun isCompared(row: String, event: TrustEvent, pin: ContactTrust?, isSaid: Boolean): Boolean = when (row) {
        // At the start of the app only a change that the record settles.
        "S4" -> isSaid
        // Nothing to compare with, or the server's chain has not the key. Without a good chain it is asked again.
        "R11" -> ((event as TrustEvent.Record).evidence.full as? FetchedLists.Lists)?.lists.orEmpty().let { it.firstOrNull() == story.main[0] && need(pin).head in it }
        else -> row in compared
    }

    /** Every event and entry on one pin. */
    private fun walk(before: ContactTrust?): Found {
        val found = Found()
        // A pin that is held with the change lost is read as held for review.
        val normal = if (before?.state == KeyState.Changed) before.heldForReview(asked(9u)) else before
        val held = normal?.candidate
        val keyBefore = normal?.pinnedKey
        val stateBefore = normal?.state
        for (event in story.events) for (entry in story.entries) {
            found.combinations++
            val d = decide(before, event, entry)
            val after = d.pin
            fun check(holds: Boolean, statement: String, then: TrustDecision? = null) {
                if (!holds) found.broken.computeIfAbsent("$statement at ${d.row}") { story.tell(before, event, entry, then) }
            }
            found.rows += d.row
            found.pins[shape(after)] = after
            val person = when (event) {
                is TrustEvent.Accept -> held?.head?.takeIf { it.listHash == event.shown }?.list?.accountKey
                is TrustEvent.Code -> event.key
                else -> null
            }
            fun says(field: String, expected: Any?, found: Any?) = check(expected == found, "$field is $found")
            if (d.need != null) {
                val newest = held?.head ?: normal?.head
                val isGap = event is TrustEvent.NewList && newest != null && event.list.list.version > newest.list.version + 1uL
                says("need", if (isGap) TrustDecision.Need.Lists(need(newest).list.version) else TrustDecision.Need.FullChain, d.need)
                check(!d.tookChange && !d.isStale && !d.comparesRecord && !d.isCompared, "a request decides nothing")
                check(after == before || after == normal, "a request changes nothing")
                check(d.choice == null && d.notice == null, "a request says nothing")
                continue
            }
            // What the engine does next hangs on these.
            // Someone new whose record leads on to a later key: that change is taken in the same step.
            val offered = when (event) { is TrustEvent.NewList -> event.list; is TrustEvent.Add -> event.list; else -> null }
            val keyFrom = if (d.row == "L3") need(offered).list.accountKey else keyBefore
            val isTaken = (normal != null || d.row == "L3") && isTrusted(after) && (held != null || need(after).pinnedKey != keyFrom || d.row == "L15")
            val isOfDevices = isTaken && if (held == null) d.row == "L15" else held.prompt == ChangePrompt.DevicesChanged && need(after).pinnedKey == keyBefore
            val isSaid = isTaken && !isOfDevices && entry != null && entry.names(need(after).pinnedKey) && entry.mark != TrustMark.Auto
            says("tookChange", isTaken, d.tookChange)
            val line = if (d.row == "R9n") TrustDecision.Notice(isQuiet = true, isDevicesOnly = false)
            else if (isTaken) TrustDecision.Notice(isQuiet = person == null && !isSaid, isDevicesOnly = isOfDevices) else null
            says("notice", line, d.notice)
            says("comparesRecord", d.row == "L4" && entry != null && !entry.names(need(after).pinnedKey), d.comparesRecord)
            if (event !is TrustEvent.EarlierLists) says("isStale", d.row in setOf("P4", "P9", "P15"), d.isStale)
            says("isCompared", isCompared(d.row, event, normal, isSaid), d.isCompared)
            val ids = after?.head?.list?.deviceIDs.orEmpty()
            when {
                d.row == "L3" && isTrusted(after) -> says("outcome", accepted(need(offered).list.deviceIDs.sorted()), d.outcome)
                isTaken -> {
                    val old = need(normal).head.list.deviceIDs
                    says("outcome", accepted((ids - old).sorted(), (old - ids).sorted()), d.outcome)
                }
                d.row in setOf("L2", "L4", "P12") -> says("outcome", accepted(ids.sorted()), d.outcome)
                after?.state == KeyState.Changed && stateBefore != KeyState.Changed || d.outcome is ListOutcome.Changed ->
                    says("outcome", need(after?.candidate).prompt.let(ListOutcome::Changed), d.outcome)
            }
            // 1. A checked friend's new key is trusted only by a person's act.
            if (after != null && isTrusted(after) && (after.pinnedKey != keyBefore || stateBefore == KeyState.Changed)) {
                val wasChecked = stateBefore == KeyState.Verified || held?.wasVerified == true || entry?.mark == TrustMark.Checked
                val isNamed = entry != null && entry.names(after.pinnedKey) && entry.mark != TrustMark.Auto
                if (wasChecked && after.pinnedKey != keyBefore) check(person == after.pinnedKey || isNamed || event is TrustEvent.Deleted, "1")
                // 6 and 7. What ends a hold.
                if (held != null) {
                    val isLook = event == TrustEvent.Look && !held.wasVerified && entry?.mark != TrustMark.Checked
                    check(person == held.head.list.accountKey || isNamed || isLook, "6")
                    // A list that brings another key makes it a change of key.
                    if (held.prompt == ChangePrompt.DevicesChanged) check(event is TrustEvent.Accept || isLook || after.pinnedKey != keyBefore, "7")
                }
            }
            // 2. A check ends only by a hold, or by a key that a person accepted elsewhere.
            if (stateBefore == KeyState.Verified && after?.state == KeyState.Tofu) {
                check(entry != null && entry.names(after.pinnedKey) && entry.mark == TrustMark.Accepted, "2")
            }
            check(normal == null || after != null, "a pin never goes")
            // 3. A check starts only from a code that matched, the record, or a hold that kept it.
            fun isByCode(pin: ContactTrust) = event is TrustEvent.Code && event.key == pin.pinnedKey || entry == TrustEntry(pin.pinnedKey, TrustMark.Checked)
            if (after?.state == KeyState.Verified && !(stateBefore == KeyState.Verified && keyBefore == after.pinnedKey)) {
                check(isByCode(after) || held?.pinWasVerified == true && keyBefore == after.pinnedKey, "3")
            }
            if (after?.candidate?.pinWasVerified == true && held?.pinWasVerified != true) check(stateBefore == KeyState.Verified || isByCode(after), "3 (hold)")
            // 4. What is taken by itself never says checked, and never replaces what does.
            val choice = d.choice
            if (choice != null) {
                val then = choice.appliedTo(entry)
                if (choice.mark == TrustMark.Auto) {
                    check(entry?.mark != TrustMark.Checked && then?.mark == TrustMark.Auto && after?.state == KeyState.Tofu, "4")
                }
                check(then != entry, "a choice says something new")
                val isPerson = event is TrustEvent.Accept || event is TrustEvent.Code
                check(isPerson || choice.mark == TrustMark.Auto || choice.isRepair, "a person's mark comes from a person")
                if (entry?.mark == TrustMark.Checked && then?.mark != TrustMark.Checked) check(event is TrustEvent.Accept, "the record's mark never goes")
            }
            if (normal?.deleted == true) check(after?.deleted == true, "deleted stays")
            // 5. The same again changes nothing more.
            if (event is TrustEvent.EarlierLists || story.contradicts(event)) continue
            val again = decide(after, event, if (choice == null) entry else choice.appliedTo(entry))
            check(again.need == null || !isTrusted(after), "5 (asks again)", again)
            if (again.need == null) check(again.pin == after && again.notice == null && again.choice == null, "5", again)
        }
        return found
    }

    @Test fun everyStateEventAndEntryKeepsTheStatements() {
        val seen = HashSet<List<Any?>>()
        val rows = HashSet<String>()
        val broken = LinkedHashMap<String, String>()
        var combinations = 0
        var next = stored().onEach { seen += shape(it) }
        while (next.isNotEmpty()) {
            val found = next.toTypedArray().let { pins -> java.util.stream.IntStream.range(0, pins.size).parallel().mapToObj { walk(pins[it]) }.toList() }
            next = buildList {
                for (f in found) {
                    rows += f.rows
                    f.broken.forEach { (what, example) -> broken.putIfAbsent(what, example) }
                    combinations += f.combinations
                    for ((shape, pin) in f.pins) if (seen.add(shape)) add(pin)
                }
            }
        }
        assertEquals("", broken.entries.joinToString("\n") { "${it.key}: ${it.value}" })
        // 8. Every row decides somewhere, and nothing falls outside of them.
        val all = (1..18).map { "L$it" } + (1..16).map { "R$it" } + "R9n" + (1..9).map { "P$it" } + listOf("P12", "P14", "P15", "S1", "S2", "S3", "S4", "fetch")
        assertEquals(all.sorted(), rows.sorted())
        println("trust rule: ${seen.size} pins, $combinations combinations")
        expect(combinations > 100_000, "$combinations")
    }

    /** The three that a review found without a test, and those beside them, one by one. */
    @Test fun `what the engine does next is said in every case`() {
        val first = story.main[0]
        val pin = ContactTrust.firstContact(first)
        val other = AccountKey().publicKey
        fun flags(d: TrustDecision) = listOf(d.row, "compares".takeIf { d.comparesRecord }, "compared".takeIf { d.isCompared }, "stale".takeIf { d.isStale }, "took".takeIf { d.tookChange })
            .filterNotNull().joinToString(" ")
        fun full(vararg lists: SignedDeviceList) = TrustEvent.Record(TrustEvidence(full = FetchedLists.Lists(lists.toList())))
        val refused = TrustEvent.Record(TrustEvidence(full = FetchedLists.Refused))
        val accepted = TrustEntry(other, TrustMark.Accepted)

        for (event in listOf(TrustEvent.NewList(first, row(1), TrustEvidence()), TrustEvent.Add(first, TrustEvidence()))) {
            assertEquals("L4 compares", flags(decide(null, event, accepted)))
            assertEquals("L4 compares", flags(decide(null, event, TrustEntry(other, TrustMark.Auto))))
            assertEquals("L4", flags(decide(null, event, TrustEntry(pin.pinnedKey, TrustMark.Accepted))))
            assertEquals("L4", flags(decide(null, event, null)))
            assertEquals("L2", flags(decide(null, event, TrustEntry(pin.pinnedKey, TrustMark.Checked))))
        }
        // The chain could not be read, or has not the pin's own list: the next record is compared again.
        assertEquals("R11", flags(decide(pin, refused, accepted)))
        assertEquals("R11", flags(decide(pin, full(story.main[1], first), accepted)))
        assertEquals("R11", flags(decide(ContactTrust.firstContact(story.main.last()), full(first), accepted)))
        // It was read, and nobody there has the key; or the record's key is none.
        assertEquals("R11 compared", flags(decide(pin, full(first, story.main[1]), accepted)))
        assertEquals("R11 compared", flags(decide(pin, refused, TrustEntry("no key", TrustMark.Accepted))))

        val waits = ContactTrust.firstContact(story.main[1]).offer(listOf(story.main[2]), row(5)).pin
        val newer = story.main[2]
        assertEquals("P4 stale", flags(decide(waits, TrustEvent.Accept(first.listHash), null)))
        assertEquals("P1 took", flags(decide(waits, TrustEvent.Accept(newer.listHash), null)))
        assertEquals("P5", flags(decide(pin, TrustEvent.Accept(newer.listHash), null)))
        assertEquals("P5", flags(decide(null, TrustEvent.Accept(newer.listHash), null)))
        assertEquals("P9 stale", flags(decide(waits, TrustEvent.Code(newer.list.accountKey, null, first.listHash), null)))
        assertEquals("P7 took", flags(decide(waits, TrustEvent.Code(newer.list.accountKey, null, newer.listHash), null)))
        assertEquals("P15 stale", flags(decide(pin, TrustEvent.Code(other, null, null), null)))
        assertEquals("P15 stale", flags(decide(null, TrustEvent.Code(other, first, null), null)))
        assertEquals("P15 stale", flags(decide(null, TrustEvent.Code(other, null, null), null)))
        assertEquals("P12", flags(decide(null, TrustEvent.Code(pin.pinnedKey, first, null), null)))
        assertEquals("P15 stale", flags(decide(pin, TrustEvent.Add(story.main.last(), TrustEvidence()), null)))
        assertEquals("P15 stale", flags(decide(waits, TrustEvent.Add(story.main[1], TrustEvidence()), null)))
        assertEquals("P14", flags(decide(pin, TrustEvent.Add(first, TrustEvidence()), null)))

        val late = ContactTrust.firstContact(story.main[1])
        assertEquals("S3", flags(decide(late, TrustEvent.EarlierLists(listOf(first)), null)))
        assertEquals("S3", flags(decide(late, TrustEvent.EarlierLists(story.main), null)), "none before it but the first")
        assertEquals("S3 stale", flags(decide(ContactTrust.firstContact(story.main[2]), TrustEvent.EarlierLists(listOf(first)), null)), "a gap")
        assertEquals("S3", flags(decide(null, TrustEvent.EarlierLists(listOf(first)), null)))
    }

    /** The own account, which the walk above leaves out: its lists are taken without the record, and its change waits for a person. */
    @Test fun `the own account asks no record`() {
        val me = TestAccount(1, device = id(0x11))
        val first = me.head
        val second = me.publish(listOf(id(0x12)))
        val replaced = me.replaceKey(id(0x13))
        val own = TrustContext(nowMs = 9u, isOwn = true) { throw AssertionError("the record is not asked") }
        fun decide(pin: ContactTrust?, event: TrustEvent) = TrustRule.decide(pin, event, own)
        fun list(list: SignedDeviceList) = TrustEvent.NewList(list, row(5), TrustEvidence())
        val forged = SignedDeviceList(first.dl, second.sig)

        val start = decide(null, list(first))
        assertEquals("S5" to accepted(listOf(id(0x11))), start.row to start.outcome)
        val pin = need(start.pin)
        val enrolled = decide(pin, TrustEvent.Enrolled(second))
        assertEquals("S6" to accepted(listOf(id(0x11), id(0x12))), enrolled.row to enrolled.outcome)
        assertEquals(second, enrolled.pin?.head)
        val bad = decide(pin, TrustEvent.Enrolled(forged))
        assertEquals(TrustDecision("L1", pin, refused(ListRefusal.BadSignature)), bad)
        assertEquals(TrustDecision("L1", null, refused(ListRefusal.BadSignature)), decide(null, list(forged)))
        val next = need(decide(pin, list(second)).also { assertEquals("L9", it.row) }.pin)
        val waits = decide(next, list(replaced))
        assertEquals("L17" to identityChanged, waits.row to waits.outcome)
        assertEquals(KeyState.Changed, waits.pin?.state)
        assertEquals("S4", decide(waits.pin, TrustEvent.Look).row)
        assertEquals(waits.pin, decide(waits.pin, TrustEvent.Look).pin)
        assertEquals("R16", decide(next, TrustEvent.Record(TrustEvidence())).row)
        val taken = decide(waits.pin, TrustEvent.Accept(replaced.listHash))
        assertEquals("P1", taken.row)
        expect(taken.choice == null && taken.tookChange && taken.pin?.state == KeyState.Tofu && taken.pin.head == replaced)
    }

    /** In a friend's own record there is no chat with them yet: the key that changed goes on, and is asked again later. */
    @Test fun `without a chat a key that changed long ago leaves no line`() {
        val pin = ContactTrust.firstContact(story.main.last())
        val entry = TrustEntry(story.main[0].list.accountKey, TrustMark.Accepted)
        val event = TrustEvent.Record(TrustEvidence(full = FetchedLists.Lists(story.main)))
        val quiet = TrustRule.decide(pin, event, TrustContext(nowMs = 9u) { entry })
        assertEquals(TrustDecision("R9n", pin), quiet)
        val told = decide(pin, event, entry)
        assertEquals(TrustDecision.Notice(isQuiet = true, isDevicesOnly = false), told.notice)
        assertEquals(TrustChoice(pin.pinnedKey, TrustMark.Auto, entry), told.choice)
    }

    @Test fun `agreeing with the record is having nothing to decide`() {
        val pin = ContactTrust.firstContact(story.main[0])
        val key = pin.pinnedKey
        fun agrees(pin: ContactTrust, key: Bytes32, mark: TrustMark) = TrustRule.agrees(pin, TrustEntry(key, mark))
        expect(agrees(pin, key, TrustMark.Auto) && agrees(pin, key, TrustMark.Accepted) && !agrees(pin, key, TrustMark.Checked))
        expect(agrees(pin.markedVerified(), key, TrustMark.Checked) && !agrees(pin.markedVerified(), key, TrustMark.Accepted))
        expect(!agrees(pin, story.keys[1], TrustMark.Accepted))
        val waits = ContactTrust.firstContact(story.main[1]).offer(listOf(story.main[2]), asked(1u)).pin
        expect(agrees(waits, key, TrustMark.Accepted) && !agrees(waits, story.keys[1], TrustMark.Accepted))
        expect(!agrees(pin.heldAsChanged(), key, TrustMark.Checked), "the change is lost")
    }

    @Test fun `the row of the accepted list gives its removals their place`() {
        val ana = TestAccount(1, device = id(0x11))
        val first = ana.publish(listOf(id(0x12)))
        val second = ana.publish(removing = setOf(id(0x12)))
        val pin = ContactTrust.firstContact(first).offer(listOf(second), asked(5u)).pin
        assertEquals(mapOf(id(0x12) to asked(5u)), pin.removed)
        val now = decide(pin, TrustEvent.NewList(second, row(70), TrustEvidence()), null)
        assertEquals("L6", now.row)
        assertEquals(mapOf(id(0x12) to row(70)), now.pin?.removed)
    }

    /** The record says that the key was checked, the pin did not know yet: an Accept of other devices keeps the mark. */
    @Test fun `other devices on a key that was checked elsewhere keep the check`() {
        val ana = TestAccount(1, device = id(0x11))
        val first = ana.head
        val mine = ana.copy().publish(listOf(id(0x12)))
        val theirs = ana.publish(listOf(id(0x13)))
        val pin = ContactTrust.firstContact(first).offer(listOf(mine), row(10)).pin
        assertEquals(KeyState.Tofu, pin.state)
        val entry = TrustEntry(pin.pinnedKey, TrustMark.Checked)
        val full = TrustEvidence(full = FetchedLists.Lists(listOf(first, theirs)))
        val held = decide(pin, TrustEvent.NewList(theirs, row(20), full), entry)
        assertEquals("L16" to devicesChanged, held.row to held.outcome)
        expect(held.pin?.candidate?.wasVerified == true && held.pin?.candidate?.pinWasVerified == true)
        val taken = decide(held.pin, TrustEvent.Accept(theirs.listHash), entry)
        assertEquals("P2" to KeyState.Verified, taken.row to taken.pin?.state)
        assertEquals(theirs, taken.pin?.head)
    }

    @Test fun `a checked key is written again over an earlier one of the record`() {
        val pin = ContactTrust.firstContact(story.main[1]).offer(listOf(story.main[2]), row(5)).pin.accepted(verified = true)
        val entry = TrustEntry(story.main[1].list.accountKey, TrustMark.Checked)
        val now = decide(pin, TrustEvent.Record(TrustEvidence()), entry)
        assertEquals(TrustDecision("R6", pin, choice = TrustChoice(pin.pinnedKey, TrustMark.Checked, entry, isRepair = true), isCompared = true), now)
    }

    @Test fun `a change that is lost asks about the pin itself`() {
        val lost = ContactTrust.firstContact(story.main[0]).heldAsChanged()
        val now = need(decide(lost, TrustEvent.Look, null).pin)
        expect(now.state == KeyState.Changed && now.isHeldForReview)
        assertEquals(asked(9u), now.candidate?.source)
    }
}
