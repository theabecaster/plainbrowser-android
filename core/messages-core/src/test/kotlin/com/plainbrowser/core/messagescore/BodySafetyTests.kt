package com.plainbrowser.core.messagescore

import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Bodies from somebody who means harm: they are read or refused, and neither says what they hold. */
class BodySafetyTests {
    private val bodies = phoneBodies
    private val file = fixtureOfVectors("bodies.json")
    private val good = file.rows("cases").filter { it.raw("is") != "malformed" }.map { it.text("body") }.filterNot(::isStricterHere)

    @Test fun `a bad optional member never drops a message`() {
        val id = id(1).uuidString
        val wrong = listOf("null", "1", "true", "\"x\"", "[]", "{}", "[null]", """{"x":[{}]}""", "[[[1]]]", "9007199254740991")
        val ignored = listOf(MessageMentions.MEMBER, CountdownBody.MEMBER, CountdownBody.CHANGE, TeamMark.MEMBER, CardMention.MEMBER, "of_a_later_version")
        for (body in listOf(""""t":"text","text":"Hi"""", """"t":"card","url":"https://a.b","text":"Hi"""")) for (member in ignored) for (value in wrong) {
            val json = """{$body,"$member":$value}"""
            assertEquals("Hi", bodies.orNull(json)?.messageText, json)
            val read = StrictJSON.parse(json.toByteArray())
            expect(bodies.mentions.ranges(read).isEmpty(), json)
            assertNull(CountdownBody.countdown(read), json)
            assertNull(CountdownBody.change(read), json)
            assertNull(TeamMark.of(read), json)
        }
        for (value in wrong) {
            val json = """{"t":"reaction","target":"$id","target_author":"$id","emoji":"${"\u23F3"}","remove":false,"answer":$value}"""
            expect(bodies.orNull(json) is Body.Reaction, json)
            assertNull(CountdownBody.answer(StrictJSON.parse(json.toByteArray()), "\u23F3", false), json)
        }
    }

    @Test fun `no body makes anything but a refusal`() {
        val random = Random(20_261_228)
        val values = listOf("null", "0", "-1", "1.5", "\"\"", "\"\\ud83d\"", "[]", "{}", "[{}]", "9007199254740992", "true", "\"" + "a".repeat(5000) + "\"")
        repeat(20_000) {
            val text = good[random.nextInt(good.size)]
            if (text.length > 2_000) return@repeat
            val at = random.nextInt(text.length)
            val changed = when (random.nextInt(4)) {
                0 -> text.removeRange(at, at + 1)
                1 -> text.replaceRange(at, at + 1, "\"\\{}[]:,0e.-\u0000\uD83D\u202E"[random.nextInt(15)].toString())
                2 -> text.substring(0, at)
                // A whole value for another.
                else -> Regex(":(\"[^\"]*\"|[0-9]+|true|false|null)").findAll(text).toList().let { all ->
                    if (all.isEmpty()) text else all[random.nextInt(all.size)].let { text.replaceRange(it.range.first + 1, it.range.last + 1, values[random.nextInt(values.size)]) }
                }
            }
            val body = bodies.orNull(changed)
            assertDoesNotThrow({
                val json = try { StrictJSON.parse(changed.toByteArray()) } catch (_: JSONException) { return@assertDoesNotThrow }
                bodies.mentions.ranges(json); CountdownBody.countdown(json); CountdownBody.change(json); TeamMark.of(json); TeamAnswer.of(json); Met.nonce(json)
            }, changed)
            // Whatever is read keeps to the limits of what is read.
            body?.messageText?.let { said -> expect(said.codePointCount(0, said.length) <= 4000 && MessageText.sanitized(said) == said) }
        }
    }

    @Test fun `what was read is what is sent on`() {
        // Every body that this app can write comes back the same from its own encoder.
        var written = 0
        for (text in good) {
            val body = need(bodies.orNull(text))
            val again = when (body) {
                is Body.Text -> BodyEncoder.text(body.text, body.mentions)
                is Body.Card -> BodyEncoder.card(body.card, body.text)
                is Body.Media -> BodyEncoder.media(body.items, body.text)
                is Body.File -> BodyEncoder.file(body.file, body.text)
                is Body.Reaction -> BodyEncoder.reaction(body.target, body.targetAuthor, body.emoji, body.remove)
                is Body.EditText -> BodyEncoder.editText(body.target, body.text)
                is Body.Unsend -> if (body.previous == null) BodyEncoder.unsend(body.target, body.targetSeq) else continue
                is Body.Receipt -> BodyEncoder.receipt(body.state, body.targets, body.seq)
                is Body.GroupMeta -> BodyEncoder.groupMeta(body.commit, body.change)
                is Body.Profile -> BodyEncoder.profile(body.name, body.photo)
                is Body.Typing -> BodyEncoder.typing(body.on)
                is Body.Sync -> when (val op = body.op) {
                    is Body.SyncOp.Prefs -> BodyEncoder.syncPrefs(op.readReceipts)
                    is Body.SyncOp.DeleteConversation -> BodyEncoder.syncDelete(op.conversation, op.throughSeq, op.deleteID ?: continue)
                    is Body.SyncOp.MarkUnread -> continue
                }
                is Body.EditCard, is Body.Resend, is Body.ResendRequest, is Body.Unknown -> continue
            }
            // An empty caption is none.
            val expected = if (body.messageText == "") when (body) {
                is Body.Card -> body.copy(text = null)
                else -> body
            } else body
            same(expected, bodies.read(again), text.take(120))
            written++
        }
        expect(written > 60, "$written")
    }

    @Test fun `no body and no refusal says what it holds`() {
        val secret = "geheim"
        val id = id(1)
        val key = need(Bytes32.of(ByteArray(32) { 7 }))
        val ref = AttachmentRef(id, key, key, 7u, AttachmentRef.MediaType.Jpeg, 7u, 7u, 7u, 7u, Blob(byteArrayOf(7)))
        val card = CardData("https://$secret", secret, secret, secret, secret, ref, true, 7u, 7u, CardMention(secret))
        val file = FileRef(id, key, key, 7u, secret, secret, 7u)
        val said = mapOf<Any, String>(
            ref to "AttachmentRef", card to "CardData", file to "FileRef", CardMention(secret) to "CardMention", Blob(byteArrayOf(7)) to "Blob",
            Body.Text(secret, listOf(id)) to "Text", Body.Card(card, secret) to "Card", Body.Media(listOf(ref), secret) to "Media", Body.File(file, secret) to "File",
            Body.Reaction(id, id, secret, false) to "Reaction", Body.EditText(id, secret) to "EditText", Body.EditCard(id, card) to "EditCard",
            Body.Unsend(id, 7u, Body.Unsend.Previous(7u, id, secret)) to "Unsend", Body.Unsend.Previous(7u, id, secret) to "Previous",
            Body.Receipt(Body.ReceiptState.Read, listOf(id), 7u) to "Receipt", Body.GroupMeta(key, Body.GroupChange.Name(secret, 7u)) to "GroupMeta",
            Body.GroupChange.Name(secret, 7u) to "Name", Body.GroupChange.Photo(ref, key, 7u) to "Photo", Body.GroupChange.NoPhoto(7u) to "NoPhoto",
            Body.Profile(secret, Body.ProfilePhoto.Photo(ref)) to "Profile", Body.ProfilePhoto.Photo(ref) to "Photo", Body.ResendRequest(listOf(id)) to "ResendRequest",
            Body.Resend(id, 7u, 7u, EnvelopeClass.Message, Notify.None, ReplyTarget(id, id), Blob(byteArrayOf(7))) to "Resend",
            Body.Sync(Body.SyncOp.MarkUnread(id, true)) to "Sync", Body.SyncOp.DeleteConversation(id, 7u, id) to "DeleteConversation",
            Body.Typing(true) to "Typing", Body.Unknown(secret) to "Unknown", MentionRange(id, 7, 7) to "MentionRange",
            CountdownBody.Countdown(77u, 7) to "Countdown", CountdownBody.Change.Extend(id) to "Extend", CountdownBody.Change.Cancel(id) to "Cancel",
            TeamMark(TeamMark.By.Owner, TeamMark.Kind.Chat, secret, secret, 7u, secret, 7u) to "TeamMark",
            TeamAnswer(secret, secret, secret, secret, secret, true, null, 7u) to "TeamAnswer",
            TeamReport(secret, secret, secret, secret, 7u, secret, secret, secret) to "TeamReport",
        )
        for ((value, text) in said) assertEquals(text, value.toString())
        // A refusal says the name of a member that the code asked for, and nothing that came.
        val names = HashSet<String>()
        for (e in fixtureOfVectors("bodies.json").rows("cases").filter { it.raw("is") == "malformed" }) {
            try { bodies.read(e.text("body").toByteArray()); error("read: ${e.text("body").take(80)}") } catch (refusal: MessagesRefusal) {
                assertNull(refusal.cause)
                names += need(refusal.message)
            }
        }
        for (name in names) expect(Regex("""the member "[a-z0-9_]*"|[A-Za-z0-9]+""").matches(name), name)
    }

    @Test fun `the address of a card is counted in bytes`() {
        fun isValid(letters: Int) = CardAddress.isValid("https://a.b/" + "\u00FC".repeat(letters), JvmCharacters)
        assertEquals(listOf(true, false), listOf(1018, 1019).map(::isValid))
    }

    @Test fun `a card with anything beside its address is more than its address`() {
        val url = CardData("https://a.b")
        expect(url.isOnlyURL && url.copy(mention = CardMention(null)).isOnlyURL)
        val image = need(good.firstNotNullOfOrNull { (bodies.orNull(it) as? Body.Media)?.items?.first() })
        for (card in listOf(
            url.copy(title = "x"), url.copy(caption = "x"), url.copy(author = "x"), url.copy(handle = "x"), url.copy(image = image), url.copy(video = false),
            url.copy(durationMs = 0u), url.copy(pages = 0u),
        )) expect(!card.isOnlyURL)
    }

    @Test fun `a photo that is not asked for changes nothing in a group`() {
        val commit = "A".repeat(43)
        expect(bodies.orNull("""{"t":"group_meta","commit":"$commit","want_photo":true}""") != null)
        for (value in listOf("false", "null", "1")) expect(bodies.orNull("""{"t":"group_meta","commit":"$commit","want_photo":$value}""") == null, value)
    }

    /** The pin's answers are in bodies.json, taken on a Mac. These few were not asked there and are refused, as what is like them is. */
    @Test fun `padding inside of a thumb is refused`() {
        for (text in listOf("A==A", "===A", "==AA", "AAAAA==A", "AAAA===A", "AA= ", "AA=\u00E9")) expect(Base64Padded.decodeLoosely(text) == null, text)
    }

    @Test fun `nobody changes a list of a body after it was read`() {
        fun frozen(list: List<*>, what: String) {
            @Suppress("UNCHECKED_CAST")
            assertThrows<UnsupportedOperationException>(what) { (list as MutableList<Any?>).clear() }
        }
        val seen = HashSet<String>()
        for (text in good) {
            val lists = when (val body = need(bodies.orNull(text))) {
                is Body.Text -> body.mentions
                is Body.Media -> body.items
                is Body.Receipt -> body.targets
                is Body.ResendRequest -> body.targets
                else -> continue
            }
            if (lists.isEmpty()) continue
            frozen(lists, text.take(80))
            seen += text.substringAfter("\"t\":\"").substringBefore('"')
        }
        assertEquals(setOf("text", "media", "receipt", "resend_request"), seen)
        val ranges = """{"t":"text","text":"Ana","mention_ranges":[{"a":"${id(1)}","s":0,"l":3}]}"""
        frozen(bodies.mentions.ranges(StrictJSON.parse(ranges.toByteArray())).also { assertEquals(1, it.size) }, "ranges")
        frozen(bodies.mentions.readerRanges(emptyList(), "@ana", listOf(id(1))) { "ana" }.also { assertEquals(1, it.size) }, "handles")
    }

    @Test fun `nobody changes the bytes of a body after it was read`() {
        val bytes = byteArrayOf(1, 2, 3)
        val blob = Blob(bytes)
        bytes[0] = 9
        blob.bytes[1] = 9
        assertEquals("010203", hexOf(blob.bytes))
        expect(blob == Blob(byteArrayOf(1, 2, 3)) && blob != Blob(byteArrayOf(1, 2, 4)) && blob.hashCode() == Blob(byteArrayOf(1, 2, 3)).hashCode())
    }
}
