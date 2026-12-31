package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** `trust/trust-rule.json`: what the pinned iPhone rule decided, step by step, with the whole pin after each. */
class TrustRuleVectorTests {
    @Test fun `every step of the iPhone's walks is decided the same`() = vectors("trust/trust-rule.json") { file ->
        val account = file.hex("account")
        val names = Names(
            file.row("lists").run {
                names().toList().associateWith { name ->
                    val row = row(name)
                    SignedDeviceList(row.hex("dl"), row.hex("sig")).also {
                        assertEquals(row.text("list_hash"), it.listHash.hex, name)
                        assertEquals(hexOf(account), it.list.accountID.hex, name)
                        assertEquals(name != "m1x", it.isSignedByOwnKey, name)
                        row.done()
                    }
                }
            },
            file.row("keys").run { names().toList().associateWith { need(Bytes32.of(hex(it))) }.also { done() } },
            file.row("devices").run { names().toList().associateWith { need(ID16.of(hex(it))) }.also { done() } },
        )
        val rows = HashSet<String>()
        var steps = 0
        file.each("scripts") { script ->
            val walk = Walk(names, script.text("name"), script.on("own"), file.number("now_ms"))
            walk.start(script.text("start"), script.rowOrNull("start_pin"))
            script.each("steps") { rows += walk.play(it); steps++ }
        }
        assertEquals(ROWS, rows)
        // Fewer would mean that the file lost cases.
        expect(steps >= 400, "$steps steps")
        file.unused("choices", "signatures")
    }

    @Test fun `a choice leaves of each entry what it leaves on the iPhone`() {
        val file = fixtureOfVectors("trust/trust-rule.json")
        var count = 0
        file.each("choices") { row ->
            val puts = need(entry(row.text("puts")))
            val choice = TrustChoice(puts.key, puts.mark, entry(row.text("basis")), row.on("repair"))
            row.row("leaves").run {
                for (name in names().toList()) {
                    assertEquals(entry(text(name)), choice.appliedTo(entry(name)), "$row on $name")
                    count++
                }
                done()
            }
        }
        assertEquals(3 * 8 * 2 * 8, count)
    }

    private class Names(val lists: Map<String, SignedDeviceList>, val keys: Map<String, Bytes32>, val devices: Map<String, ID16>) {
        fun chain(text: String) = text.split(' ').map(lists::getValue)
        fun of(list: SignedDeviceList) = lists.entries.single { it.value == list }.key
        fun of(all: List<SignedDeviceList>) = all.joinToString(" ", transform = ::of)
        fun of(key: Bytes32) = keys.entries.single { it.value == key }.key
        fun of(device: ID16) = devices.entries.single { it.value == device }.key
        fun of(ids: Collection<ID16>) = ids.joinToString(" ") { of(it) }
        fun entry(text: String?): TrustEntry? = text?.let {
            val key = it.substringBeforeLast(' ')
            TrustEntry(if (key == "no-key") "no key" else Base64URL.encode(keys.getValue(key).raw), mark(it.substringAfterLast(' ')))
        }
    }

    private class Walk(private val names: Names, private val where: String, private val isOwn: Boolean, private val now: ULong) {
        private var pin: ContactTrust? = null
        private val signed = CheckedSignatures(names.lists.values)

        fun start(name: String, holds: Row?) {
            val asked = Place.Asked(1u)
            fun first(list: String) = ContactTrust.firstContact(names.lists.getValue(list))
            pin = when (name) {
                "nothing" -> null
                "m1, held, the change is lost" -> first("m1").heldAsChanged()
                "m2, and m3 waits" -> first("m2").offer(names.chain("m3"), asked).pin
                "m1 m2 d3 d4, and s3 waits" ->
                    StoredPin.ofChain(names.chain("m1 m2 d3 d4"), KeyState.Tofu, emptySet()).offerServerChain(names.chain("m1 m2 s3"), asked).pin
                else -> error("no such start: $name")
            }
            assertEquals(holds == null, pin == null, where)
            pin?.let { check(it, need(holds), "$where, at the start") }
        }

        fun play(step: Row): String {
            val at = "$where: $step"
            val before = pin
            val entry = names.entry(step.textOrNull("entry"))
            val shares = step.on("shares_a_chat")
            val context = TrustContext(now, isOwn, signed, { shares }) { entry }
            val event = event(step)
            val d = TrustRule.decide(before, event, context)
            assertEquals(step.text("row"), d.row, at)
            assertEquals(step.text("outcome"), text(d.outcome), at)
            assertEquals(step.textOrNull("notice"), d.notice?.let { (if (it.isQuiet) "quiet" else "settled") + if (it.isDevicesOnly) ", devices only" else "" }, at)
            val choice = step.rowOrNull("choice")?.run {
                val puts = need(names.entry(text("puts")))
                TrustChoice(puts.key, puts.mark, names.entry(textOrNull("basis")), on("repair")).also { done() }
            }
            assertEquals(choice, d.choice, at)
            assertEquals(step.textOrNull("need"), d.need?.let { if (it is TrustDecision.Need.Lists) "lists after ${it.after}" else "full chain" }, at)
            val flags = listOf("took change" to d.tookChange, "stale" to d.isStale, "compares record" to d.comparesRecord, "compared" to d.isCompared)
            assertEquals(step.text("flags"), flags.filter { it.second }.joinToString { it.first }, at)
            when (val holds = step.raw("pin")) {
                "as before" -> assertEquals(need(before), d.pin, at)
                null -> assertEquals(null, d.pin, at)
                else -> { check(holds is Map<*, *>, at); check(need(d.pin), step.row("pin"), at) }
            }
            pin = d.pin
            return d.row
        }

        private fun check(holds: Boolean, message: String) = expect(holds, message)

        private fun event(step: Row): TrustEvent {
            fun list(name: String) = step.textOrNull(name)?.let(names.lists::getValue)
            fun shown() = step.textOrNull("shown")?.let { names.lists.getValue(it).listHash }
            return when (val what = step.text("do")) {
                "list" -> TrustEvent.NewList(need(list("list")), place(step.text("from")), evidence(step))
                "record" -> TrustEvent.Record(evidence(step))
                "accept" -> TrustEvent.Accept(need(shown()))
                "code" -> TrustEvent.Code(names.keys.getValue(step.text("key")), list("list"), shown())
                "add" -> TrustEvent.Add(need(list("list")), evidence(step))
                "deleted" -> TrustEvent.Deleted(list("list"))
                "earlier lists" -> TrustEvent.EarlierLists(names.chain(step.text("lists")))
                "look" -> TrustEvent.Look
                "enrolled" -> TrustEvent.Enrolled(need(list("list")))
                else -> error("no such event: $what")
            }
        }

        private fun evidence(step: Row) = TrustEvidence(fetched(step.text("between")), step.number("after"), fetched(step.text("full")))
        private fun fetched(text: String) = when (text) {
            "not asked" -> FetchedLists.NotAsked
            "refused" -> FetchedLists.Refused
            else -> FetchedLists.Lists(names.chain(text))
        }

        private fun check(t: ContactTrust, holds: Row, where: String) = holds.run {
            assertEquals(text("state"), t.state.name.lowercase(), where)
            assertEquals(text("key"), names.of(t.pinnedKey), where)
            assertEquals(text("chain"), names.of(t.chain), where)
            assertEquals(text("history"), names.of(t.history), where)
            assertEquals(text("removed"), t.removed.map { "${names.of(it.key)}: ${text(it.value)}" }.sorted().joinToString(), where)
            assertEquals(text("known"), t.knownDevices.keys.map(names::of).sorted().joinToString(" "), where)
            assertEquals(text("retired"), t.retiredKeys.map(names::of).sorted().joinToString(" "), where)
            assertEquals(on("deleted"), t.deleted, where)
            val waits = rowOrNull("waits")
            assertEquals(waits == null, t.candidate == null, where)
            t.candidate?.let { c ->
                need(waits).run {
                    assertEquals(text("chain"), names.of(c.chain), where)
                    assertEquals(text("asks"), swift(c.prompt.name), where)
                    assertEquals(text("from"), text(c.source), where)
                    assertEquals(text("places"), c.places.entries.sortedBy { it.key }.joinToString { "${it.key}: ${text(it.value)}" }, where)
                    assertEquals(number("base_version"), c.baseVersion, where)
                    assertEquals(on("friend_was_checked"), c.wasVerified, where)
                    assertEquals(on("pin_was_checked"), c.pinWasVerified, where)
                    done()
                }
            }
            done()
        }

        private fun text(place: Place) = when (place) { is Place.Row -> "row ${place.q}"; is Place.Asked -> "asked at ${place.atMs}" }

        private fun place(text: String): Place {
            val number = text.substringAfterLast(' ').toULong()
            return if (text.startsWith("row ")) Place.Row(number, 0u) else { check(text.startsWith("asked at "), text); Place.Asked(number) }
        }

        private fun text(outcome: ListOutcome): String = when (outcome) {
            ListOutcome.Unchanged -> "unchanged"
            is ListOutcome.Accepted -> "accepted, added [${names.of(outcome.added)}], removed [${names.of(outcome.removed)}]"
            is ListOutcome.Changed -> "changed, ${swift(outcome.prompt.name)}"
            is ListOutcome.Refused -> when (val why = outcome.why) {
                is ListRefusal.MissingVersions -> "refused, versions missing after ${why.after}"
                else -> "refused, ${swift(why.toString())}"
            }
        }
    }

    private companion object {
        /** Every row of the design (docs/research/messages-trust-serial.md of the iPhone, section 3), and the two answers "fetch this first". */
        val ROWS = (1..18).map { "L$it" }.toSet() + (1..16).map { "R$it" } + "R9n" + listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 12, 14, 15).map { "P$it" } + (1..6).map { "S$it" } + "fetch"

        fun swift(name: String) = name.replaceFirstChar(Char::lowercase)
        fun mark(name: String) = TrustMark.entries.single { it.name.lowercase() == name }
        fun entry(text: String): TrustEntry? = if (text == "nothing") null else TrustEntry(text.substringBefore(' '), mark(text.substringAfter(' ')))
    }
}
