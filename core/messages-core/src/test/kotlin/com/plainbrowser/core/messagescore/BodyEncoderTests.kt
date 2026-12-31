package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** What this phone sends: byte for byte the pinned iPhone's (`text-vectors.json`), and never larger than an envelope takes. */
class BodyEncoderTests {
    private val bodies = phoneBodies
    private val a = uuid("4153bc57-0c56-f814-d7a1-2c91d281c016")
    private val b = uuid("71eb8121-a839-6a2d-15cd-06261c54934f")
    private val commit = key("8fNmcqSW0hcKfhz37dkRjQGoySPVcY6evsCxZKSfbrU")
    private val photoHash = key("CKr9lVJmilY8r8qkSs_p9tRofF5SbI50F5LO029qPM4")
    private val key = key("1lllnbgH8PLeVh2K75XMxGZC6NEP0B_k9_7cxi-SuPQ")
    private val sha = key("Uv8HuOAeyLr_VXcIzEUYxYB_w-P3j-JZB-gpBajXTB8")
    private val picture = AttachmentRef(a, key, sha, 1040u, AttachmentRef.MediaType.Jpeg, 640u, 480u, null, 1_800_000_000_000u, null)
    private val plan = FileRef(a, key, sha, 1040u, "application/pdf", "Plan.pdf", 1_800_000_000_000u)
    private val smile = "\uD83D\uDE00"

    private fun key(text: String) = need(Bytes32.of(need(Base64URL.decode(text))))
    private fun size(text: String) = BodyEncoder.text(text).size

    @Test fun `every body goes out as the iPhone writes it`() {
        val card = CardData("https://example.com/a")
        val ours = mapOf(
            "text" to BodyEncoder.text("hi e\u0301/"),
            "text with a mention" to BodyEncoder.text("hi Ben", listOf(b), listOf(MentionRange(b, 3, 3))),
            "text with a countdown" to BodyEncoder.text("Dinner\n\u23F1 10 min", countdown = CountdownBody.Countdown(600u, 9)),
            // A change mentions nobody, whatever it is given.
            "countdown, more time" to BodyEncoder.text("+5 min", listOf(b), listOf(MentionRange(b, 0, 2)), change = CountdownBody.Change.Extend(a)),
            "countdown, cancelled" to BodyEncoder.text("Cancelled", change = CountdownBody.Change.Cancel(a)),
            "card" to BodyEncoder.card(card, null),
            "card, all" to BodyEncoder.card(CardData("https://example.com/a", "t".repeat(301), "c", "Ana", "@ana", picture, true, 900u), "look"),
            "mention card" to BodyEncoder.card(card.copy(mention = CardMention("https://example.com/p")), ""),
            "media" to BodyEncoder.media(listOf(picture, picture), "two"),
            "file" to BodyEncoder.file(plan, null),
            "other text under a file" to BodyEncoder.replacingText(BodyEncoder.file(plan, "old", listOf(MentionRange(b, 0, 3))), "new", listOf(b)),
            "reaction" to BodyEncoder.reaction(a, b, "\uD83D\uDC4D", false),
            "reaction taken back" to BodyEncoder.reaction(a, b, "\uD83D\uDC4D", true, CountdownAnswer.In),
            "edit" to BodyEncoder.editText(a, "new"),
            "unsend" to BodyEncoder.unsend(a, 9u),
            "delivered" to BodyEncoder.receipt(Body.ReceiptState.Delivered, listOf(a)),
            "read" to BodyEncoder.receipt(Body.ReceiptState.Read, listOf(a, b), 9u),
            "profile" to BodyEncoder.profile("Ana"),
            "profile with a photo" to BodyEncoder.profile("Ana", Body.ProfilePhoto.Photo(picture)),
            "profile without a photo" to BodyEncoder.profile("n".repeat(65), Body.ProfilePhoto.None),
            "group name" to BodyEncoder.groupMeta(commit, Body.GroupChange.Name("Trip", 4u)),
            "group photo" to BodyEncoder.groupMeta(commit, Body.GroupChange.Photo(picture, photoHash, null)),
            "group photo taken away" to BodyEncoder.groupMeta(commit, Body.GroupChange.NoPhoto(4u)),
            "group photo wanted" to BodyEncoder.groupMeta(commit, Body.GroupChange.WantPhoto),
            "read receipts off" to BodyEncoder.syncPrefs(false),
            "conversation deleted" to BodyEncoder.syncDelete(a, 12u, b),
            "typing" to BodyEncoder.typing(true),
            "met" to BodyEncoder.met("QVO8VwxW-BTXoSyR0oHAFg"),
        )
        val file = fixtureOfVectors("text-vectors.json")
        val names = HashSet<String>()
        file.each("encoded") { e ->
            val name = e.text("name")
            val body = ours.getValue(name)
            assertEquals(e.text("body"), String(body), name)
            assertEquals(e.text("sha256"), hexOf(Crypto.sha256(body).raw), name)
            names += name
        }
        assertEquals(names, ours.keys)
    }

    @Test fun `what goes out is what comes in`() {
        val ranges = listOf(MentionRange(b, 0, 3))
        val mention = """[{"a":"${b.uuidString}","l":3,"s":0}]"""
        assertEquals("""{"mention_ranges":$mention,"mode":"text","t":"edit","target":"${a.uuidString}","text":"Ben"}""", String(BodyEncoder.editText(a, "Ben", ranges)))
        assertEquals(
            """{"countdown":{"duration_s":60},"mention_ranges":$mention,"t":"card","text":"Ben","url":"https://a.b"}""",
            String(BodyEncoder.card(CardData("https://a.b"), "Ben", ranges, CountdownBody.Countdown(60u, null))),
        )
        assertEquals(
            """{"answer":"late","emoji":"${"\u23F3"}","remove":false,"t":"reaction","target":"${a.uuidString}","target_author":"${b.uuidString}"}""",
            String(BodyEncoder.reaction(a, b, "\u23F3", false, CountdownAnswer.Late)),
        )
        // Without a text there is nothing that a range could count in.
        assertEquals("""{"t":"card","url":"https://a.b"}""", String(BodyEncoder.card(CardData("https://a.b"), null, ranges)))
        for (thumb in listOf(null, Blob(ByteArray(0)), Blob(ByteArray(2048) { it.toByte() }))) {
            val media = Body.Media(listOf(picture.copy(thumb = thumb, durationMs = 5u, type = AttachmentRef.MediaType.Mp4)), "x")
            same(media, bodies.read(BodyEncoder.media(media.items, media.text)), "media")
        }
        // Not a body, or one that is only a text: it becomes the new text.
        for (old in listOf("", "[]", "{}", """{"t":"text","text":"old"}""", """{"t":"card","url":"https://a.b"}""")) {
            assertEquals("""{"t":"text","text":"new"}""", String(BodyEncoder.replacingText(old.toByteArray(), "new", emptyList())), old)
        }
        assertEquals(listOf(b, a), BodyEncoder.people(listOf(MentionRange(b, 0, 1), MentionRange(a, 2, 1), MentionRange(b, 4, 1))))
        assertEquals(listOf(a), BodyEncoder.handleIDs(listOf(MentionRange(b, 0, 3), MentionRange(a, 4, 2)), "Ben @a", JvmCharacters))
        // With a mark on it the sign is another character, and no handle begins with that one.
        assertEquals(emptyList<ID16>(), BodyEncoder.handleIDs(listOf(MentionRange(a, 0, 3)), "@\u0301a", JvmCharacters))
    }

    // Plan 05, 4.6.2. The numbers of the emoji are the plan's.

    @Test fun `a text of 3,744 emoji fits and one of 3,745 is one too many`() {
        fun left(text: String) = TextSize.left(text, size(text))
        // Each that comes may be an emoji.
        assertEquals(3744, left("a"))
        assertEquals(10, left("a".repeat(3990)))
        assertEquals(0, left("a".repeat(4000)))
        assertEquals(-1, left("a".repeat(4001)))
        assertEquals(0, left(smile.repeat(3744)))
        assertEquals(-1, left(smile.repeat(3745)))
        assertEquals(-256, left(smile.repeat(4000)))
        // By its bytes it takes 14,999, 15,000 and 15,001.
        assertEquals(listOf(0, 0, -1), listOf(14_999, 15_000, 15_001).map { TextSize.left("a", it) })
        // What fits is sealed, and what does not is refused there.
        val pair = TwoPeople()
        for ((count, fits) in listOf(3744 to true, 3745 to false)) {
            val body = BodyEncoder.text(smile.repeat(count))
            val sealed = try { pair.seal(pair.header(body), body) } catch (_: SealException) { null }
            assertEquals(fits, sealed != null, "$count")
        }
    }

    @Test fun `a text is cleaned, then counted, and what was counted goes out`() {
        // As it is typed with a keyboard that writes accents apart: 8,000 scalars, and 4,000 as they are sent.
        val typed = "e\u0301".repeat(4000)
        assertEquals("\u00E9".repeat(4000), TextSize.clean(typed))
        assertEquals(0, TextSize.left(TextSize.clean(typed), size(TextSize.clean(typed))))
        assertEquals("a \n b", TextSize.clean(" \n\u00A0\u3000\u2028a \n b\t\u2029\u0085\u200F "))
        assertEquals("a", TextSize.clean("\u0007 \u0007a\u202E \u202E"))
        assertEquals("", TextSize.clean(" \n "))
        for (text in listOf(typed, " a\u0000 ", "\u1100\u1161", "\uD83D", "a\r\nb")) {
            val clean = TextSize.clean(text)
            assertEquals(clean, TextSize.clean(clean))
            same(JSONValue.Text(clean), StrictJSON.parse(BodyEncoder.text(clean)).member("text"), pointsOf(text).take(40))
        }
    }

    /** The Swift test `textLimitReservesLine`, with the bytes of the line and its member counted too. */
    @Test fun textLimitReservesLine() {
        val line = CountdownBody.line("1 hour")
        fun left(text: String) = TextSize.left(text + line, BodyEncoder.text(text + line, countdown = CountdownBody.Countdown(3600u, line.length)).size)
        assertEquals(0, left("a".repeat(4000 - 9)))
        assertEquals(-1, left("a".repeat(4000 - 8)))
        // 15,000 less the 13 of the line (its line feed is two), the 22 of a body and the 40 of the member: 14,925 bytes, 3,731 emoji.
        assertEquals(0, left(smile.repeat(3731)))
        assertEquals(-1, left(smile.repeat(3732)))
    }

    @Test fun `characters that JSON writes longer count as they are written`() {
        // The scalars end first, for all that each is two bytes.
        assertEquals(256, TextSize.left("\"".repeat(3744), size("\"".repeat(3744))))
        assertEquals(22 + 2 * 4000, size("\"".repeat(4000)))
        assertEquals(22 + 2 * 4000, size("\n".repeat(4000)))
        assertEquals(22 + 4000, size("/".repeat(4000)))
        assertEquals(22 + 4000, size("\u007F".repeat(4000)))
    }

    @Test fun `a caption counts its photos before they are uploaded`() {
        val largest = picture.copy(
            size = (1uL shl 53) - 1u, type = AttachmentRef.MediaType.Heic, w = (1uL shl 53) - 1u, h = (1uL shl 53) - 1u, durationMs = (1uL shl 53) - 1u,
            expiresAt = (1uL shl 53) - 1u,
        )
        for (count in 1..10) {
            val real = BodyEncoder.media(List(count) { largest }, "caption").size
            val counted = TextSize.ofMedia("caption", count)
            expect(real <= counted, "$count")
        }
        assertEquals("""{"items":[],"t":"media","text":"x"}""".length + 320 * 3 + 2, TextSize.ofMedia("x", 3))
    }

    @Test fun `stand-ins go from the last photo on until the body fits`() {
        val photo = picture.copy(thumb = Blob(ByteArray(2048)))
        fun size(items: List<AttachmentRef>) = BodyEncoder.media(items, null).size
        // One with its thumb is 3,002 bytes, one without 259, each with a comma.
        assertEquals(List(4) { true }, TextSize.withoutThumbs(List(4) { photo }, ::size).map { it.thumb != null })
        assertEquals(List(4) { true } + List(6) { false }, TextSize.withoutThumbs(List(10) { photo }, ::size).map { it.thumb != null })
        expect(size(TextSize.withoutThumbs(List(10) { photo }, ::size)) <= 15_000)
        // Without any it is as small as it gets.
        assertEquals(listOf(false, false), TextSize.withoutThumbs(listOf(photo, photo)) { 15_001 }.map { it.thumb != null })
        assertEquals(listOf(true, true), TextSize.withoutThumbs(listOf(photo, photo)) { 15_000 }.map { it.thumb != null })
    }

    @Test fun `a text is cut to both limits after a whole character`() {
        fun cut(text: String) = TextSize.cut(text, JvmCharacters, ::size)
        assertEquals("a".repeat(4000), cut("a".repeat(4000)))
        assertEquals("a".repeat(4000), cut("a".repeat(9000)))
        assertEquals(smile.repeat(3744), cut(smile.repeat(5000)))
        val family = "\uD83D\uDC69\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        // Five scalars and 18 bytes each: 800 are 4,000 scalars and 14,400 bytes.
        assertEquals(family.repeat(800), cut(family.repeat(900)))
        assertEquals("a" + family.repeat(799), cut("a" + family.repeat(900)))
        assertEquals("", cut("a" + "\u0301".repeat(9000)))
        assertEquals("", cut(""))
    }

    @Test fun `mentions go before a word does`() {
        val text = "Ana @ben Leo @eva"
        val ranges = listOf(MentionRange(id(1), 0, 3), MentionRange(id(2), 4, 4), MentionRange(id(3), 9, 3), MentionRange(id(4), 13, 4))
        val seen = ArrayList<List<Int>>()
        val (body, kept) = TextSize.fitting(ranges, text, JvmCharacters, reserve = 3_200) { r -> seen += r.map { it.start }; ByteArray(if (r.isEmpty()) 11_800 else 11_801) }
        // The handles from the end, then the names from the end, and always in the order of the text.
        assertEquals(listOf(listOf(0, 4, 9, 13), listOf(0, 4, 9), listOf(0, 9), listOf(0), listOf()), seen)
        expect(kept.isEmpty() && body.size == 11_800)
        assertEquals(ranges, TextSize.fitting(ranges, text, JvmCharacters) { ByteArray(15_000) }.second)
        // Too large without any: as it is.
        assertEquals(15_001, TextSize.fitting(ranges, text, JvmCharacters) { ByteArray(15_001) }.first.size)
    }

    @Test fun `of more than 32 mentions 32 go out`() {
        fun fitted(text: String, ranges: List<MentionRange>): List<MentionRange> {
            val (body, kept) = TextSize.fitting(ranges, text, JvmCharacters) { BodyEncoder.text(text, ranges = it) }
            // With one more the reader would take none.
            assertEquals(kept, bodies.mentions.ranges(StrictJSON.parse(body)))
            return kept
        }
        val names = List(33) { MentionRange(a, it * 4, 3) }
        assertEquals(names, bodies.mentions.valid(names, "Ana ".repeat(33)))
        assertEquals(names.take(32), fitted("Ana ".repeat(33), names))
        assertEquals(names.take(32), fitted("Ana ".repeat(32), names.take(32)))
        // As for the bytes: the typed handles go first, from the end, wherever they stand.
        val mixed = List(40) { MentionRange(a, it * 4, 3) }
        assertEquals(mixed.filterIndexed { at, _ -> at % 2 == 1 || at < 24 }, fitted("@an Ana ".repeat(20), mixed))
    }

    /** A sender's own phone takes out every character that a strict reader refuses (`unreadable` in text-vectors.json). */
    @Test fun `no character that a strict reader refuses goes out`() {
        fixtureOfVectors("text-vectors.json").each("unreadable") { e ->
            val isReadable = e.text("character") == "FFFD"
            assertEquals(isReadable, e.on("text_is_read"))
            assertEquals(isReadable, e.on("name_is_read"))
            for (body in listOf("text", "name")) assertEquals(isReadable, bodies.orNull(String(e.hex(body))) != null)
        }
        val all = (0xFDD0..0xFDEF) + (0..16).flatMap { listOf(it * 0x10000 + 0xFFFE, it * 0x10000 + 0xFFFF) }
        assertEquals(66, all.size)
        for (point in all) {
            val bad = "Hi" + Character.toString(point) + "ho"
            fun reads(body: ByteArray): Body = need(bodies.orNull(String(body)))
            val card = CardData("https://a.b", bad, bad, bad, bad)
            val clean = CardData("https://a.b", "Hiho", "Hiho", "Hiho", "Hiho")
            same(Body.Text("Hiho"), reads(BodyEncoder.text(bad)), "text")
            same(Body.Text("Hiho"), reads(BodyEncoder.text(bad, countdown = CountdownBody.Countdown(60u, null))), "countdown")
            same(Body.Card(clean, "Hiho"), reads(BodyEncoder.card(card, bad)), "card")
            same(Body.Media(listOf(picture), "Hiho"), reads(BodyEncoder.media(listOf(picture), bad)), "media")
            same(Body.File(plan, "Hiho"), reads(BodyEncoder.file(plan, bad)), "file")
            same(Body.File(plan, "Hiho"), reads(BodyEncoder.replacingText(BodyEncoder.file(plan, "old"), bad, emptyList())), "caption")
            same(Body.EditText(a, "Hiho"), reads(BodyEncoder.editText(a, bad)), "edit")
            same(Body.Profile("Hiho", Body.ProfilePhoto.Unchanged), reads(BodyEncoder.profile(bad)), "profile")
            same(Body.GroupMeta(commit, Body.GroupChange.Name("Hiho", null)), reads(BodyEncoder.groupMeta(commit, Body.GroupChange.Name(bad, null))), "group")
            for (body in listOf(
                TeamBodies.report(TeamReport("1", bad, bad, bad, 1u, bad, "tablet", "en"), 100, 100), TeamBodies.question("1", bad, 1u, "en", "x", 1u, 1u, 100),
                TeamBodies.log("1", bad, bad, bad, 1u, 100, 100),
            )) {
                val json = need(try { StrictJSON.parse(body) } catch (_: JSONException) { null })
                for (name in listOf("subject", "words", "text", "q", "a")) json.member(name)?.let { assertEquals(JSONValue.Text("Hiho"), it, name) }
            }
            // Counted without it, and not seen in a name of 64.
            assertEquals("Hiho", TextSize.clean(bad))
            same(Body.Profile("n".repeat(64), Body.ProfilePhoto.Unchanged), reads(BodyEncoder.profile(Character.toString(point) + "n".repeat(64))), "a long name")
            assertEquals("Hiho", ReportNote.normalized(bad))
            // What nobody types is not cleaned, and still is one that can be read.
            reads(BodyEncoder.file(plan.copy(name = bad), null))
            reads(BodyEncoder.card(CardData("https://a.b", mention = CardMention(bad)), null))
        }
    }
}
