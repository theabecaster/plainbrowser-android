package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.Body
import com.plainbrowser.core.messagescore.Crypto
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.JSONValue
import com.plainbrowser.core.messagescore.MentionRange
import com.plainbrowser.core.messagescore.MessageMentions
import com.plainbrowser.core.messagescore.OwnIdentity
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.arguments

/** A range of a stored text, and whether its words were that person's name when the text came. Only then they are drawn as the name of today. */
internal class StoredMention(val range: MentionRange, val isNamed: Boolean)

/**
 * The column `message.mentions`, in the iPhone's form: `h` the first 16 hex digits of the text's SHA-256, `r` the ranges as `[account, start, length,
 * named]`, `v` the membership version they were checked at when that is not the message's own. A path that changes the text alone leaves ranges whose
 * hash is of another text, and nobody draws those.
 */
internal object StoredMentions {
    /** Null for no ranges. */
    fun bind(mentions: List<StoredMention>, text: String, version: ULong? = null): String? {
        if (mentions.isEmpty()) return null
        val ranges = mentions.map { m ->
            JSONValue.Array(listOf(m.range.account.uuidString, "${m.range.start}", "${m.range.length}", if (m.isNamed) "1" else "0").map(JSONValue::Text))
        }
        val members = listOfNotNull(
            JSONValue.Member("h", JSONValue.Text(hash(text))), JSONValue.Member("r", JSONValue.Array(ranges)), version?.let { JSONValue.Member("v", JSONValue.Whole(it)) },
        )
        return JSONValue.Object(members).serialized().decodeToString()
    }

    private fun hash(text: String) = Crypto.sha256(text.toByteArray()).hex.take(16)

    /**
     * The column for the words that [e] brings: the ranges that its sender gave, and the `@handle` of whom an older sender listed. Null in a chat of two,
     * and for a sender who names nobody else.
     */
    fun received(e: Arrival, words: String?, isGroup: Boolean, own: OwnIdentity, characters: MessageMentions, version: ULong?, db: Database): String? {
        val listed = (e.body as? Body.Text)?.mentions.orEmpty()
        if (!isGroup || words.isNullOrEmpty() || e.mentions.isEmpty() && listed.isEmpty()) return null
        val people = (e.mentions.map { it.account } + listed).toSet().associateWith { account ->
            if (account == own.account) own.name to own.handle
            else db.fetchOne("SELECT display_name, handle FROM contact WHERE account_id = ?", arguments(account.uuidString)) { it.text(0) to it.text(1) } ?: (null to null)
        }
        val ranges = characters.readerRanges(e.mentions, words, listed) { people[it]?.second }.filter { it.account != e.sender }
        val mentions = ranges.map { r ->
            val (name, handle) = people.getValue(r.account)
            StoredMention(r, MessageMentions.wordsName(words.substring(r.start, r.end), name, handle))
        }
        return bind(mentions, words, version)
    }
}
