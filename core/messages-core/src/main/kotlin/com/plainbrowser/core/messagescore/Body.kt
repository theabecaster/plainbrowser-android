package com.plainbrowser.core.messagescore

/** Bytes that a body carries. Compared by content, given out as copies, never printed. */
class Blob(bytes: ByteArray) {
    private val value = bytes.clone()
    val bytes: ByteArray get() = value.clone()
    val size: Int get() = value.size

    override fun equals(other: Any?) = other is Blob && value.contentEquals(other.value)
    override fun hashCode() = value.contentHashCode()
    override fun toString() = "Blob"
}

/** Where an encrypted picture or video lies, and how it opens (protocol 9, "Attachment ref"). [size] counts the encrypted bytes. */
data class AttachmentRef(
    val id: ID16, val key: Bytes32, val sha256: Bytes32, val size: ULong, val type: MediaType, val w: ULong, val h: ULong,
    /** Always there for a video. */
    val durationMs: ULong?,
    val expiresAt: ULong,
    /** A tiny JPEG to show until the picture is here. */
    val thumb: Blob?,
) {
    override fun toString() = "AttachmentRef"

    enum class MediaType(val wireName: String) { Heic("image/heic"), Jpeg("image/jpeg"), Png("image/png"), Mp4("video/mp4") }

    fun json(): JSONValue = objectOf(
        "id" to jsonOf(id), "key" to jsonOf(key), "sha256" to jsonOf(sha256), "size" to jsonOf(size), "type" to jsonOf(type.wireName), "w" to jsonOf(w), "h" to jsonOf(h),
        "duration_ms" to durationMs?.let { jsonOf(it) }, "expires_at" to jsonOf(expiresAt), "thumb" to thumb?.let { jsonOf(Base64Padded.encode(it.bytes)) },
    )

    companion object {
        const val MAX_THUMB_BYTES = 2048

        internal fun read(o: JSONObjectReader): AttachmentRef {
            val type = MediaType.entries.firstOrNull { it.wireName == o.string("type") } ?: throw MemberException("type")
            return AttachmentRef(
                o.id("id"), o.bytes32("key"), o.bytes32("sha256"), o.int("size"), type, o.int("w"), o.int("h"),
                if (type == MediaType.Mp4) o.int("duration_ms") else o.optional("duration_ms", read = o::int), o.int("expires_at"),
                // Standard base64, unlike everything else in a body.
                o.optional("thumb") { name -> thumb(o.string(name)) ?: throw MemberException(name) },
            )
        }

        /** Foundation takes stray bits in the last character, and so an older phone's thumb may have them. They do not change the picture. */
        private fun thumb(text: String): Blob? {
            val bytes = Base64Padded.decodeLoosely(text) ?: return null
            return if (bytes.size <= MAX_THUMB_BYTES) Blob(bytes) else null
        }
    }
}

/** A file of any type, with the name its sender gave it. [type] is only a hint: no phone runs or renders a file by it. */
data class FileRef(val id: ID16, val key: Bytes32, val sha256: Bytes32, val size: ULong, val type: String, val name: String, val expiresAt: ULong) {
    override fun toString() = "FileRef"

    fun json(): JSONValue = objectOf(
        "id" to jsonOf(id), "key" to jsonOf(key), "sha256" to jsonOf(sha256), "size" to jsonOf(size), "type" to jsonOf(type), "name" to jsonOf(name),
        "expires_at" to jsonOf(expiresAt),
    )

    companion object {
        /** `type/subtype` with the characters of RFC 6838, small letters only. */
        fun isMIMEType(text: String): Boolean {
            val slash = text.indexOf('/')
            return text.length in 3..MessagesRules.maxMimeTypeBytes && slash > 0 && slash < text.lastIndex && text.indexOf('/', slash + 1) < 0 &&
                text.all { it in 'a'..'z' || it in '0'..'9' || it in "/!#$&-^_.+" }
        }

        /** Whether a phone can show and save a file under this name, which is already sanitized. */
        fun isFileName(name: String): Boolean =
            name.codePointCount(0, name.length) in 1..MessagesRules.maxFileNameScalars && name[0] != '.' && name.none { it in "/\\:\n" } &&
                !MessageText.isBlank(name.first()) && !MessageText.isBlank(name.last())

        internal fun read(o: JSONObjectReader): FileRef {
            val name = MessageText.sanitized(o.string("name"))
            if (!isFileName(name)) throw MemberException("name")
            val type = o.string("type")
            if (!isMIMEType(type)) throw MemberException("type")
            return FileRef(o.id("id"), o.bytes32("key"), o.bytes32("sha256"), o.int("size"), type, name, o.int("expires_at"))
        }
    }
}

/**
 * The card says that its reader was mentioned in the comment that its address names.
 *
 * @property page as it was sent: nothing may use it before the rules of comment mentions took it
 */
data class CardMention(val page: String?) {
    override fun toString() = "CardMention"

    companion object {
        const val MEMBER = "mention"

        /** Null for anything but an object, and a page of another kind is none: the card stays an ordinary one. */
        internal fun read(json: JSONValue?): CardMention? = (json as? JSONValue.Object)?.let { CardMention((it.member("page") as? JSONValue.Text)?.text) }
    }
}

data class CardData(
    val url: String, val title: String? = null, val caption: String? = null, val author: String? = null, val handle: String? = null,
    val image: AttachmentRef? = null, val video: Boolean? = null, val durationMs: ULong? = null, val pages: ULong? = null, val mention: CardMention? = null,
) {
    /** A card that is still being made. */
    val isOnlyURL: Boolean
        get() = title == null && caption == null && author == null && handle == null && image == null && video == null && durationMs == null && pages == null

    override fun toString() = "CardData"

    companion object {
        const val MAX_TITLE = 300
        const val MAX_CAPTION = 1000
        const val MAX_AUTHOR = 100
        const val MAX_HANDLE = 100
    }
}

/**
 * What a message says (protocol 9). None of them prints more than its kind. What else a body may say beside it, which never makes it
 * malformed, is read by [MessageMentions], [CountdownBody], [TeamMark] and [Met].
 */
sealed class Body {
    /** Null for a kind of a later version. */
    abstract val kind: BodyKind?

    /** The text or caption, which is what the ranges of a mention count in. */
    open val messageText: String? get() = null
    final override fun toString(): String = javaClass.simpleName

    // Those with a list are no data classes: such a one would keep the list it was given, which its caller may still change.

    class Text(val text: String, mentions: List<ID16> = emptyList()) : Body() {
        val mentions: List<ID16> = java.util.List.copyOf(mentions)
        override val kind get() = BodyKind.Text
        override val messageText get() = text

        fun copy(text: String) = Text(text, mentions)
        override fun equals(other: Any?) = other is Text && text == other.text && mentions == other.mentions
        override fun hashCode() = 31 * text.hashCode() + mentions.hashCode()
    }

    data class Card(val card: CardData, val text: String?) : Body() {
        override val kind get() = BodyKind.Card
        override val messageText get() = text
    }

    class Media(items: List<AttachmentRef>, val text: String?) : Body() {
        val items: List<AttachmentRef> = java.util.List.copyOf(items)
        override val kind get() = BodyKind.Media
        override val messageText get() = text

        fun copy(text: String?) = Media(items, text)
        override fun equals(other: Any?) = other is Media && items == other.items && text == other.text
        override fun hashCode() = 31 * items.hashCode() + text.hashCode()
    }

    data class File(val file: FileRef, val text: String?) : Body() {
        override val kind get() = BodyKind.File
        override val messageText get() = text
    }

    data class Reaction(val target: ID16, val targetAuthor: ID16, val emoji: String, val remove: Boolean) : Body() {
        override val kind get() = BodyKind.Reaction
    }

    data class EditText(val target: ID16, val text: String) : Body() {
        override val kind get() = BodyKind.Edit
    }

    data class EditCard(val target: ID16, val card: CardData) : Body() {
        override val kind get() = BodyKind.Edit
    }

    /** A message that its sender took back, and the one of theirs before it, for a notification that showed the other. */
    data class Unsend(val target: ID16, val targetSeq: ULong, val previous: Previous?) : Body() {
        override val kind get() = BodyKind.Unsend

        data class Previous(val seq: ULong, val sender: ID16, val text: String) { override fun toString() = "Previous" }
    }

    /** @property seq in a group, with [ReceiptState.Read]: how far its sender has read */
    class Receipt(val state: ReceiptState, targets: List<ID16>, val seq: ULong?) : Body() {
        val targets: List<ID16> = java.util.List.copyOf(targets)
        override val kind get() = BodyKind.Receipt

        override fun equals(other: Any?) = other is Receipt && state == other.state && targets == other.targets && seq == other.seq
        override fun hashCode() = 31 * targets.hashCode() + state.hashCode()
    }

    /** @property commit the hash of the membership that it was written in, which is that of its envelope */
    data class GroupMeta(val commit: Bytes32, val change: GroupChange) : Body() {
        override val kind get() = BodyKind.GroupMeta
    }

    data class Profile(val name: String, val photo: ProfilePhoto) : Body() {
        override val kind get() = BodyKind.Profile
    }

    class ResendRequest(targets: List<ID16>) : Body() {
        val targets: List<ID16> = java.util.List.copyOf(targets)
        override val kind get() = BodyKind.ResendRequest

        override fun equals(other: Any?) = other is ResendRequest && targets == other.targets
        override fun hashCode() = targets.hashCode()
    }

    /** @property body the bytes of the first time, as they were */
    data class Resend(
        val clientID: ID16, val senderTs: ULong, val membershipVersion: ULong, val envelopeClass: EnvelopeClass, val notify: Notify, val reply: ReplyTarget?,
        val body: Blob,
    ) : Body() {
        override val kind get() = BodyKind.Resend
    }

    /** From another phone of this account. */
    data class Sync(val op: SyncOp) : Body() {
        override val kind get() = BodyKind.Sync
    }

    data class Typing(val on: Boolean) : Body() {
        override val kind get() = BodyKind.Typing
    }

    /** A kind that this version does not know; the matrix says what becomes of it. [t] is any text at all. */
    data class Unknown(val t: String) : Body() {
        override val kind get() = null
    }

    enum class ReceiptState(val wireName: String) { Delivered("delivered"), Read("read") }

    /**
     * One body changes one thing, so that a name and a photo changed at the same moment both stand. `of` is null for a change. Else the body
     * only says again what the change at that seq said, and counts as of there: said again late, it never undoes a newer one.
     */
    sealed class GroupChange {
        final override fun toString(): String = javaClass.simpleName

        /** An empty name takes the name away. */
        data class Name(val name: String, val of: ULong?) : GroupChange()

        /** @property hash the SHA-256 of the picture itself, the same however often it is uploaded */
        data class Photo(val ref: AttachmentRef, val hash: Bytes32, val of: ULong?) : GroupChange()
        data class NoPhoto(val of: ULong?) : GroupChange()

        /** A question of some older builds. Nobody answers it. */
        data object WantPhoto : GroupChange()
    }

    sealed class ProfilePhoto {
        final override fun toString(): String = javaClass.simpleName

        data class Photo(val ref: AttachmentRef) : ProfilePhoto()
        data object None : ProfilePhoto()

        /** Nothing is said about it: the photo that friends have stays. */
        data object Unchanged : ProfilePhoto()
    }

    sealed class SyncOp {
        final override fun toString(): String = javaClass.simpleName

        /** @property deleteID of this one delete, which also comes by the settings; null from older builds */
        data class DeleteConversation(val conversation: ID16, val throughSeq: ULong, val deleteID: ID16?) : SyncOp()
        data class MarkUnread(val conversation: ID16, val unread: Boolean) : SyncOp()
        data class Prefs(val readReceipts: Boolean) : SyncOp()
    }
}

internal fun jsonOf(value: String): JSONValue = JSONValue.Text(value)
internal fun jsonOf(value: ID16): JSONValue = JSONValue.Text(value.uuidString)
internal fun jsonOf(value: Bytes32): JSONValue = JSONValue.Text(Base64URL.encode(value.raw))
internal fun jsonOf(value: ULong): JSONValue = JSONValue.Whole(value)
internal fun jsonOf(value: Boolean): JSONValue = JSONValue.Bool(value)

/** An object as it goes out: its members by name, without those that are null. */
internal fun objectOf(vararg members: Pair<String, JSONValue?>): JSONValue.Object =
    JSONValue.Object(members.mapNotNull { (name, value) -> value?.let { JSONValue.Member(name, it) } }.sortedBy { it.name })
