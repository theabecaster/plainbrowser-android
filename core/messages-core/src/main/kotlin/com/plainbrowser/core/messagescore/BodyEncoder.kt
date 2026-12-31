package com.plainbrowser.core.messagescore

/**
 * The bodies that this phone sends, byte for byte as the pinned iPhone writes them: members by name, no blanks, slashes as they are. Every text
 * goes through [MessageText.sanitized]; one that has ranges has to come sanitized already, since they count in it.
 */
object BodyEncoder {
    /** @property mentions whom an older build may alert by their `@handle` ([handleIDs]) */
    fun text(
        text: String, mentions: List<ID16> = emptyList(), ranges: List<MentionRange> = emptyList(), countdown: CountdownBody.Countdown? = null,
        change: CountdownBody.Change? = null,
    ): ByteArray = body(
        BodyKind.Text, "text" to clean(text),
        // A change of a countdown mentions nobody.
        "mentions" to ids(mentions).takeIf { mentions.isNotEmpty() && change == null }, MessageMentions.MEMBER to json(ranges).takeIf { change == null },
        CountdownBody.MEMBER to countdown?.let(::json), CountdownBody.CHANGE to change?.let(::json),
    )

    fun card(card: CardData, text: String?, ranges: List<MentionRange> = emptyList(), countdown: CountdownBody.Countdown? = null): ByteArray = body(
        BodyKind.Card, "url" to jsonOf(card.url), "title" to card.title?.let { cut(it, CardData.MAX_TITLE) },
        "caption" to card.caption?.let { cut(it, CardData.MAX_CAPTION) }, "author" to card.author?.let { cut(it, CardData.MAX_AUTHOR) },
        "handle" to card.handle?.let { cut(it, CardData.MAX_HANDLE) }, "image" to card.image?.json(), "video" to card.video?.let(::jsonOf),
        "duration_ms" to card.durationMs?.let(::jsonOf), "pages" to card.pages?.let(::jsonOf),
        CardMention.MEMBER to card.mention?.let { objectOf("page" to it.page?.let(::jsonOf)) }, CountdownBody.MEMBER to countdown?.let(::json),
        *caption(text, ranges),
    )

    fun media(items: List<AttachmentRef>, text: String?, ranges: List<MentionRange> = emptyList()): ByteArray =
        body(BodyKind.Media, "items" to JSONValue.Array(items.map { it.json() }), *caption(text, ranges))

    fun file(file: FileRef, text: String?, ranges: List<MentionRange> = emptyList()): ByteArray = body(BodyKind.File, "file" to file.json(), *caption(text, ranges))

    /**
     * The body of a message whose text was edited, for a copy that is still on its way. Photos and files stay, everything else becomes the text.
     * The old ranges go with the text that they counted in.
     */
    fun replacingText(body: ByteArray, text: String, mentions: List<ID16>, ranges: List<MentionRange> = emptyList()): ByteArray {
        val old = try { StrictJSON.parse(body) } catch (_: JSONException) { null }
        val kind = (old?.member("t") as? JSONValue.Text)?.let { BodyKind.named(it.text) }
        if (old !is JSONValue.Object || (kind != BodyKind.Media && kind != BodyKind.File)) return text(text, mentions, ranges)
        val kept = old.members.filter { it.name != "text" && it.name != MessageMentions.MEMBER }.map { it.name to it.value }
        return objectOf(*kept.toTypedArray(), "text" to clean(text), MessageMentions.MEMBER to json(ranges)).sorted().serialized()
    }

    fun reaction(target: ID16, targetAuthor: ID16, emoji: String, remove: Boolean, answer: CountdownAnswer? = null): ByteArray = body(
        BodyKind.Reaction, "target" to jsonOf(target), "target_author" to jsonOf(targetAuthor), "emoji" to jsonOf(emoji), "remove" to jsonOf(remove),
        CountdownBody.ANSWER to answer?.takeIf { !remove }?.let { jsonOf(it.wireName) },
    )

    fun editText(target: ID16, text: String, ranges: List<MentionRange> = emptyList()): ByteArray =
        body(BodyKind.Edit, "mode" to jsonOf("text"), "target" to jsonOf(target), "text" to clean(text), MessageMentions.MEMBER to json(ranges))

    fun unsend(target: ID16, targetSeq: ULong): ByteArray = body(BodyKind.Unsend, "target" to jsonOf(target), "target_seq" to jsonOf(targetSeq))

    fun receipt(state: Body.ReceiptState, targets: List<ID16>, seq: ULong? = null): ByteArray =
        body(BodyKind.Receipt, "state" to jsonOf(state.wireName), "targets" to ids(targets), "seq" to seq?.let(::jsonOf))

    fun profile(name: String, photo: Body.ProfilePhoto = Body.ProfilePhoto.Unchanged): ByteArray = body(
        BodyKind.Profile, "name" to cut(name, Bodies.MAX_NAME), "avatar" to (photo as? Body.ProfilePhoto.Photo)?.ref?.json(),
        "no_avatar" to jsonOf(true).takeIf { photo == Body.ProfilePhoto.None },
    )

    /** @param commit the hash of the membership that the envelope goes out in */
    fun groupMeta(commit: Bytes32, change: Body.GroupChange): ByteArray {
        val said: Array<Pair<String, JSONValue?>> = when (change) {
            is Body.GroupChange.Name -> arrayOf("name" to cut(change.name, Bodies.MAX_NAME), "of" to change.of?.let(::jsonOf))
            is Body.GroupChange.Photo -> arrayOf("photo" to change.ref.json(), "photo_hash" to jsonOf(change.hash), "of" to change.of?.let(::jsonOf))
            is Body.GroupChange.NoPhoto -> arrayOf("no_photo" to jsonOf(true), "of" to change.of?.let(::jsonOf))
            Body.GroupChange.WantPhoto -> arrayOf("want_photo" to jsonOf(true))
        }
        return body(BodyKind.GroupMeta, "commit" to jsonOf(commit), *said)
    }

    /** The only two that the pin sends. An unread mark goes with the settings of the account. */
    fun syncPrefs(readReceipts: Boolean): ByteArray = body(BodyKind.Sync, "op" to jsonOf("prefs"), "read_receipts" to jsonOf(readReceipts))

    fun syncDelete(conversation: ID16, throughSeq: ULong, deleteID: ID16): ByteArray = body(
        BodyKind.Sync, "op" to jsonOf("delete_conversation"), "conversation_id" to jsonOf(conversation), "through_seq" to jsonOf(throughSeq),
        "delete_id" to jsonOf(deleteID),
    )

    fun typing(on: Boolean): ByteArray = body(BodyKind.Typing, "on" to jsonOf(on))

    fun met(nonce: String): ByteArray = objectOf("t" to jsonOf(Met.KIND), "n" to jsonOf(nonce)).serialized()

    /** The people of [ranges] in their order, each once. */
    fun people(ranges: List<MentionRange>): List<ID16> = ranges.map { it.account }.distinct()

    /** The member `mentions`: those whose `@handle` is what the text says, the only ones that a build without ranges can alert. */
    fun handleIDs(ranges: List<MentionRange>, text: String, characters: GraphemeSegmenter): List<ID16> = people(ranges.filter { isTyped(it, text, characters) })

    /** Whether the words of [range] begin with `@`, and that is a character by itself. */
    internal fun isTyped(range: MentionRange, text: String, characters: GraphemeSegmenter): Boolean =
        text[range.start] == '@' && characters.end(text, range.start) == range.start + 1

    private fun body(kind: BodyKind, vararg members: Pair<String, JSONValue?>): ByteArray = objectOf("t" to jsonOf(kind.wireName), *members).serialized()

    private fun caption(text: String?, ranges: List<MentionRange>): Array<Pair<String, JSONValue?>> =
        if (text.isNullOrEmpty()) emptyArray() else arrayOf("text" to clean(text), MessageMentions.MEMBER to json(ranges))

    private fun clean(text: String) = jsonOf(MessageText.sanitized(text))
    private fun cut(text: String, most: Int) = jsonOf(MessageText.sanitized(text).firstScalars(most))
    private fun ids(ids: List<ID16>) = JSONValue.Array(ids.map { jsonOf(it) })

    private fun json(ranges: List<MentionRange>): JSONValue? {
        if (ranges.isEmpty()) return null
        return JSONValue.Array(ranges.map { objectOf("a" to jsonOf(it.account), "s" to jsonOf(it.start.toULong()), "l" to jsonOf(it.length.toULong())) })
    }

    private fun json(countdown: CountdownBody.Countdown) =
        objectOf("duration_s" to jsonOf(countdown.durationS), "line" to countdown.line?.let { jsonOf(it.toULong()) })

    private fun json(change: CountdownBody.Change) = when (change) {
        is CountdownBody.Change.Extend -> objectOf("target" to jsonOf(change.target), "add_s" to jsonOf(CountdownBody.EXTEND_SECONDS))
        is CountdownBody.Change.Cancel -> objectOf("target" to jsonOf(change.target), "cancel" to jsonOf(true))
    }
}

/**
 * How large a text that somebody writes may be: 4,000 scalars, and 15,000 bytes for its body as [BodyEncoder] writes it: emoji
 * reach the second first (plan 05, 4.6.2). All of it counts the text that [clean] makes, which is the one that goes out.
 */
object TextSize {
    /** What a card keeps free for its picture, which may come after the text. */
    const val CARD_PICTURE = 3_200

    /** What a photo or video counts before it is uploaded: a ref with its largest numbers and no thumb. */
    private const val PHOTO = 320

    /** As it goes out: by the rules for texts, and without blanks and lines around it. */
    fun clean(text: String): String = MessageText.sanitized(text).trim { MessageText.isBlank(it) || it == '\n' || it == '\u2028' || it == '\u2029' }

    /**
     * How many more characters fit, for the composer; below zero, how many are too many. The text fits exactly when it is not below zero. No
     * character takes more than four bytes.
     *
     * @param bodyBytes the size of the whole body with this text and without mentions, which are the first to be left out
     */
    fun left(text: String, bodyBytes: Int): Int =
        minOf(MessagesRules.maxTextScalars - text.codePointCount(0, text.length), Math.floorDiv(MessagesRules.maxBodyBytes - bodyBytes, 4))

    /** The size of a body with [text] under so many photos and videos that are not uploaded yet. */
    fun ofMedia(text: String, photos: Int): Int = BodyEncoder.media(emptyList(), text).size + photos * (PHOTO + 1) - 1

    /** The longest beginning of [text] that keeps to both limits and ends with a whole character. [bodyBytes] measures the body for a text. */
    fun cut(text: String, characters: GraphemeSegmenter, bodyBytes: (String) -> Int): String {
        if (left(text, bodyBytes(text)) >= 0) return text
        val ends = arrayListOf(0)
        while (ends.last() < text.length && ends.size <= MessagesRules.maxTextScalars) ends += characters.end(text, ends.last())
        // More text is never a smaller body, so halves find the last end that fits.
        var fits = 0
        var tooLong = ends.size
        while (tooLong - fits > 1) {
            val middle = (fits + tooLong) / 2
            val part = text.substring(0, ends[middle])
            if (left(part, bodyBytes(part)) >= 0) fits = middle else tooLong = middle
        }
        return text.substring(0, ends[fits])
    }

    /**
     * The body that [make] writes, with as many of [ranges] as a reader counts and its size allows: the typed `@handle`s go first, then the names,
     * each from the end. Too large without any of them, it is too large.
     *
     * @param reserve what has to stay free for later
     */
    fun fitting(
        ranges: List<MentionRange>, text: String, characters: GraphemeSegmenter, reserve: Int = 0, make: (List<MentionRange>) -> ByteArray,
    ): Pair<ByteArray, List<MentionRange>> {
        val (typed, names) = ranges.partition { BodyEncoder.isTyped(it, text, characters) }
        val kept = (names + typed).take(MessageMentions.MAX_RANGES).toMutableList()
        while (true) {
            val inOrder = kept.sortedBy { it.start }
            val body = make(inOrder)
            if (body.size + reserve <= MessagesRules.maxBodyBytes || kept.isEmpty()) return body to inOrder
            kept.removeAt(kept.lastIndex)
        }
    }

    /** [items] without the thumbs that are too much, from the last one on. [bodyBytes] measures the body for these. */
    fun withoutThumbs(items: List<AttachmentRef>, bodyBytes: (List<AttachmentRef>) -> Int): List<AttachmentRef> {
        val kept = items.toMutableList()
        for (at in items.indices.reversed()) {
            if (bodyBytes(kept) <= MessagesRules.maxBodyBytes) break
            kept[at] = kept[at].copy(thumb = null)
        }
        return kept
    }
}
