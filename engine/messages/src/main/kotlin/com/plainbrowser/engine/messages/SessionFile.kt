package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.deleteForGood
import com.plainbrowser.core.browsercore.isThere
import com.plainbrowser.core.browsercore.prepareText
import com.plainbrowser.core.browsercore.takesPlaceOf
import com.plainbrowser.core.messagescore.Base64URL
import com.plainbrowser.core.messagescore.Bytes32
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.JSONObjectReader
import com.plainbrowser.core.messagescore.JSONValue
import com.plainbrowser.core.messagescore.StrictJSON
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException

/** Why a profile waits for the server. SAVED: the person saved it, and it is written over what the server has. KEPT: it never replaces a profile that the server has. */
enum class ProfilePending(val stored: String) { SAVED("saved"), KEPT("kept") }

/** What is left of telling the chats of a new name or photo. [isMarked]: every chat is marked as owed, and marking them again would send it twice. */
data class ProfileAnnounceOwed(val removed: Boolean, val isMarked: Boolean)

/** A signed prekey that an enrollment sent. If its answer was lost and the server took it, these are the device's prekeys. */
class SavedPrekey(val key: ByteArray, val signature: ByteArray) {
    override fun equals(other: Any?) = other is SavedPrekey && key.contentEquals(other.key) && signature.contentEquals(other.signature)
    override fun hashCode() = key.contentHashCode()
    override fun toString() = "SavedPrekey"
}

/** The device list that the device which let this one in had accepted: the account's head must be it or follow from it. */
data class JoinCheckpoint(val version: ULong, val hash: String, val key: String) {
    override fun toString() = "JoinCheckpoint"
}

/**
 * What this phone remembers of its session beside the token, which is kept apart (docs/plan/05, MS-182). A small file, so that the state "signed out"
 * costs no database, and no secret: it says which records are expected (2.3).
 */
data class StoredSession(
    val account: ID16,
    val memberNumber: ULong,
    val createdAtMs: ULong,
    /** How the person signed in, in the server's word. */
    val method: String,
    val handle: String? = null,
    /** This device's id once an enrollment began. */
    val device: ID16? = null,
    /**
     * The key of [device], by the SHA-256 of its public half. It is written before the key itself is stored ([StoreFolder.beginEnrollment]), so a phone that has another
     * key, or none, has not got as far as this says.
     */
    val deviceKeyHash: Bytes32? = null,
    /** The enrollment that is under way, until the server's answer is known. */
    val enrollmentKey: String? = null,
    val enrollmentPrekeys: List<SavedPrekey> = emptyList(),
    val isEnrolled: Boolean = false,
    val isBanned: Boolean = false,
    val bannedRule: ULong? = null,
    /** The server has ended the session: "Sign in again to get messages." */
    val isInvalid: Boolean = false,
    /** Why, if it said so. */
    val ended: SessionEnd? = null,
    val profileName: String = "",
    val profileRevision: ULong? = null,
    val profilePending: ProfilePending? = null,
    /** Neither the server nor this phone has a name: it is asked for once. */
    val asksForProfile: Boolean = false,
    val profileAnnounceOwed: ProfileAnnounceOwed? = null,
    /** The person was asked what to do without the account key. The short wait before that never runs twice for one sign-in. */
    val wasAskedForKey: Boolean = false,
    val joinCheckpoint: JoinCheckpoint? = null,
    /** The public key, in hex, that came by a scan and whose session has ended. It serves no more until a newer scan brings a new checkpoint. */
    val joinRevoked: String? = null,
    /** Names the token of this session. The two are stored apart and either can fail, so a token without this name is nobody's. */
    val tokenID: String? = null,
    val isBlocksSyncOwed: Boolean = false,
) {
    /** A new device is on its way into the account, and the store still names the one before. */
    val isEnrolling get() = !isEnrolled

    /** The one key of a scan that serves in this session, in hex: the scan's own list came with it, and no session was refused since. */
    val servingJoinedKey get() = joinCheckpoint?.key?.takeIf { it != joinRevoked }

    /** From now on no key of a scan serves, until a newer scan brings its list. */
    internal fun withoutJoinedKey() = if (joinCheckpoint == null) this else copy(joinRevoked = joinCheckpoint.key, joinCheckpoint = null)

    override fun toString() = "StoredSession"
}

/** The file is there and does not say who is signed in, or it cannot be read now. That is never the same as "nobody is signed in". */
class SessionUnreadable(
    cause: Exception,
    /** It was read, and is wrong: it never heals. Else the disk did not give it, and later it may. */
    val isDamaged: Boolean,
) : IOException("the session cannot be read", cause)

/** `session.json` in the folder of Messages. Only [StoreFolder] reads and writes the one that counts, in its turn. */
internal class SessionFile(private val file: File) {
    /**
     * Null: there is no file, so nobody is signed in.
     *
     * @throws SessionUnreadable
     */
    fun read(): StoredSession? {
        val bytes = try {
            Files.readAllBytes(file.toPath())
        } catch (_: NoSuchFileException) {
            return null
        } catch (error: IOException) {
            throw SessionUnreadable(error, isDamaged = false)
        }
        return try {
            decode(bytes)
        } catch (error: Exception) {
            // What the readers of JSON throw, and never with what they read.
            throw SessionUnreadable(error, isDamaged = true)
        }
    }

    /** On the disk when it returns, and until then the old one is. */
    fun write(session: StoredSession) = prepare(session).takesPlaceOf(file)

    /** [session] beside the one that counts. It counts for nothing before it takes its place. */
    fun prepare(session: StoredSession): File = file.prepareText(String(encode(session), Charsets.UTF_8))

    fun take(prepared: File, within: (move: () -> Unit) -> Unit) = prepared.takesPlaceOf(file, within)

    /** What a process has prepared that then died. */
    fun dropPrepared() {
        val left = file.resolveSibling("${file.name}.new")
        if (left.isThere()) left.deleteForGood()
    }

    internal companion object {
        private const val VERSION = 1uL

        fun encode(session: StoredSession): ByteArray = session.run {
            of(
                "v" to JSONValue.Whole(VERSION), "account_id" to text(account.uuidString), "member_number" to JSONValue.Whole(memberNumber),
                "created_at" to JSONValue.Whole(createdAtMs), "method" to text(method), "handle" to text(handle), "device_id" to text(device?.uuidString),
                "device_key" to deviceKeyHash?.let { bytes(it.raw) },
                "enrollment_key" to text(enrollmentKey),
                "enrollment_prekeys" to JSONValue.Array(enrollmentPrekeys.map { of("pk" to bytes(it.key), "sig" to bytes(it.signature)) }),
                "enrolled" to JSONValue.Bool(isEnrolled), "banned" to JSONValue.Bool(isBanned), "banned_rule" to whole(bannedRule),
                "invalid" to JSONValue.Bool(isInvalid), "ended" to text(ended?.wireName), "profile_name" to text(profileName),
                "profile_revision" to whole(profileRevision), "profile_pending" to text(profilePending?.stored), "profile_ask" to JSONValue.Bool(asksForProfile),
                "announce_owed" to profileAnnounceOwed?.let { of("removed" to JSONValue.Bool(it.removed), "marked" to JSONValue.Bool(it.isMarked)) },
                "key_asked" to JSONValue.Bool(wasAskedForKey),
                "join_checkpoint" to joinCheckpoint?.let { of("version" to JSONValue.Whole(it.version), "hash" to text(it.hash), "key" to text(it.key)) },
                "join_revoked" to text(joinRevoked), "token_id" to text(tokenID), "blocks_sync_owed" to JSONValue.Bool(isBlocksSyncOwed),
            ).serialized()
        }

        /** A member that is missing or wrong throws, but for those that may be nothing: a default would be a guess about a person's account. */
        fun decode(bytes: ByteArray): StoredSession = JSONObjectReader(StrictJSON.parse(bytes)).run {
            require(int("v") == VERSION) { "another version" }
            StoredSession(
                account = id("account_id"), memberNumber = int("member_number"), createdAtMs = int("created_at"), method = string("method"),
                handle = optional("handle", read = ::string), device = optional("device_id", read = ::id),
                deviceKeyHash = optional("device_key", read = ::data)?.let { requireNotNull(Bytes32.of(it)) }, enrollmentKey = optional("enrollment_key", read = ::string),
                enrollmentPrekeys = array("enrollment_prekeys").map { JSONObjectReader(it).run { SavedPrekey(data("pk"), data("sig")) } },
                isEnrolled = bool("enrolled"), isBanned = bool("banned"), bannedRule = optional("banned_rule", read = ::int), isInvalid = bool("invalid"),
                // A reason that nobody knows here is no reason: the session has ended all the same.
                ended = optional("ended", read = ::string)?.let(SessionEnd::named),
                profileName = string("profile_name"), profileRevision = optional("profile_revision", read = ::int),
                profilePending = optional("profile_pending", read = ::string)?.let { word -> ProfilePending.entries.first { it.stored == word } },
                asksForProfile = bool("profile_ask"),
                profileAnnounceOwed = optional("announce_owed", read = ::obj)?.run { ProfileAnnounceOwed(bool("removed"), bool("marked")) },
                wasAskedForKey = bool("key_asked"),
                joinCheckpoint = optional("join_checkpoint", read = ::obj)?.run { JoinCheckpoint(int("version"), string("hash"), string("key")) },
                joinRevoked = optional("join_revoked", read = ::string), tokenID = optional("token_id", read = ::string), isBlocksSyncOwed = bool("blocks_sync_owed"),
            )
        }

        /** Without the members that are nothing. */
        private fun of(vararg members: Pair<String, JSONValue?>) = JSONValue.Object(members.mapNotNull { (name, value) -> value?.let { JSONValue.Member(name, it) } })
        private fun text(value: String?) = value?.let(JSONValue::Text)
        private fun whole(value: ULong?) = value?.let(JSONValue::Whole)
        private fun bytes(value: ByteArray) = JSONValue.Text(Base64URL.encode(value))
    }
}

/** Where the account stands. The surface has one screen for each (docs/plan/05, MS-182). */
sealed interface AccountStanding {
    /** Not known yet, or something that would say it cannot be read. */
    data object Loading : AccountStanding
    data object UpdateRequired : AccountStanding
    data object SignedOut : AccountStanding
    data object Banned : AccountStanding
    data object SignInAgain : AccountStanding
    data class NeedsHandle(val session: StoredSession) : AccountStanding
    data class SettingUp(val session: StoredSession) : AccountStanding
    data class Ready(val session: StoredSession) : AccountStanding
}

/** How far [AccountStanding.SettingUp] is. */
enum class SetupStep { PUBLISHING, WAITING_FOR_KEY, KEY_MISSING, TOO_MANY_DEVICES }

enum class TokenState { PRESENT, MISSING, UNREADABLE }

/** All that the standing follows from. */
data class Known(
    val isBooted: Boolean = true,
    /** The server refuses this version of Plain. */
    val needsUpdate: Boolean = false,
    /** The session file, a note of a Sign Out or of a deletion, or the folder cannot be read. */
    val isUnreadable: Boolean = false,
    val session: StoredSession? = null,
    /** Signed out or deleted, and its files or its last word to the server are still owed. */
    val isLeaving: Boolean = false,
    val token: TokenState = TokenState.PRESENT,
    val hasStore: Boolean = false,
) {
    /** In the iPhone's order: each line counts only if none before it does. */
    val standing: AccountStanding get() = when {
        !isBooted -> AccountStanding.Loading
        needsUpdate -> AccountStanding.UpdateRequired
        isUnreadable -> AccountStanding.Loading
        session == null || isLeaving -> AccountStanding.SignedOut
        session.isBanned -> AccountStanding.Banned
        session.isInvalid || token == TokenState.MISSING -> AccountStanding.SignInAgain
        token == TokenState.UNREADABLE -> AccountStanding.SettingUp(session)
        session.handle == null -> AccountStanding.NeedsHandle(session)
        session.isEnrolled && hasStore -> AccountStanding.Ready(session)
        else -> AccountStanding.SettingUp(session)
    }
}
