package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** What the device signs of a report (protocol 12): `report-more.json`, `report-notes.json`, the fixture, and the cases of the Swift tests. */
class ReportManifestTests {
    private val hash = Crypto.sha256(ByteArray(0))
    private val item = ReportItem(ReportItem.Role.Chosen, hash)

    private fun manifest(
        report: ID16 = Identifiers.makeClientID(1u), category: Int = 2, note: String = "spam", accounts: List<ID16> = listOf(id(5)),
        items: List<ReportItem> = listOf(item), profile: ReportProfile? = null,
    ) = ReportManifest(report, id(1), id(2), id(3), category, note, accounts, items, profile, 9u)

    @Test fun `each recorded report`() = vectors("report-more.json") { file ->
        val (account, device, conversation) = listOf("reporter_account", "reporter_device", "conversation").map { need(ID16.of(file.hex(it))) }
        val at = file.number("created_at")
        assertEquals(20, file.rows("cases").size)
        file.each("cases") {
            val items = it.rows("items").map { row ->
                val role = ReportItem.Role.entries.first { r -> r.wireName == row.text("role") }
                val itemHash = ReportItem.hash(row.hex("header"), row.hex("body"), row.hex("sig"))
                assertEquals(row.text("item_hash"), itemHash.hex)
                row.done()
                ReportItem(role, itemHash)
            }
            val profile = it.rowOrNull("profile")?.let { p -> ReportProfile(p.text("handle"), p.text("name")).also { made -> assertEquals(p.text("hash"), made.hash.hex); p.done() } }
            fun make() = ReportManifest(
                need(ID16.of(it.hex("report_id"))), account, device, conversation, it.int("category"), it.text("note"),
                it.texts("reported").map { r -> need(ID16.of(unhex(r))) }, items, profile, at,
            )
            if (it.on("refused")) { assertThrows<CanonicalException>(it.text("name")) { make() }; return@each }
            val made = taken(it.text("name")) { make() }
            assertEquals(it.text("sent_note"), made.note, it.text("name"))
            assertEquals(it.text("signed_bytes"), hexOf(made.encoded()), it.text("name"))
        }
    }

    @Test fun reportManifestOfTheFixture() {
        val f = fixture("report-request.json")
        val row = f.rows("items")[0]
        val (h, body, sig) = listOf("h", "body", "sig").map { need(Base64URL.decode(row.text(it))) }
        val header = EnvelopeHeader.parse(h)
        assertEquals(Crypto.sha256(body), header.bodyHash)
        val m = ReportManifest(
            uuid(f.text("report_id")), header.recipientAccount, header.recipientDevice, uuid(f.text("conversation_id")), f.int("category"), f.text("note"),
            f.texts("reported_account_ids").map(::uuid), listOf(ReportItem(ReportItem.Role.Chosen, ReportItem.hash(h, body, sig))), null, f.number("created_at"),
        )
        assertEquals(f.text("_manifest_hex"), hexOf(m.encoded()))
        val reporter = DeviceKey(Secret.owning(f.hex("_reporter_device_key_seed_hex")))
        expect(Crypto.verify(need(Base64URL.decode(f.text("manifest_sig"))), m.encoded(), reporter.publicKey))
        expect(Crypto.verify(m.signature(reporter), m.encoded(), reporter.publicKey))
    }

    /** The bytes that the server's own test has too. */
    @Test fun reportManifestWithAProfile() {
        fun uuid(n: Int) = uuid("018f2f6e-0000-7000-8000-00000000000$n")
        val profile = ReportProfile("ana", "Ana Ñ")
        assertEquals("b8d492a73a8a4c09cbb694e38d349ad22b9022e43daed809a61b79a5d8678624", profile.hash.hex)
        fun manifest(profile: ReportProfile?) = ReportManifest(uuid(1), uuid(2), uuid(3), ID16.zero, 4, "", listOf(uuid(4)), emptyList(), profile, 1_796_342_400_000u)
        assertEquals("5d9112da93cbffd08696790b70b77b788ece6ae55215339d618eb7c6385edaab", Crypto.sha256(manifest(profile).encoded()).hex)
        val handles = listOf("_ana", ".ana", "an..a", "ana.", "Ana", "an", "", "a".repeat(21), "an-a", "anñ")
        for (bad in handles) refuses(CanonicalError.BadValue, bad) { manifest(ReportProfile(bad, "")) }
        for (good in listOf("a_.", "an_", "0.a", "a".repeat(20)).filter { !it.endsWith('.') }) manifest(ReportProfile(good, ""))
        // 64 scalars, whatever they take.
        taken { manifest(ReportProfile("ana", "\uD83D\uDE00".repeat(64))) }
        refuses(CanonicalError.BadValue) { manifest(ReportProfile("ana", "\uD83D\uDE00".repeat(65))) }
        // Without a profile a report needs an item.
        refuses(CanonicalError.BadCount) { manifest(null) }
    }

    @Test fun whatTheServerWouldRefuse() {
        assertEquals("spam", manifest(note = "  spam\u202E\n ").note)
        assertEquals(manifest(id7, note = "").encoded().toList(), manifest(id7, note = " ").encoded().toList())
        for (category in listOf(0, 6, -1, 258)) refuses(CanonicalError.BadValue, "$category") { manifest(category = category) }
        refuses(CanonicalError.BadValue) { manifest(report = id(7)) }
        refuses(CanonicalError.BadLength) { manifest(note = "a".repeat(281)) }
        manifest(note = "\uD83D\uDE00".repeat(280))
        refuses(CanonicalError.BadCount) { manifest(accounts = emptyList()) }
        refuses(CanonicalError.BadCount) { manifest(accounts = (0..5).map(::id)) }
        refuses(CanonicalError.Unsorted) { manifest(accounts = listOf(id(5), id(5))) }
        refuses(CanonicalError.BadCount) { manifest(items = List(51) { item }) }
        val ana = ReportProfile("ana", "")
        refuses(CanonicalError.BadCount) { manifest(accounts = listOf(id(5), id(6)), profile = ana) }
        refuses(CanonicalError.BadCount) { manifest(items = List(51) { item }, profile = ana) }
        assertEquals(50, manifest(items = List(50) { item }, profile = ana).items.size)
        assertEquals(listOf("ReportManifest", "ReportItem", "ReportProfile"), listOf(manifest(), item, ana).map { it.toString() })
    }

    /** A noncharacter has no place in our JSON, and half a surrogate pair becomes U+FFFD: what is signed has to be what is sent. */
    @Test fun `the texts of a report are signed as they are sent`() {
        val texts = listOf("A\uFDD0B", "A\uFFFEB", "A\uFFFF", points("41 1FFFF 42"), "A\uD83D", "\uDE00B", "\uFDEF", "Ana \u00D1", "a\"\\/\n\u0001b", "")
        for (text in texts) {
            val made = manifest(note = text, profile = ReportProfile("ana", text))
            val profile = need(made.profile)
            val sent = JSONObjectReader(StrictJSON.parse(objectOf("handle" to jsonOf(profile.handle), "name" to jsonOf(profile.name), "note" to jsonOf(made.note)).serialized()))
            assertEquals(listOf(profile.name, made.note), listOf("name", "note").map(sent::string), pointsOf(text))
            val signed = ReportManifest(
                made.reportID, id(1), id(2), id(3), 2, sent.string("note"), listOf(id(5)), listOf(item), ReportProfile(sent.string("handle"), sent.string("name")), 9u,
            )
            assertEquals(hexOf(signed.encoded()), hexOf(made.encoded()), pointsOf(text))
        }
        assertEquals("AB", ReportProfile("ana", "A\uFDD0B").name)
        assertEquals(ReportProfile("ana", "AB"), ReportProfile("ana", "A\uFDD0B"))
        // Counted without them too.
        assertEquals(64, need(manifest(profile = ReportProfile("ana", "a".repeat(64) + "\uFDD0")).profile).name.length)
    }

    private val id7 = Identifiers.makeClientID(1u)

    @Test fun `each recorded note that somebody typed`() = vectors("report-notes.json") { file ->
        assertEquals(280 to 1120, file.int("limit_scalars") to file.int("limit_bytes"))
        for (range in file.texts("goes")) {
            val (first, last) = range.split('-').map { it.toInt(16) }
            for (point in first..last) {
                val stays = if (point in listOf(0x9, 0xA, 0xD, 0x85)) "a a" else "aa"
                assertEquals(stays, ReportNote.typed("a${Character.toString(point)}a"), "$point")
            }
        }
        for (white in file.texts("white_space").map { Character.toString(it.toInt(16)) }) assertEquals("a", ReportNote.typed("$white${white}a$white"))
        file.each("cases") { assertEquals(it.text("is"), pointsOf(ReportNote.typed(points(it.text("note")))).lowercase().small(), "$it") }
        file.each("long") {
            val typed = ReportNote.typed(points(it.text("note")))
            assertEquals(it.text("is"), pointsOf(typed).lowercase().small(), it.text("name"))
            expect(typed.toByteArray().size <= 1120)
            // What somebody typed is always a note that may be sent, as it is.
            assertEquals(typed, ReportNote.checked(typed))
        }
    }

    /** `0061` as this file writes it: `61`. */
    private fun String.small() = split(' ').joinToString(" ") { it.trimStart('0') }
}
