package com.plainbrowser.core.messagescore

/** Reads bodies, and what stands beside them. The characters and emoji are the phone's own ([GraphemeSegmenter], [EmojiProperties]). */
interface BodyReader {
    val mentions: MessageMentions

    /** Refuses a body that breaks the rules of JSON or of its kind with a [MessagesRefusal], which says nothing of what the body has. */
    fun read(json: JSONValue): Body
}

/** The bodies of protocol 9, as strict as the pinned iPhone. Members that a kind does not have are ignored, for later versions. */
class Bodies(emoji: EmojiProperties, private val characters: GraphemeSegmenter) : BodyReader {
    override val mentions = MessageMentions(characters)
    private val reactions = ReactionEmoji(emoji)

    fun read(bytes: ByteArray): Body = read(StrictJSON.parse(bytes))

    override fun read(json: JSONValue): Body {
        // Also in a member that nobody knows: every version refuses the same bodies.
        if (json.hasOtherNumber) throw MemberException("")
        val o = JSONObjectReader(json)
        val t = o.string("t")
        return when (BodyKind.named(t)) {
            null -> Body.Unknown(t)
            BodyKind.Text -> Body.Text(o.words("text", MessagesRules.maxTextScalars, least = 1), o.optional("mentions") { o.idsOnce(it, 0..MAX_MENTIONS) }.orEmpty())
            BodyKind.Card -> Body.Card(card(o), o.caption())
            BodyKind.Media -> {
                val items = o.array("items")
                if (items.size !in 1..MAX_ITEMS) throw MemberException("items")
                Body.Media(java.util.List.copyOf(items.map { AttachmentRef.read(JSONObjectReader(it)) }), o.caption())
            }
            BodyKind.File -> Body.File(FileRef.read(o.obj("file")), o.caption())
            BodyKind.Reaction -> Body.Reaction(
                o.id("target"), o.id("target_author"), reactions.received(o.string("emoji"), characters) ?: throw MemberException("emoji"), o.bool("remove"),
            )
            BodyKind.Edit -> when (o.string("mode")) {
                "text" -> Body.EditText(o.id("target"), o.words("text", MessagesRules.maxTextScalars, least = 1))
                "card_data" -> Body.EditCard(o.id("target"), card(o))
                else -> throw MemberException("mode")
            }
            BodyKind.Unsend -> Body.Unsend(o.id("target"), o.int("target_seq"), o.optional("previous") { previous(o.obj(it)) })
            BodyKind.Receipt -> receipt(o)
            BodyKind.GroupMeta -> Body.GroupMeta(o.bytes32("commit"), groupChange(o))
            BodyKind.Profile -> Body.Profile(o.words("name", MAX_NAME), profilePhoto(o))
            BodyKind.ResendRequest -> Body.ResendRequest(o.idsOnce("targets", 1..MAX_RESEND_TARGETS))
            BodyKind.Resend -> resend(o.obj("original"))
            BodyKind.Sync -> Body.Sync(sync(o))
            BodyKind.Typing -> Body.Typing(o.bool("on"))
        }
    }

    private fun card(o: JSONObjectReader): CardData {
        val url = o.string("url")
        if (!CardAddress.isValid(url, characters)) throw MemberException("url")
        return CardData(
            url, o.optional("title") { o.words(it, CardData.MAX_TITLE) }, o.optional("caption") { o.words(it, CardData.MAX_CAPTION) },
            o.optional("author") { o.words(it, CardData.MAX_AUTHOR) }, o.optional("handle") { o.words(it, CardData.MAX_HANDLE) },
            o.optional("image") { AttachmentRef.read(o.obj(it)) }, o.optional("video", read = o::bool), o.optional("duration_ms", read = o::int),
            o.optional("pages", read = o::int), CardMention.read(o.member(CardMention.MEMBER)),
        )
    }

    private fun previous(o: JSONObjectReader): Body.Unsend.Previous {
        val text = MessageText.sanitized(o.string("text"))
        if (text.utf8().size > MAX_PREVIOUS_BYTES) throw MemberException("text")
        return Body.Unsend.Previous(o.int("seq"), o.id("sender"), text)
    }

    private fun receipt(o: JSONObjectReader): Body {
        val state = Body.ReceiptState.entries.firstOrNull { it.wireName == o.string("state") } ?: throw MemberException("state")
        val seq = o.optional("seq", read = o::int)
        // A place is never 0, and what was only delivered has none.
        if (seq != null && (seq == 0uL || state != Body.ReceiptState.Read)) throw MemberException("seq")
        return Body.Receipt(state, o.idsOnce("targets", 1..MAX_RECEIPT_TARGETS), seq)
    }

    private fun groupChange(o: JSONObjectReader): Body.GroupChange {
        // Every member that is there has to be right, also one that does not count beside another.
        val photo = o.optional("photo") { AttachmentRef.read(o.obj(it)) }
        val of = o.optional("of", read = o::int)
        if (of == 0uL) throw MemberException("of")
        val name = o.optional("name") { o.words(it, MAX_NAME) }
        return when {
            name != null -> Body.GroupChange.Name(name, of)
            o.optional("no_photo", read = o::bool) == true -> Body.GroupChange.NoPhoto(of)
            o.optional("want_photo", read = o::bool) == true -> Body.GroupChange.WantPhoto
            photo != null -> Body.GroupChange.Photo(photo, o.bytes32("photo_hash"), of)
            else -> throw MemberException("photo")
        }
    }

    private fun profilePhoto(o: JSONObjectReader): Body.ProfilePhoto {
        val photo = o.optional("avatar") { AttachmentRef.read(o.obj(it)) }
        return when {
            photo != null -> Body.ProfilePhoto.Photo(photo)
            o.optional("no_avatar", read = o::bool) == true -> Body.ProfilePhoto.None
            else -> Body.ProfilePhoto.Unchanged
        }
    }

    private fun resend(o: JSONObjectReader): Body {
        val client = o.id("client_id")
        val sent = o.int("sender_ts")
        val body = o.data("body_b64")
        // It was an envelope once, with the size and the time of one.
        if (body.size !in 1..MessagesRules.maxBodyBytes) throw MemberException("body_b64")
        if (Identifiers.clientIDTimestamp(client) != sent) throw MemberException("sender_ts")
        return Body.Resend(
            client, sent, o.int("membership_version"), EnvelopeClass.named(o.string("class")) ?: throw MemberException("class"),
            Notify.named(o.string("notify")) ?: throw MemberException("notify"),
            o.optional("reply") { name -> o.obj(name).let { ReplyTarget(it.id("client_id"), it.id("sender_account")) } }, Blob(body),
        )
    }

    private fun sync(o: JSONObjectReader): Body.SyncOp = when (o.string("op")) {
        "delete_conversation" -> Body.SyncOp.DeleteConversation(o.id("conversation_id"), o.int("through_seq"), o.optional("delete_id", read = o::id))
        "mark_unread" -> Body.SyncOp.MarkUnread(o.id("conversation_id"), o.bool("unread"))
        "prefs" -> Body.SyncOp.Prefs(o.bool("read_receipts"))
        else -> throw MemberException("op")
    }

    private fun JSONObjectReader.caption(): String? = optional("text") { words(it, MessagesRules.maxTextScalars) }

    /** A text after the rules for texts, which come before the count. */
    private fun JSONObjectReader.words(name: String, most: Int, least: Int = 0): String {
        val text = MessageText.sanitized(string(name))
        if (text.codePointCount(0, text.length) !in least..most) throw MemberException(name)
        return text
    }

    private fun JSONObjectReader.idsOnce(name: String, count: IntRange): List<ID16> {
        val ids = ids(name)
        if (ids.size !in count || ids.toSet().size != ids.size) throw MemberException(name)
        return java.util.List.copyOf(ids)
    }

    companion object {
        /** Of a person and of a group. */
        const val MAX_NAME = 64
        const val MAX_ITEMS = 10
        const val MAX_RECEIPT_TARGETS = 100
        private const val MAX_MENTIONS = 32
        private const val MAX_RESEND_TARGETS = 20
        private const val MAX_PREVIOUS_BYTES = 500
    }
}

/** "Your code was scanned": an unknown kind for the matrix, and never shown as a message. */
object Met {
    const val KIND = "met"

    /** The code that it names, any 22 bytes of text; null for every other body. */
    fun nonce(json: JSONValue): String? {
        if (json.member("t") != JSONValue.Text(KIND)) return null
        return (json.member("n") as? JSONValue.Text)?.text?.takeIf { it.utf8().size == 22 }
    }
}
