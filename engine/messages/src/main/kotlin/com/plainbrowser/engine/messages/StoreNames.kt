package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesGroupPhotoRefLife
import com.plainbrowser.core.messagescore.AttachmentCipher
import com.plainbrowser.core.messagescore.AttachmentRef
import com.plainbrowser.core.messagescore.Body
import com.plainbrowser.core.messagescore.Bytes32
import com.plainbrowser.core.messagescore.JSONValue
import com.plainbrowser.core.messagescore.MessagesRules
import com.plainbrowser.core.messagescore.StrictJSON
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.Row
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.sqlite.longOrNull

/**
 * What people and groups are called and look like (docs/plan/05, MS-217, 218 and 707; `MessagesEngine+GroupPhoto.swift` and `+Photos.swift`). The newest word stands, whatever order the
 * words come in: of a person by the server's time, of a group by its place in the chat. A picture is only noted here; it is shown when it was fetched and fits its hash.
 */
internal class StoreNames(private val db: Database, private val nowMs: Long) {
    // A person

    fun person(contact: Long, body: Body.Profile, at: Long) {
        db.execute("UPDATE contact SET display_name = ?1, name_at = ?2 WHERE id = ?3 AND name_at <= ?2", arguments(body.name.ifEmpty { null }, at, contact))
        if (body.photo != Body.ProfilePhoto.Unchanged) photo(contact, (body.photo as? Body.ProfilePhoto.Photo)?.ref, at)
    }

    private fun photo(contact: Long, ref: AttachmentRef?, at: Long) {
        val (shown, pending) = db.fetchOne("SELECT avatar_attachment_id, photo_pending_id FROM contact WHERE id = ? AND photo_at <= ?", arguments(contact, at), ::two) ?: return
        db.execute("UPDATE contact SET photo_at = ? WHERE id = ?", arguments(at, contact))
        fun drop(columns: String, vararg ids: Long?) {
            db.execute("UPDATE contact SET $columns WHERE id = ?", arguments(contact))
            ids.forEach(::drop)
        }
        if (ref == null) return drop("avatar_attachment_id = NULL, photo_pending_id = NULL", shown, pending)
        fun names(id: Long?) = id != null && db.fetchOne("SELECT 1 FROM attachment WHERE id = ? AND server_id = ?", arguments(id, ref.id.uuidString)) { true } == true
        if (names(pending)) return
        // The one that is shown is the newest again, so none on its way takes its place.
        if (names(shown)) return if (pending != null) drop("photo_pending_id = NULL", pending) else Unit
        if (!isUsable(ref)) return
        drop(pending)
        db.execute("UPDATE contact SET photo_pending_id = ? WHERE id = ?", arguments(note(ref, ref.expiresAt.toLong()), contact))
    }

    // A group

    /** A word that only says again what the change at [of] said counts as of there, and never above its own envelope, so said late it undoes nothing. */
    private fun order(of: ULong?, seq: ULong) = minOf(of ?: seq, seq).toLong()

    /** At one place two names are a lie about `of`. The greater one stands, so that all phones agree. */
    fun title(chat: Long, name: String, of: ULong?, seq: ULong) = db.execute(
        "UPDATE conversation SET title = ?1, title_seq = ?2 WHERE id = ?3 AND (title_seq < ?2 OR title_seq = ?2 AND coalesce(title, '') < ?4)",
        arguments(name.ifEmpty { null }, order(of, seq), chat, name),
    )

    /** [photo] null: the group has none any more. [by] is not kept of a word said again: who changed the picture is somebody else. */
    fun photo(chat: Long, photo: Pair<AttachmentRef, Bytes32>?, of: ULong?, seq: ULong, by: Long) {
        class Held(val seq: Long, val hash: Bytes32?, val shown: Long?, val pending: Long?)
        val held = db.fetchOne("SELECT avatar_attachment_id, photo_pending_id, photo_seq, photo_hash FROM conversation WHERE id = ?", arguments(chat)) { row ->
            Held(row.long(2), row.blob(3)?.let(Bytes32::of), row.longOrNull(0), row.longOrNull(1))
        }!!
        val order = order(of, seq)
        val hash = photo?.second
        val isSame = held.hash == hash
        val author = if (of == null) by else null
        if (order == held.seq && held.seq > 0 && isSame) {
            // The change itself, after somebody had said it again.
            if (of == null) db.execute("UPDATE conversation SET photo_by = coalesce(photo_by, ?) WHERE id = ?", arguments(by, chat))
            if (photo != null) want(chat, photo.first, photo.second, held.shown, held.pending, isSame = true)
            return
        }
        if (order < held.seq || order == held.seq && (hash?.hex ?: "") <= (held.hash?.hex ?: "")) return
        if (photo == null) return drop(chat, order, author, held.shown, held.pending)
        db.execute(
            """
            UPDATE conversation SET photo_seq = ?1, photo_by = CASE WHEN ?2 THEN coalesce(photo_by, ?3) ELSE ?3 END, photo_hash = ?4,
              photo_fresh_until = CASE WHEN ?5 THEN photo_fresh_until ELSE 0 END WHERE id = ?6
            """,
            arguments(order, if (isSame && of != null) 1L else 0L, author, photo.second.raw, if (isSame) 1L else 0L, chat),
        )
        want(chat, photo.first, photo.second, held.shown, held.pending, isSame)
    }

    private fun drop(chat: Long, seq: Long, by: Long?, shown: Long?, pending: Long?) {
        db.execute(
            """
            UPDATE conversation SET photo_seq = ?, photo_by = ?, photo_hash = NULL, avatar_attachment_id = NULL, photo_pending_id = NULL, photo_repeat = 0, photo_fresh_until = 0
            WHERE id = ?
            """,
            arguments(seq, by, chat),
        )
        drop(shown)
        drop(pending)
    }

    /** Makes the picture the one on its way, unless it is the one that is shown. [isSame]: the word before named it too. */
    private fun want(chat: Long, ref: AttachmentRef, hash: Bytes32, shown: Long?, pending: Long?, isSame: Boolean) {
        // No word is believed that a file lives longer than the server keeps one, or it would be tried for ever.
        val expires = minOf(ref.expiresAt, (nowMs + FixedChoices.messagesGroupPhotoRefLife.inWholeMilliseconds).toULong()).toLong()
        if (shown != null && db.fetchOne("SELECT 1 FROM attachment WHERE id = ? AND state = 2 AND file_name = ?", arguments(shown, "avatar-${hash.hex}.jpg")) { true } == true) {
            if (pending != null) {
                db.execute("UPDATE conversation SET photo_pending_id = NULL WHERE id = ?", arguments(chat))
                drop(pending)
            }
            // The server has a copy until then, so this phone need not send one.
            if (isUsable(ref)) db.execute("UPDATE conversation SET photo_fresh_until = max(photo_fresh_until, ?) WHERE id = ?", arguments(expires, chat))
            return
        }
        if (!isUsable(ref)) {
            // Another picture than the one shown, and none comes: every phone shows none.
            if (!isSame) {
                db.execute("UPDATE conversation SET photo_pending_id = NULL, avatar_attachment_id = NULL WHERE id = ?", arguments(chat))
                drop(pending)
                drop(shown)
            }
            return
        }
        if (pending != null && db.fetchOne("SELECT 1 FROM attachment WHERE id = ? AND state = 0 AND server_id = ?", arguments(pending, ref.id.uuidString)) { true } == true) return
        // One that never opens keeps no good one out.
        drop(pending)
        db.execute("UPDATE conversation SET photo_pending_id = ? WHERE id = ?", arguments(note(ref, expires), chat))
    }

    /** A line where the name or the photo changed. The same one again is kept and not shown, and the next line is judged anew, so all phones end with the same lines in whatever order they came. */
    fun line(chat: Long, member: String, value: String, e: Arrival, author: Long, isOwn: Boolean) {
        fun near(order: String) = db.fetchOne(
            "SELECT id, card_data FROM message WHERE conversation_id = ?1 AND kind = ${MessageKind.SYSTEM.stored} AND instr(CAST(card_data AS TEXT), ?2) > 0 AND seq $order LIMIT 1",
            arguments(chat, "\"$member\":", e.seq.toLong()),
        ) { row -> row.long(0) to (StrictJSON.parse(row.blob(1)!!).member(member) as JSONValue.Text).text }
        fun json(value: String, isRepeated: Boolean) = JSONValue.Object(
            listOfNotNull(JSONValue.Member(member, JSONValue.Text(value)), if (isRepeated) JSONValue.Member("repeated", JSONValue.Bool(true)) else null),
        ).serialized()
        near("> ?3 ORDER BY seq")?.let { (id, next) -> db.execute("UPDATE message SET card_data = ? WHERE id = ?", arguments(json(next, next == value), id)) }
        val isRepeated = near("< ?3 ORDER BY seq DESC")?.second.orEmpty() == value
        db.execute(
            """
            INSERT INTO message (conversation_id, author_id, client_id, seq, sort_key, membership_version, sent_at, server_at, kind, state, card_data, author_device)
            VALUES (?1, ?2, ?3, ?4, ?4, ?5, ?6, ?7, ${MessageKind.SYSTEM.stored}, ?8, ?9, ?10)
            """,
            arguments(
                chat, author, e.clientID.bytes, e.seq.toLong(), e.header.membershipVersion.toLong(), e.header.senderTs.toLong(), e.at.toLong(),
                if (isOwn) MessageState.SENT else MessageState.RECEIVED, json(value, isRepeated), e.header.senderDevice.uuidString,
            ),
        )
        if (!isOwn) StoreEvidence.keep(db, db.lastInsertedRowID, e, nowMs)
    }

    /**
     * A group's name and photo go with the lines that said them: all of it when this account is out of the group or has deleted the chat, else what was said up to [through]
     * (`forgetGroupWords`). What this phone has not sent of it yet is the outbox's (M5.4). True: something was there, and the write has to wipe it.
     */
    fun forget(chat: Long, through: Long? = null): Boolean {
        class Held(val title: Long, val photo: Long, val shown: Long?, val pending: Long?, val isNamed: Boolean)
        val held = db.fetchOne("SELECT avatar_attachment_id, photo_pending_id, title_seq, photo_seq, title IS NOT NULL FROM conversation WHERE id = ? AND kind = 1", arguments(chat)) {
            Held(it.long(2), it.long(3), it.longOrNull(0), it.longOrNull(1), it.long(4) != 0L)
        } ?: return false
        val last = through ?: Long.MAX_VALUE
        db.execute("DELETE FROM message WHERE conversation_id = ? AND kind = ${MessageKind.SYSTEM.stored} AND seq <= ?", arguments(chat, last))
        val hadLines = db.changesCount > 0
        if (held.photo <= last) drop(chat, 0, null, held.shown, held.pending)
        if (held.title <= last) db.execute("UPDATE conversation SET title = NULL, title_seq = 0 WHERE id = ?", arguments(chat))
        return hadLines || held.photo <= last && (held.shown ?: held.pending) != null || held.title <= last && held.isNamed
    }

    // Pictures

    private fun two(row: Row) = row.longOrNull(0) to row.longOrNull(1)

    /** Its file goes with it: a trigger notes the name for the next sweep. */
    private fun drop(attachment: Long?) {
        if (attachment != null) db.execute("DELETE FROM attachment WHERE id = ? AND kind = $PICTURE", arguments(attachment))
    }

    /** One that this phone would keep, and that the server has still. */
    private fun isUsable(ref: AttachmentRef) = (ref.type == AttachmentRef.MediaType.Jpeg || ref.type == AttachmentRef.MediaType.Png) && ref.expiresAt > nowMs.toULong() &&
        ref.size <= AttachmentCipher.sealedLength(MessagesRules.profilePhotoMaxBytes.toLong()).toULong()

    private fun note(ref: AttachmentRef, expires: Long): Long {
        db.execute(
            """
            INSERT INTO attachment (message_id, server_id, kind, direction, byte_size, sha256, key, mime, width, height, state, expires_at, updated_at)
            VALUES (NULL, ?, $PICTURE, 0, ?, ?, ?, ?, ?, ?, 0, ?, ?)
            """,
            arguments(ref.id.uuidString, ref.size.toLong(), ref.sha256.raw, ref.key.raw, ref.type.wireName, ref.w.toLong(), ref.h.toLong(), expires, nowMs),
        )
        return db.lastInsertedRowID
    }

    private companion object {
        /** `attachment.kind`: the photo of a person or a group. */
        const val PICTURE = 3L
    }
}
