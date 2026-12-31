package com.plainbrowser.core.messagescore

/**
 * The member `p` of a push (wire 13): what this phone needs to say something about it. It comes from a server, or from whoever took its place, so
 * all of it is only a hint: what a message says is known when [PushOpening] opened it.
 */
class PushInfo private constructor(
    val kind: Kind,
    /** The chat, as [PushRef] names it. */
    val ref: String,
    /** The newest place in the chat; the place of the message that is taken back in an [Kind.Unsend]. */
    val seq: ULong,
    /** How far this account has read. */
    val readSeq: ULong,
    /** How many messages the row stands for, and from how many other people; for messages and mentions. */
    val rows: ULong?,
    val otherSenders: ULong?,
    private val packed: Blob?,
    /** Where the envelope waits in the queue, when it is too large for a push. */
    val queueRow: ULong?,
    /** Who asks to write, for [RequestPushSeal]; only for a request. */
    val request: Blob?,
) {
    enum class Kind(val wireName: String) { Messages("m"), Mentions("p"), Clear("c"), Unsend("x"), Request("r") }

    class SealedPush(val prekeyID: ID16, val sealed: SealedEnvelope) {
        override fun toString() = "SealedPush"
    }

    /** The envelope that the push carries, `prekey_id || enc || ct`; null when it carries none. Refuses one that is too short. */
    fun envelope(): SealedPush? = packed?.let {
        val r = ByteReader(it.bytes)
        if (r.remaining <= ID16.SIZE + Bytes32.SIZE) throw CanonicalException(CanonicalError.BadLength)
        SealedPush(r.id(), SealedEnvelope(r.b32(), r.bytes(r.remaining)))
    }

    override fun toString() = "PushInfo"

    companion object {
        /** Refuses a kind that is not known, and one whose members are not those of its kind. A member that is `null` is not there. */
        fun read(p: JSONObjectReader): PushInfo {
            val kind = p.string("k").let { k -> Kind.entries.firstOrNull { it.wireName == k } } ?: throw MemberException("k")
            fun number(name: String) = p.optional(name, nullIsAbsent = true, p::int)
            fun blob(name: String) = p.optional(name, nullIsAbsent = true) { Blob(p.data(it)) }
            val info = PushInfo(kind, p.string("r"), p.int("s"), p.int("rs"), number("n"), number("w"), blob("e"), number("f"), blob("h"))
            val sources = listOfNotNull(info.packed, info.queueRow).size
            val fits = when (kind) {
                Kind.Messages, Kind.Mentions -> info.rows != null && info.otherSenders != null && sources == 1 && info.request == null
                Kind.Unsend -> sources == 1 && info.request == null
                Kind.Clear -> sources == 0 && info.request == null
                Kind.Request -> sources == 0 && info.rows == null && info.otherSenders == null && info.request != null
            }
            if (!fits) throw MemberException("k")
            return info
        }
    }
}

/** Who asks to write, in the push about a request (wire 13). The server seals it for this device, so that nobody on the way reads the name. */
object RequestPushSeal {
    private const val LABEL = "plain.pushreq.v1"

    /** The handle has the letters of one, so it can be shown; whether there is such a person nobody has checked. */
    data class Opened(val account: ID16, val conversation: ID16, val handle: String) {
        override fun toString() = "Opened"
    }

    /** Null for what does not open under the secret of this device, or does not hold exactly an account, a chat and a handle. */
    fun open(sealed: ByteArray, pushSecret: Secret): Opened? {
        return decrypted(sealed, Crypto.hmacSecret(pushSecret, ByteWriter(32).apply { label(LABEL) }.data)) { json ->
            try {
                val value = StrictJSON.parse(json)
                val o = JSONObjectReader(value)
                Opened(o.id("a"), o.id("c"), o.string("h")).takeIf { (value as JSONValue.Object).members.size == 3 && isHandle(it.handle) }
            } catch (_: MessagesRefusal) {
                null
            }
        }
    }

    /** Takes [key] over and lends the plaintext to [read]; both are cleared on every way out. Null when it does not open. */
    internal fun <T : Any> decrypted(sealed: ByteArray, key: Secret, read: (ByteArray) -> T?): T? = key.use {
        Crypto.openAESGCM(it, LABEL.toByteArray(Charsets.US_ASCII), sealed)?.let { plain ->
            try {
                read(plain)
            } finally {
                plain.fill(0)
            }
        }
    }

    private fun isHandle(text: String) = text.length in 1..64 && text.all { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '_' }
}
