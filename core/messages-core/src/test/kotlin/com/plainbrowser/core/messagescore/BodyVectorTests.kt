package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Bodies read as the pinned iPhone reads them (`bodies.json`, `met.json`, `countdown-model.json`). */
class BodyVectorTests {
    private val bodies = phoneBodies

    @Test fun `every body is what it is on the iPhone`() = vectors("bodies.json") { file ->
        val kinds = HashSet<String>()
        var refused = 0
        file.each("cases") { e ->
            val body = e.text("body")
            val name = body.take(120)
            if (isStricterHere(body)) {
                assertEquals("file", e.row("is").text("kind"), name)
                assertNull(bodies.orNull(body), name)
                refused++
            } else if (e.raw("is") == "malformed") {
                assertNull(bodies.orNull(body), name)
            } else {
                val expected = e.row("is")
                compare(expected, need(bodies.orNull(body)), name)
                kinds += expected.text("kind")
                expected.done()
            }
        }
        assertEquals(setOf("text", "card", "media", "file", "reaction", "edit text", "edit card", "unsend", "receipt", "group_meta", "profile", "resend_request", "resend", "sync", "typing", "unknown"), kinds)

        assertEquals(4, refused)
        file.each("effective_notify") { e ->
            val accounts = mapOf("me" to id(1), "other" to id(2), "third" to id(3))
            val pair = TwoPeople()
            val h = pair.header("x".toByteArray(), notify = need(Notify.named(e.text("notify"))), reply = e.textOrNull("reply_to")?.let { ReplyTarget(id(9), accounts.getValue(it)) })
                .copy(senderAccount = accounts.getValue(e.text("sender")), recipientAccount = id(1))
            val ranges = e.rows("ranges").map { r -> MentionRange(accounts.getValue(r.text("account")), r.int("start"), r.int("length")).also { r.done() } }
            val body = Body.Text(e.text("text"), e.texts("mentions").map(accounts::getValue))
            val own = OwnIdentity(id(1), id(4), e.textOrNull("own_handle"), e.textOrNull("own_name"))
            val valid = bodies.mentions.valid(ranges, body.text)
            assertEquals(e.text("is"), EnvelopeMatrix.effectiveNotify(h.notify, h, body, valid, own, e.on("is_group"), bodies.mentions).wireName, e.text("name"))
        }

        file.each("card_urls") { e -> assertEquals(e.on("is"), CardAddress.isValid(e.text("url"), JvmCharacters), e.text("url")) }

        // A file's name, character by character. It is sanitized before, so those that go then are not asked for.
        assertEquals(spans(file.texts("file_name_edges")), scalars { !FileRef.isFileName("${it}a") })
        assertEquals(spans(file.texts("file_name_ends")), scalars { !FileRef.isFileName("a$it") })
        assertEquals(spans(file.texts("file_name_parts")), scalars { !FileRef.isFileName("a${it}a") })

        teamBodies(file)
        // The matrix is EnvelopeVectorTests'.
        file.unused("matrix", "server")
    }

    private fun teamBodies(file: Row) {
        val sent = file.rows("team_sent").associate { e -> (e.text("name") to e.text("body")).also { e.done() } }
        val report = TeamReport("r1", "Blank\u0007 page/e\u0301", "w".repeat(12), "1.0", 2_612_091_530u, "27.2", "phone-large", "en")
        fun consent(state: TeamBodies.Consent) = TeamBodies.consent("openai", 1u, state, 3u, after = 0u)
        val ours = mapOf(
            "report" to TeamBodies.report(report, 12, 10),
            "question" to TeamBodies.question("q1", "how do I", 5u, "en", "openai", 2u, 100u, 500),
            "question, all" to TeamBodies.question("q1", "how do I", 5u, "es", "openai", 2u, 100u, 3, log = true, can = listOf("consent", "x")),
            "log" to TeamBodies.log("q1", "how do I", "like this", null, 9u, 3, 4),
            "log, all" to TeamBodies.log("q1", "how", "so", "settings.autofill", 9u, 3, 4, ai = true),
            "declined" to TeamBodies.deviceDeclined("q1"), "forget" to TeamBodies.forget(),
            "consent yes" to consent(TeamBodies.Consent.Yes), "consent no" to consent(TeamBodies.Consent.No),
            "consent off" to consent(TeamBodies.Consent.Off), "consent ask" to consent(TeamBodies.Consent.Ask),
        ).mapValues { String(it.value) }
        assertEquals(sent, ours)
        file.each("team_marks") { e ->
            val mark = need(json(e.text("body"))).let(TeamMark::of)
            val expected = e.rowOrNull("is")?.let { m ->
                TeamMark(
                    TeamMark.By.entries.first { it.wireName == m.text("by") }, TeamMark.Kind.entries.first { it.wireName == m.text("kind") }, m.textOrNull("place"),
                    m.textOrNull("in_reply_to"), m.numberOrNull("fixed_in"), m.textOrNull("offer"), m.numberOrNull("notice"),
                ).also { m.done() }
            }
            same(expected, mark, e.text("body"))
        }
        file.each("team_answers") { e ->
            val answer = json(e.text("body"))?.let(TeamAnswer::of)
            val expected = e.rowOrNull("is")?.let { a ->
                TeamAnswer(
                    a.text("in_reply_to"), a.text("kind"), a.text("text"), a.textOrNull("place"), a.textOrNull("offer"), a.on("ai"),
                    a.textOrNull("reason")?.let { name -> TeamAnswer.DeviceReason.entries.first { it.wireName == name } }, a.numberOrNull("epoch"),
                ).also { a.done() }
            }
            same(expected, answer, e.text("body").take(120))
        }
    }

    @Test fun `every countdown, change and answer is read as on the iPhone`() {
        val file = fixtureOfVectors("countdown-model.json")
        // Members of a body that holds a number with a point or an exponent: the pin's reader of countdowns alone takes them, but no such body
        // comes that far, since the body is malformed for them.
        fun isBody(text: String) = json(text)?.hasOtherNumber != true
        file.each("starts") { e ->
            val body = e.text("body")
            val expected = e.rowOrNull("countdown")?.let { c -> CountdownBody.Countdown(c.number("duration_s"), c.numberOrNull("line")?.toInt()).also { c.done() } }
            if (isBody(body)) same(expected, json(body)?.let(CountdownBody::countdown), body) else assertNull(bodies.orNull(body), body)
        }
        file.each("changes") { e ->
            val body = e.text("body")
            val expected = e.rowOrNull("change")?.let { c ->
                val target = uuid(c.text("target"))
                val kind = c.text("kind")
                c.done()
                if (kind == "extend") CountdownBody.Change.Extend(target) else CountdownBody.Change.Cancel(target).also { assertEquals("cancel", kind) }
            }
            if (isBody(body)) same(expected, json(body)?.let(CountdownBody::change), body) else assertNull(bodies.orNull(body), body)
        }
        file.each("answers") { e ->
            val body = e.text("body")
            val emoji = e.text("emoji")
            val remove = e.on("remove")
            assertEquals(e.textOrNull("answer"), json(body)?.let { CountdownBody.answer(it, emoji, remove) }?.wireName, body)
        }
        val theirs = file.rows("answers_of_iOS").map { a -> Triple(a.text("answer"), a.text("emoji"), a.on("asks_for_reminder")).also { a.done() } }
        assertEquals(theirs, CountdownAnswer.entries.map { Triple(it.wireName, it.emoji, it.asksForReminder) })
        file.each("shown") { e ->
            assertEquals(e.text("shown"), CountdownBody.display(e.text("text"), e.numberOrNull("line")?.toInt(), JvmCharacters), "$e")
        }
        file.each("keys") { e ->
            assertEquals(e.text("key"), CountdownBody.key(uuid(e.text("conversation")), uuid(e.text("sender")), uuid(e.text("client_id"))))
        }
        val line = file.row("line")
        assertEquals(line.text("suffix"), CountdownBody.line(line.text("words")))
        assertEquals(line.int("units"), CountdownBody.line(line.text("words")).length)
        line.done()
        val limits = file.row("limits")
        assertEquals(
            listOf(limits.number("min_s"), limits.number("max_s"), limits.number("extend_s"), limits.number("max_extensions")),
            listOf(CountdownBody.MIN_SECONDS, CountdownBody.MAX_SECONDS, CountdownBody.EXTEND_SECONDS, CountdownBody.MAX_EXTENSIONS.toULong()),
        )
        limits.done()
    }

    @Test fun `a met body gives its code, and no other body does`() {
        val file = fixtureOfVectors("met.json")
        assertEquals(file.text("encoded"), String(BodyEncoder.met(file.text("n"))))
        file.each("bodies") { e -> assertEquals(e.textOrNull("n"), json(e.text("body"))?.let(Met::nonce), e.text("body")) }
    }

    private fun json(text: String): JSONValue? = try { StrictJSON.parse(text.toByteArray()) } catch (_: JSONException) { null }

    private fun compare(e: Row, body: Body, name: String) {
        fun check(member: String, value: Any?) = assertEquals(e.raw(member).let { if (it is Digits) it.text.toULong() else it }, value, "$member of $name")
        fun ids(member: String, ids: List<ID16>) = assertEquals(e.texts(member), ids.map { it.uuidString }, name)
        fun card(card: CardData) {
            check("url", card.url); check("title", card.title); check("caption", card.caption); check("author", card.author); check("handle", card.handle)
            check("video", card.video); check("duration_ms", card.durationMs); check("pages", card.pages); check("is_only_url", card.isOnlyURL)
            ref(e.rowOrNull("image"), card.image, name)
            val mention = e.rowOrNull("mention")
            assertEquals(mention != null, card.mention != null, name)
            mention?.let { assertEquals(it.textOrNull("page"), card.mention?.page, name); it.done() }
        }
        val kind = e.text("kind")
        when (body) {
            is Body.Text -> { assertEquals(kind, "text"); check("text", body.text); ids("mentions", body.mentions) }
            is Body.Card -> { assertEquals(kind, "card"); check("text", body.text); card(body.card) }
            is Body.Media -> {
                assertEquals(kind, "media"); check("text", body.text)
                val items = e.rows("items")
                assertEquals(items.size, body.items.size, name)
                items.zip(body.items).forEach { (row, item) -> ref(row, item, name) }
            }
            is Body.File -> {
                assertEquals(kind, "file"); check("text", body.text)
                with(body.file) {
                    check("id", id.uuidString); check("key", hexOf(key.raw)); check("sha256", hexOf(sha256.raw)); check("size", size); check("type", type)
                    check("name", this.name); check("expires_at", expiresAt)
                }
            }
            is Body.Reaction -> {
                assertEquals(kind, "reaction"); check("target", body.target.uuidString); check("target_author", body.targetAuthor.uuidString)
                check("emoji", body.emoji); check("remove", body.remove)
            }
            is Body.EditText -> { assertEquals(kind, "edit text"); check("target", body.target.uuidString); check("text", body.text) }
            is Body.EditCard -> { assertEquals(kind, "edit card"); check("target", body.target.uuidString); card(body.card) }
            is Body.Unsend -> {
                assertEquals(kind, "unsend"); check("target", body.target.uuidString); check("target_seq", body.targetSeq)
                val previous = e.rowOrNull("previous")?.let { p -> Body.Unsend.Previous(p.number("seq"), uuid(p.text("sender")), p.text("text")).also { p.done() } }
                same(previous, body.previous, name)
            }
            is Body.Receipt -> { assertEquals(kind, "receipt"); check("state", body.state.wireName); ids("targets", body.targets); check("seq", body.seq) }
            is Body.GroupMeta -> {
                assertEquals(kind, "group_meta"); check("commit", hexOf(body.commit.raw))
                when (val change = body.change) {
                    is Body.GroupChange.Name -> { check("change", "name"); check("name", change.name); check("of", change.of) }
                    is Body.GroupChange.Photo -> {
                        check("change", "photo"); ref(e.row("photo"), change.ref, name); check("photo_hash", hexOf(change.hash.raw)); check("of", change.of)
                    }
                    is Body.GroupChange.NoPhoto -> { check("change", "no photo"); check("of", change.of) }
                    Body.GroupChange.WantPhoto -> check("change", "want photo")
                }
            }
            is Body.Profile -> {
                assertEquals(kind, "profile"); check("name", body.name)
                when (val photo = body.photo) {
                    is Body.ProfilePhoto.Photo -> { check("change", "photo"); ref(e.row("photo"), photo.ref, name) }
                    Body.ProfilePhoto.None -> check("change", "none")
                    Body.ProfilePhoto.Unchanged -> check("change", "unchanged")
                }
            }
            is Body.ResendRequest -> { assertEquals(kind, "resend_request"); ids("targets", body.targets) }
            is Body.Resend -> {
                assertEquals(kind, "resend"); check("client_id", body.clientID.uuidString); check("sender_ts", body.senderTs)
                check("membership_version", body.membershipVersion); check("class", body.envelopeClass.wireName); check("notify", body.notify.wireName)
                val reply = e.rowOrNull("reply")?.let { r -> ReplyTarget(uuid(r.text("client_id")), uuid(r.text("sender_account"))).also { r.done() } }
                same(reply, body.reply, name)
                check("body_bytes", body.body.size.toULong()); check("body_sha256", hexOf(Crypto.sha256(body.body.bytes).raw))
            }
            is Body.Sync -> {
                assertEquals(kind, "sync")
                when (val op = body.op) {
                    is Body.SyncOp.DeleteConversation -> {
                        check("op", "delete_conversation"); check("conversation_id", op.conversation.uuidString); check("through_seq", op.throughSeq)
                        check("delete_id", op.deleteID?.uuidString)
                    }
                    is Body.SyncOp.MarkUnread -> { check("op", "mark_unread"); check("conversation_id", op.conversation.uuidString); check("unread", op.unread) }
                    is Body.SyncOp.Prefs -> { check("op", "prefs"); check("read_receipts", op.readReceipts) }
                }
            }
            is Body.Typing -> { assertEquals(kind, "typing"); check("on", body.on) }
            is Body.Unknown -> { assertEquals(kind, "unknown"); check("t", body.t); assertNull(body.kind) }
        }
    }

    private fun ref(e: Row?, ref: AttachmentRef?, name: String) {
        if (e == null || ref == null) { assertEquals(e == null, ref == null, name); return }
        val ours = with(ref) {
            listOf(
                id.uuidString, hexOf(key.raw), hexOf(sha256.raw), size, type.wireName, w, h, durationMs, expiresAt, thumb?.size?.toULong(),
                thumb?.let { hexOf(Crypto.sha256(it.bytes).raw) },
            )
        }
        val theirs = listOf(
            e.text("id"), e.text("key"), e.text("sha256"), e.number("size"), e.text("type"), e.number("w"), e.number("h"), e.numberOrNull("duration_ms"),
            e.number("expires_at"), e.numberOrNull("thumb_bytes"), e.textOrNull("thumb_sha256"),
        )
        assertEquals(theirs, ours, name)
        e.done()
    }
}

/** Two values whose toString says nothing: only whether they are the same. */
internal fun same(expected: Any?, actual: Any?, message: String) = expect(expected == actual, message)

/** Names of files that are refused here whatever mark stands on the sign (docs/decisions.md): a file system sees the sign and not the mark on it. */
internal fun isStricterHere(body: String) = listOf("a/", "a\\\\", "a:", ".").map { "\"name\":\"$it\\u0301" }.any { it in body }

internal fun Bodies.orNull(text: String): Body? =
    assertDoesNotThrow<Body?>({ try { read(text.toByteArray()) } catch (_: MessagesRefusal) { null } }, text.take(120))

/** The characters of the planes that the exporter asks about. */
internal fun scalars(holds: (String) -> Boolean): Set<Int> =
    ((0..0x1FFFF) + (0xE0000..0xE1FFF)).filter { it !in 0xD800..0xDFFF && holds(Character.toString(it)) }.toSet()

internal fun spans(spans: List<String>): Set<Int> {
    expect(spans.isNotEmpty())
    return spans.flatMap { span -> span.split('-').map { it.toInt(16) }.let { (first, last) -> first..last } }.toSet()
}
