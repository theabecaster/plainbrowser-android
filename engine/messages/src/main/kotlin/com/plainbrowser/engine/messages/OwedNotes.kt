package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.damagedLedgerRecoveryAttempts
import com.plainbrowser.core.messagescore.DeletionScope
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.JSONException
import com.plainbrowser.core.messagescore.JSONObjectReader
import com.plainbrowser.core.messagescore.JSONValue
import com.plainbrowser.core.messagescore.MemberException
import com.plainbrowser.core.messagescore.OwedNote
import com.plainbrowser.core.messagescore.PendingDelete
import com.plainbrowser.core.messagescore.Secret
import com.plainbrowser.core.messagescore.StrictJSON
import com.plainbrowser.core.storage.NoteFiles
import com.plainbrowser.core.storage.SecretRead
import java.io.IOException
import java.util.UUID

/** Nothing can be said of it now: the phone is locked, or its disk or Keystore failed. Nothing has changed, and it is asked again. */
class NotNow : IOException("cannot be read now")

/** More tokens may prove a Start Fresh than one request takes, and the server has not said which of them do. Nothing was sent. */
class NotAsked : IOException("the server has not answered")

/** A later version of Plain wrote this note. It and its key stay for that one, and what needs the note waits. */
class LaterNote : IOException("a note of a later version")

/** A session whose end the server has yet to be told of. [isBanned]: its account is, so the server takes nothing else from it (docs/plan/05, 2.24). It never becomes untrue again. */
data class OwedSignOut(val token: ID16, val isBanned: Boolean) { override fun toString() = "OwedSignOut" }

/** Somebody wants the account deleted. [token] is the session that asks, and [request] stays the same however often it asks. [isSent]: the server may have done it. */
data class DeletionWish(val account: ID16, val token: ID16, val request: ID16, val isSent: Boolean) { override fun toString() = "DeletionWish" }

/** [debts]: accounts that the server has deleted, and what still has to go here. */
class Deletions(val debts: Map<ID16, PendingDelete> = emptyMap(), val wishes: List<DeletionWish> = emptyList()) { override fun toString() = "Deletions" }

/**
 * What outlives Sign Out, in a folder beside that of Messages and in no backup (docs/plan/05, 2.24):
 *
 * - `signouts.json`: for each session the server still has to end, the id of its token and the route.
 * - `leaving.json`: the session whose Sign Out was asked for and could not be done yet, by the id of its token.
 * - `deletions.json`: accounts whose deletion is asked for or owed here, by their ids.
 * - `signout-<id of the token>.note`: what that session had not sent ([OwedNote]). It is sealed as a whole, under a key of its own among the phone's secrets.
 * - `later-<random id>.note`: the same, for the next session of the account. There is one for each account at most.
 *
 * So whoever reads these files, without the phone's Keystore, learns ids and nothing else. A key is there before its note and goes before it: a note without its key is nobody's.
 *
 * Nobody waits for a server in here. One at a time calls it ([AccountLife]).
 */
class OwedNotes(
    private val files: NoteFiles, private val custody: KeyCustody, private val start: String = UUID.randomUUID().toString(), private val newKey: () -> Secret = Secret::random,
) {
    /** An earlier start may have found the list of deletions damaged. */
    private var mayBeCounted = true

    // The lists

    /**
     * A damaged list is made anew from the tokens, which say as much but for the route, and that the server says again.
     *
     * @throws IOException
     */
    suspend fun signOuts(): List<OwedSignOut> {
        // Before the first unlock the folder looks empty, and this says so.
        val items = custody.items()
        val content = files.read(SIGN_OUTS) ?: return emptyList()
        objects(content, "owed", ::signOut)?.let { return it }
        val readable = salvaged(content, ::signOut)
        val owed = readable + items.mapNotNull { (it as? SecretItem.SignOutToken)?.id }.sorted().filter { id -> readable.none { it.token == id } }.map { OwedSignOut(it, isBanned = false) }
        return owed.also { write(it) }
    }

    /** @throws IOException */
    suspend fun write(owed: List<OwedSignOut>) = if (owed.isEmpty()) files.delete(SIGN_OUTS) else files.write(SIGN_OUTS, list("owed" to owed.map {
        json("token" to JSONValue.Text(it.token.uuidString), "banned" to JSONValue.Bool(it.isBanned))
    }))

    /**
     * A damaged list is never an empty one: nothing else says what it held. After some starts that all found it so it is put aside, and what can be read of it counts.
     *
     * @throws IOException
     */
    suspend fun deletions(): Deletions {
        val _ = custody.items()
        val content = files.read(DELETIONS) ?: return Deletions().also { countAnew() }
        val debts = objects(content, "debts", ::debt)
        val wishes = objects(content, "wishes", ::wish)
        if (debts != null && wishes != null) return Deletions(debts.toMap(), wishes).also { countAnew() }
        if (!isDamagedForGood()) throw NotNow()
        files.write(DAMAGED, content)
        return Deletions(salvaged(content, ::debt).toMap(), salvaged(content, ::wish)).also {
            write(it)
            countAnew()
        }
    }

    /** The list is whole, so the next damage is another one. If the disk refuses, the next look does it. */
    private suspend fun countAnew() {
        if (!mayBeCounted) return
        try { files.delete(DAMAGE) } catch (_: IOException) { return }
        mayBeCounted = false
    }

    /** @throws IOException */
    suspend fun write(deletions: Deletions) {
        if (deletions.debts.isNotEmpty() || deletions.wishes.isNotEmpty()) return files.write(DELETIONS, list(
            "debts" to deletions.debts.toSortedMap().map { (account, debt) ->
                json(
                    "account" to JSONValue.Text(account.uuidString), "everything" to JSONValue.Bool(debt.scope == DeletionScope.WholeVault),
                    "filesGone" to JSONValue.Bool(debt.localErased), "secretsGone" to JSONValue.Bool(debt.secretsDeleted),
                )
            },
            "wishes" to deletions.wishes.map {
                json("account" to JSONValue.Text(it.account.uuidString), "token" to JSONValue.Text(it.token.uuidString), "request" to JSONValue.Text(it.request.uuidString), "sent" to JSONValue.Bool(it.isSent))
            },
        ))
        // The copy names accounts, and without the list nobody looks for it. The count goes last: a list that is damaged still is damaged for good.
        for (name in listOf(DAMAGED, DELETIONS, DAMAGE)) files.delete(name)
    }

    /** Whether enough starts have found it damaged. Each counts once, and one that cannot be written down does not. */
    private suspend fun isDamagedForGood(): Boolean {
        val seen = files.read(DAMAGE)?.decodeToString()?.lines()?.filter { it.isNotEmpty() }.orEmpty()
        val now = if (start in seen) seen else seen + start
        mayBeCounted = true
        if (now.size > seen.size) files.write(DAMAGE, now.joinToString("\n").encodeToByteArray())
        return now.size >= FixedChoices.damagedLedgerRecoveryAttempts
    }

    /**
     * The token's id of the session that a person wanted to leave, and could not yet. Null: nobody does.
     *
     * @throws IOException it cannot be read, or it is damaged. That is never "nobody", and never anybody either.
     */
    suspend fun leaving(): ID16? {
        val _ = custody.items()
        val content = files.read(LEAVING) ?: return null
        return orNull { JSONObjectReader(StrictJSON.parse(content)).id("token") } ?: throw NotNow()
    }

    /** Whatever it says, and whether or not it can be read. */
    suspend fun isLeavingThere() = LEAVING in files.names()

    /** @throws IOException */
    suspend fun writeLeaving(token: ID16?) = if (token == null) files.delete(LEAVING) else files.write(LEAVING, json("token" to JSONValue.Text(token.uuidString)).serialized())

    private fun signOut(from: JSONObjectReader) = OwedSignOut(from.id("token"), from.bool("banned"))
    private fun wish(from: JSONObjectReader) = DeletionWish(from.id("account"), from.id("token"), from.id("request"), from.bool("sent"))
    private fun debt(from: JSONObjectReader) =
        from.id("account") to PendingDelete(if (from.bool("everything")) DeletionScope.WholeVault else DeletionScope.AccountOnly, from.bool("filesGone"), from.bool("secretsGone"))

    private fun json(vararg members: Pair<String, JSONValue>) = JSONValue.Object(members.map { (name, value) -> JSONValue.Member(name, value) })
    private fun list(vararg lists: Pair<String, List<JSONValue>>) = json(*lists.map { (name, items) -> name to JSONValue.Array(items) }.toTypedArray()).serialized()

    private fun <T : Any> orNull(work: () -> T): T? = try { work() } catch (_: JSONException) { null } catch (_: MemberException) { null }

    /** Null when it is damaged, be it one entry of it. */
    private fun <T : Any> objects(content: ByteArray, name: String, read: (JSONObjectReader) -> T): List<T>? = orNull {
        JSONObjectReader(StrictJSON.parse(content)).array(name).map { read(JSONObjectReader(it)) }
    }

    /** Every entry that is whole. */
    private fun <T : Any> salvaged(content: ByteArray, read: (JSONObjectReader) -> T): List<T> =
        ENTRY.findAll(content.decodeToString()).mapNotNull { part -> orNull { read(JSONObjectReader(StrictJSON.parse(part.value.encodeToByteArray()))) } }.toList()

    // The notes

    /**
     * What this session had not sent. Null: nothing, or nobody can read it any more.
     *
     * @throws LaterNote
     */
    suspend fun note(token: ID16): OwedNote? = open(SIGN_OUT, token)

    /** Keeps [note] with what a Sign Out before it, that was cut short, has kept. */
    suspend fun keep(token: ID16, note: OwedNote) {
        // One of a later version keeps its place, and nobody is held back by it.
        val there = try { note(token) } catch (_: LaterNote) { return keepForLater(note) }
        seal(SIGN_OUT, token, there?.takeIf { it.account == note.account }?.plus(note) ?: note)
    }

    /** A part of it went up, and this is left. */
    suspend fun replace(token: ID16, note: OwedNote) = seal(SIGN_OUT, token, note)
    suspend fun drop(token: ID16) = drop(SIGN_OUT, token)

    /** For the next session of its account. Only what may be sent at any time stays. */
    suspend fun keepForLater(note: OwedNote) {
        if (note.lasting.isEmpty) return
        val there = laterOf(note.account)
        seal(LATER, there?.first ?: ID16.random(), there?.second?.plus(note.lasting) ?: note.lasting)
    }

    suspend fun later(account: ID16): OwedNote? = laterOf(account)?.second

    /** [left] of what was [sent]. What came to the note meanwhile stays. */
    suspend fun sentLater(sent: OwedNote, left: OwedNote) {
        val (id, note) = laterOf(sent.account) ?: return
        seal(LATER, id, note.without(sent, left))
    }

    private suspend fun laterOf(account: ID16): Pair<ID16, OwedNote>? {
        val _ = custody.items()
        for (id in ids(LATER)) openOrPass(LATER, id)?.let { if (it.account == account) return id to it }
        return null
    }

    /** The account is deleted: nobody can ever send them. */
    suspend fun forget(account: ID16) {
        val _ = custody.items()
        for (kind in KINDS) for (id in ids(kind)) if (openOrPass(kind, id)?.account == account) drop(kind, id)
    }

    /** Null also for one of a later version: whose it is, is not known. */
    private suspend fun openOrPass(kind: String, id: ID16): OwedNote? = try { open(kind, id) } catch (_: LaterNote) { null }

    /** Once at a start: what a death left. A key and a note of which one is missing, and the notes of sessions that [isOwed] does not know. */
    suspend fun tidy(isOwed: (ID16) -> Boolean) {
        val keys = custody.items().filterIsInstance<SecretItem.NoteKey>().map { it.id }
        val there = HashSet<ID16>()
        for (kind in KINDS) for (id in ids(kind)) {
            there += id
            val note = try { open(kind, id) } catch (_: LaterNote) { continue }
            if (kind == SIGN_OUT && !isOwed(id) || note == null) drop(kind, id)
        }
        for (id in keys) if (id !in there) custody.delete(SecretItem.NoteKey(id))
    }

    private suspend fun ids(kind: String) = files.names().mapNotNull { name -> NOTE.matchEntire(name)?.takeIf { it.groupValues[1] == kind }?.let { ID16.parse(it.groupValues[2]) } }.sorted()
    private fun name(kind: String, id: ID16) = "$kind-${id.uuidString}.note"

    /** Null also when its key is gone or it is damaged: then it is of use to nobody. */
    private suspend fun open(kind: String, id: ID16): OwedNote? {
        val key = key(id) ?: return null
        return key.use {
            val sealed = files.read(name(kind, id)) ?: return null
            if (OwedNote.isOfLaterVersion(sealed)) throw LaterNote()
            OwedNote.open(sealed, key, name(kind, id))
        }
    }

    private suspend fun key(id: ID16): Secret? = when (val answer = custody.read(SecretItem.NoteKey(id), isExpected = false)) {
        is SecretRead.Present -> answer.value
        SecretRead.Absent, SecretRead.Lost -> null
        SecretRead.Unavailable -> throw NotNow()
    }

    private suspend fun seal(kind: String, id: ID16, note: OwedNote) {
        if (note.isEmpty) return drop(kind, id)
        val there = key(id)
        (there ?: newKey()).use { key ->
            if (there == null) custody.writeOwed(SecretItem.NoteKey(id), key)
            files.write(name(kind, id), note.sealed(key, name(kind, id)))
        }
        // What it stands for goes next.
        if (open(kind, id) == null) throw NotKept()
    }

    private suspend fun drop(kind: String, id: ID16) {
        // Without the key the rest is nothing, whatever the disk still holds of it.
        custody.delete(SecretItem.NoteKey(id))
        files.delete(name(kind, id))
    }

    private companion object {
        const val SIGN_OUTS = "signouts.json"
        const val LEAVING = "leaving.json"
        const val DELETIONS = "deletions.json"
        const val DAMAGED = "deletions.damaged"
        const val DAMAGE = "deletions.damage"
        const val SIGN_OUT = "signout"
        const val LATER = "later"
        val KINDS = listOf(SIGN_OUT, LATER)
        val NOTE = Regex("""(signout|later)-([0-9a-f-]{36})\.note""")
        val ENTRY = Regex("""\{[^{}]*\}""")
    }
}
