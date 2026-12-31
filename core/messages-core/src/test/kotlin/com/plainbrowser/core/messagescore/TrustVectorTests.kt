package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** `device-list-cases.json`: scripts that the pinned iPhone code played, with the whole pin after every step. */
class TrustVectorTests {
    @Test fun `every step of the iPhone's scripts gives the same pin`() = vectors("device-list-cases.json") { file ->
        val names = file.row("devices").run { names().associateBy { need(ID16.of(hex(it))) }.also { done() } }
        val lists = file.row("lists").run {
            names().toList().associateWith { name ->
                val row = row(name)
                SignedDeviceList(row.hex("dl"), row.hex("sig")).also {
                    assertEquals(row.text("list_hash"), it.listHash.hex, name)
                    assertArrayEquals(it.dl, it.list.encoded(), name)
                    assertEquals("wrong signature" !in name, it.isSignedByOwnKey, name)
                    row.done()
                }
            }
        }
        assertEquals(22, lists.size)
        val mine = file.text("account")
        for ((name, list) in lists) assertEquals(name != "2 of another account", list.list.accountID.hex == mine, name)
        val script = Script(lists, names)
        file.each("first_contact") { script.play(it, "first contact") }
        assertEquals(26, file.rows("scripts").size)
        file.each("scripts") { row ->
            val name = row.text("name")
            script.pin = null
            row.each("steps") { script.play(it, name) }
        }
        file.each("refused") { row -> refuses(errorNamed(row.text("error")), row.text("name")) { DeviceList.parse(row.hex("dl")) } }
        checkSignatures(file, lists.values.map { hexOf(it.sig) }, wrong = 2)
    }

    private class Script(private val lists: Map<String, SignedDeviceList>, private val devices: Map<ID16, String>) {
        var pin: ContactTrust? = null

        fun play(step: Row, where: String) {
            val before = pin
            val said = when (val what = step.text("do")) {
                "first contact" -> {
                    pin = null
                    val list = lists.getValue(step.text("list"))
                    val k = step.textOrNull("k")
                    try {
                        pin = ContactTrust.firstContact(list, k)
                        "pinned"
                    } catch (refusal: PinException) {
                        "refused, ${refusal.error.name.replaceFirstChar(Char::lowercase)}"
                    }
                }
                "offer" -> taken(need(before).offer(offered(step), place(step.text("from"))))
                "offer the server's whole chain" -> taken(need(before).offerServerChain(offered(step), place(step.text("from"))))
                "accept" -> { pin = need(before).accepted(step.on("verified")); "done" }
                "mark verified" -> { pin = need(before).markedVerified(); "done" }
                "add history" -> need(before).withHistory(offered(step))?.let { pin = it; "added" } ?: "refused"
                "look up the sender's device" -> {
                    val device = devices.entries.single { it.value == step.text("device") }.key
                    val queue = if (step.isNull("queue")) null else Place.Row(step.number("queue"), 0u)
                    when (need(before).senderDevice(device, queue, step.number("now"))) {
                        is SenderDevice.Trusted -> "trusted"
                        is SenderDevice.Candidate -> "candidate"
                        SenderDevice.Unknown -> "unknown"
                    }
                }
                else -> error("no such step: $what")
            }
            assertEquals(step.text("is"), said, "$where: $step")
            val holds = step.rowOrNull("holds")
            assertEquals(holds == null, pin == null, where)
            if (holds != null) check(holds, need(pin), "$where: $step")
            // Every pin of the scripts reads back from the store as it was.
            pin?.let { assertEquals(it, StoredPin.decode(StoredPin.encode(it)), where) }
        }

        private fun offered(step: Row) = step.texts("lists").map(lists::getValue)
        private fun taken(offered: Offered): String { pin = offered.pin; return text(offered.outcome) }

        private fun check(holds: Row, t: ContactTrust, where: String) {
            assertEquals(holds.text("state"), t.state.name.lowercase(), where)
            assertEquals(holds.texts("chain"), t.chain.map(::name), where)
            assertEquals(holds.texts("history"), t.history.map(::name), where)
            assertEquals(holds.text("pinned_key"), t.pinnedKey.hex, where)
            val removed = t.removed.map { (device, place) ->
                "${devices[device]}: " + when (place) { is Place.Row -> "row ${place.q}"; is Place.Asked -> "pending since ${place.atMs}" }
            }
            assertEquals(holds.texts("removed"), removed.sorted(), where)
            assertEquals(holds.texts("known"), t.knownDevices.keys.map { devices[it] ?: "another" }.sorted(), where)
            assertEquals(holds.texts("retired_keys"), t.retiredKeys.map { it.hex }.sorted(), where)
            val sends = t.sendDevices?.map { devices[it.deviceID] }
            if (holds.isNull("sends_to")) assertEquals(null, sends, where) else assertEquals(holds.texts("sends_to"), sends, where)
            val waits = holds.rowOrNull("candidate")
            assertEquals(waits == null, t.candidate == null, where)
            t.candidate?.let { c ->
                need(waits).run {
                    assertEquals(texts("chain"), c.chain.map(::name), where)
                    assertEquals(text("asks"), c.prompt.name.replaceFirstChar(Char::lowercase), where)
                    assertEquals(text("source"), text(c.source), where)
                    assertEquals(texts("places"), c.places.entries.sortedBy { it.key }.map { "${it.key}: ${text(it.value)}" }, where)
                    assertEquals(number("base_version"), c.baseVersion, where)
                    assertEquals(on("was_verified"), c.wasVerified, where)
                    assertEquals(on("pin_was_verified"), c.pinWasVerified, where)
                    done()
                }
            }
            holds.done()
        }

        private fun name(list: SignedDeviceList) = lists.entries.single { it.value == list }.key
        private fun text(place: Place) = when (place) { is Place.Row -> "row ${place.q}"; is Place.Asked -> "asked at ${place.atMs}" }

        private fun place(text: String): Place {
            val number = text.substringAfterLast(' ').toULong()
            return if (text.startsWith("row ")) Place.Row(number, 0u) else { check(text.startsWith("asked at ")); Place.Asked(number) }
        }

        private fun text(outcome: ListOutcome): String = when (outcome) {
            ListOutcome.Unchanged -> "unchanged"
            is ListOutcome.Accepted -> "accepted, added [${named(outcome.added)}], removed [${named(outcome.removed)}]"
            is ListOutcome.Changed -> "changed, ${outcome.prompt.name.replaceFirstChar(Char::lowercase)}"
            is ListOutcome.Refused -> when (val why = outcome.why) {
                is ListRefusal.MissingVersions -> "refused, versions missing after ${why.after}"
                else -> "refused, ${why.toString().replaceFirstChar(Char::lowercase)}"
            }
        }

        private fun named(ids: List<ID16>) = ids.joinToString(" ") { devices.getValue(it) }
    }
}
