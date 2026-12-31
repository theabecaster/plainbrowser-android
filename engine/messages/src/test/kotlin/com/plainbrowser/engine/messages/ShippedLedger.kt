package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.sameText
import com.plainbrowser.core.messagescore.Body
import com.plainbrowser.core.messagescore.BodyReader
import com.plainbrowser.core.messagescore.CardData
import com.plainbrowser.core.messagescore.ConversationLedger.Answer
import com.plainbrowser.core.messagescore.ConversationLedger.OutboxKind
import com.plainbrowser.core.messagescore.ConversationLedger.OutboxState
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.MentionRange
import com.plainbrowser.core.messagescore.MessagesRules
import com.plainbrowser.core.messagescore.ReplayKey

/**
 * What the shipped iPhone keeps of its conversations, as `MessagesEngine+Apply.swift`, `+History` and `+Friends` say it at the pin, written down a second
 * time and in memory: the judge of [StoreLedger]. Of it the store differs where nobody sees it, and the judge has the store's: a message that was
 * taken back before it opened gets no words when it opens; what waits at or below a deleted place goes at once, and so does what waits for a message that is taken back; what
 * waited for a placeholder is applied when that opens, and not at the next start; a message that is taken back keeps neither names nor the place of its last edit; what did not open
 * in one chat says nothing of the same row in another.
 *
 * What the shipped engine does beside this is not judged here: see "What the judge does not see" in docs/decisions.md.
 *
 * The outbox is that of the recorded ledger, as far as it meets what comes in (docs/plan/05, M5.4, brings the shipped one).
 */
internal class ShippedLedger(private val me: ID16, private val phone: ID16, private val bodies: BodyReader, private val handles: Map<ID16, String>) {
    data class Key(val author: ID16, val client: ID16)
    data class Failure(val sender: ID16, val device: ID16, val client: ID16)
    enum class Mark { Queued, Sent, Failed, Unsent }
    class Incoming(val sender: ID16, val device: ID16, val client: ID16, val seq: Long, val sentAt: Long, val body: Body, val ranges: List<MentionRange>, val isMet: Boolean = false)
    class Reaction(val emoji: String?, val seq: Long)
    class Item(val kind: OutboxKind, var state: OutboxState, val chat: ID16, val target: Key?, var hasContent: Boolean = true)

    class Message(var seq: Long?, var sentAt: Long, var mark: Mark, var body: Body?, var isClosed: Boolean = false) {
        var edits = 0
        var lastEffect = 0L
        var snapshot = 0L
        val before = ArrayList<String?>()
        val reactions = HashMap<ID16, Reaction>()
        var names: List<MentionRange> = emptyList()
    }

    class Chat(val id: ID16, val isGroup: Boolean) {
        var isDeleted = false
        var cleared = 0L
        var worked = 0L
        var last = 0L
        val messages = LinkedHashMap<Key, Message>()
        val waiting = ArrayList<Pair<Key, Incoming>>()
        /** How far each of them went. */
        val deletes = HashMap<ID16?, Long>()
        /** Deleted for this account alone, with their places. */
        val gone = HashMap<Key, Long>()
    }

    val chats = LinkedHashMap<ID16, Chat>()
    val replay = LinkedHashSet<ReplayKey>()
    /** By the chat too, with the placeholder that stands for it. */
    val failures = LinkedHashMap<Pair<ID16, Failure>, Key?>()
    val outbox = LinkedHashMap<ID16, Item>()

    fun chat(id: ID16, isGroup: Boolean) = Chat(id, isGroup).also { chats[id] = it }

    // Receiving

    fun take(id: ID16, e: Incoming): String {
        val chat = chats.getValue(id)
        chat.worked = maxOf(chat.worked, e.seq)
        if (!replay.add(ReplayKey(e.sender, e.device, e.client))) return "Duplicate"
        if (e.seq <= chat.cleared) return "Gated"
        if (e.sender == me) outbox -= e.client
        return when (val body = e.body) {
            is Body.Unknown -> if (e.isMet) "Applied" else message(chat, e)
            is Body.Text, is Body.Card, is Body.Media, is Body.File -> message(chat, e)
            is Body.EditText, is Body.EditCard, is Body.Unsend, is Body.Reaction -> effect(chat, e, target(e))
            is Body.Sync -> {
                if (e.sender != me || e.device == phone) return "Dropped"
                val op = body.op as? Body.SyncOp.DeleteConversation ?: return "Applied"
                clear(chats[op.conversation] ?: return "Dropped", op.throughSeq.toLong(), op.deleteID)
                "Applied"
            }
            is Body.Resend -> "Ignored"
            else -> "Applied"
        }
    }

    private fun target(e: Incoming) = when (val body = e.body) {
        is Body.EditText -> Key(e.sender, body.target)
        is Body.EditCard -> Key(e.sender, body.target)
        is Body.Unsend -> Key(e.sender, body.target)
        else -> Key((body as Body.Reaction).targetAuthor, body.target)
    }

    private fun names(chat: Chat, e: Incoming, words: String?) = names(chat, e.sender, e.body, e.ranges, words)
    private fun names(chat: Chat, sender: ID16, body: Body, ranges: List<MentionRange>, words: String?): List<MentionRange> {
        if (!chat.isGroup || words == null) return emptyList()
        return bodies.mentions.readerRanges(ranges, words, (body as? Body.Text)?.mentions.orEmpty()) { handles[it] }.filter { it.account != sender }
    }

    private fun message(chat: Chat, e: Incoming): String {
        val key = Key(e.sender, e.client)
        val there = chat.messages[key]
        if (there != null && !there.isClosed) {
            if (there.seq == null) {
                there.seq = e.seq
                if (there.mark == Mark.Queued || there.mark == Mark.Failed) there.mark = Mark.Sent
                chat.last = maxOf(chat.last, e.seq)
            }
            return "Applied"
        }
        if (there != null) {
            if (there.mark == Mark.Unsent) return "Dropped"
            there.body = e.body
            there.sentAt = e.sentAt
            there.isClosed = false
            there.names = names(chat, e, e.body.messageText)
            failures.keys.removeAll { it.second == Failure(e.sender, e.device, e.client) }
        } else {
            if (key in chat.gone) return "Gated"
            chat.messages[key] = Message(e.seq, e.sentAt, Mark.Sent, e.body).also { it.names = names(chat, e, e.body.messageText) }
            chat.isDeleted = false
            chat.last = maxOf(chat.last, e.seq)
        }
        arrived(chat, key)
        return "Applied"
    }

    private fun arrived(chat: Chat, key: Key) {
        val waited = chat.waiting.filter { it.first == key }
        chat.waiting -= waited.toSet()
        for ((_, e) in waited.sortedBy { it.second.seq }) effect(chat, e, key)
    }

    private fun effect(chat: Chat, e: Incoming, key: Key): String {
        val there = chat.messages[key]
        if (there == null) {
            if (key in chat.gone) return "Gated"
            chat.waiting += key to e
            return "Parked"
        }
        if (there.mark == Mark.Unsent) return "Dropped"
        val after = e.sentAt - there.sentAt
        val old = there.body
        when (val body = e.body) {
            is Body.EditText -> {
                if (e.seq <= there.snapshot || after < 0 || after > MessagesRules.editWindowMs.toLong() || there.edits >= MessagesRules.maxEdits) return "Dropped"
                val new = when (old) {
                    is Body.Text -> old.copy(text = body.text)
                    is Body.Card -> old.copy(text = body.text)
                    is Body.Media -> old.copy(text = body.text)
                    is Body.File -> old.copy(text = body.text)
                    else -> return "Dropped"
                }
                there.edits++
                if (e.seq > there.lastEffect) {
                    there.before += old.messageText
                    there.body = new
                    there.lastEffect = e.seq
                    there.names = names(chat, e, body.text)
                }
            }
            is Body.EditCard -> {
                val card = (old as? Body.Card)?.card ?: return "Dropped"
                if (card.title != null || card.caption != null || card.author != null || !sameText(card.url, body.card.url) || after > MessagesRules.cardDataWindowMs.toLong()) return "Dropped"
                there.body = Body.Card(filled(card, body.card), old.text)
            }
            is Body.Unsend -> {
                if (after > MessagesRules.unsendAcceptWindowMs.toLong()) return "Dropped"
                erase(chat, key)
            }
            is Body.Reaction -> {
                if ((there.reactions[e.sender]?.seq ?: -1) >= e.seq) return "Dropped"
                there.reactions[e.sender] = Reaction(if (body.remove) null else body.emoji, e.seq)
            }
            else -> error("no effect")
        }
        return "Applied"
    }

    private fun filled(old: CardData, new: CardData) = CardData(old.url, new.title, new.caption, new.author, new.handle, new.image, new.video, new.durationMs, new.pages, old.mention)

    private fun erase(chat: Chat, key: Key) {
        val old = chat.messages.getValue(key)
        chat.waiting.removeAll { it.first == key }
        chat.messages[key] = Message(old.seq, old.sentAt, Mark.Unsent, null, old.isClosed).also { it.snapshot = old.snapshot }
        for ((id, item) in outbox.toMap()) {
            if (item.chat != chat.id || item.target != key || item.kind == OutboxKind.Unsend) continue
            if (item.state == OutboxState.Sealed || item.state == OutboxState.Accepted) item.hasContent = false else outbox -= id
        }
    }

    fun close(id: ID16, sender: ID16, device: ID16, client: ID16, seq: Long, at: Long, isMessage: Boolean): Boolean {
        val chat = chats.getValue(id)
        val key = Key(sender, client)
        chat.worked = maxOf(chat.worked, seq)
        val failure = Failure(sender, device, client)
        val isShown = isMessage && sender != me && seq > chat.cleared && !chat.isDeleted && key !in chat.messages && key !in chat.gone &&
            ReplayKey(sender, device, client) !in replay && id to failure !in failures
        if (id to failure !in failures) failures[id to failure] = if (isShown) key else null
        if (!isShown) return false
        chat.messages[key] = Message(seq, at, Mark.Sent, null, isClosed = true)
        chat.last = maxOf(chat.last, seq)
        return true
    }

    // Deleting

    private fun remove(chat: Chat, which: (Map.Entry<Key, Message>) -> Boolean) {
        for (key in chat.messages.entries.filter(which).map { it.key }) {
            chat.messages -= key
            outbox.entries.removeAll { (id, item) -> item.chat == chat.id && (item.target == key || item.kind == OutboxKind.Message && key == Key(me, id)) }
            for ((where, shown) in failures.toMap()) if (where.first == chat.id && shown == key) failures[where] = null
        }
    }

    fun delete(id: ID16, key: Key) {
        val chat = chats.getValue(id)
        chat.gone[key] = maxOf(chat.gone[key] ?: 0, chat.messages[key]?.seq ?: 0)
        chat.waiting.removeAll { it.first == key }
        remove(chat) { it.key == key }
    }

    /** A new one after others of this chat. */
    private fun isNew(chat: Chat, delete: ID16?, through: Long): Boolean {
        val knewOne = chat.deletes.isNotEmpty()
        val isFirst = delete !in chat.deletes
        chat.deletes[delete] = maxOf(chat.deletes[delete] ?: through, through)
        return isFirst && delete != null && knewOne
    }

    private fun clearTo(chat: Chat, through: Long) {
        chat.cleared = maxOf(chat.cleared, through)
        chat.gone.values.removeAll { it in 1..through }
    }

    private fun clear(chat: Chat, through: Long, delete: ID16?) {
        val isNew = isNew(chat, delete, through)
        if (chat.cleared > through || chat.cleared == through && !isNew) return
        clearTo(chat, through)
        remove(chat) { (_, m) -> m.seq?.let { it <= through } == true }
        chat.waiting.removeAll { it.second.seq <= through }
        if (chat.last <= through && chat.messages.values.none { it.seq == null }) chat.isDeleted = true
        if (chat.isDeleted) chat.waiting.clear()
    }

    fun deleteChat(id: ID16, delete: ID16): Long {
        val chat = chats.getValue(id)
        val through = maxOf(chat.worked, chat.last, chat.messages.values.maxOfOrNull { it.seq ?: 0 } ?: 0)
        val _ = isNew(chat, delete, through)
        clearTo(chat, through)
        remove(chat) { true }
        chat.waiting.clear()
        outbox.values.removeAll { it.chat == id }
        chat.isDeleted = true
        return through
    }

    // The outbox

    fun send(id: ID16, client: ID16, body: Body, sentAt: Long) {
        val chat = chats.getValue(id)
        if (Key(me, client) in chat.messages || ReplayKey(me, phone, client) in replay || client in outbox) return
        chat.messages[Key(me, client)] = Message(null, sentAt, Mark.Queued, body).also { it.names = names(chat, me, body, emptyList(), body.messageText) }
        outbox[client] = Item(OutboxKind.Message, OutboxState.Ready, id, null)
    }

    fun sendEffect(id: ID16, client: ID16, kind: OutboxKind, target: Key) {
        val there = chats.getValue(id).messages[target] ?: return
        if (!there.isClosed && there.mark != Mark.Unsent) outbox[client] = Item(kind, OutboxState.Ready, id, target)
    }

    fun unsend(id: ID16, client: ID16, target: ID16) {
        val key = Key(me, target)
        val there = chats.getValue(id).messages[key] ?: return
        if (there.isClosed || there.mark == Mark.Unsent) return
        erase(chats.getValue(id), key)
        val item = outbox[target]
        if (item != null && item.kind == OutboxKind.Message && item.state == OutboxState.Ready) outbox -= target
        else outbox[client] = Item(OutboxKind.Unsend, OutboxState.Ready, id, key)
    }

    fun seal(client: ID16) { outbox[client]?.let { if (it.state == OutboxState.Ready) it.state = OutboxState.Sealed } }

    fun answer(client: ID16, answer: Answer) {
        val item = outbox[client] ?: return
        val chat = chats.getValue(item.chat)
        val row = chat.messages[Key(me, client)]
        fun placed(seq: Long) {
            outbox -= client
            chat.last = maxOf(chat.last, seq)
            if (seq <= chat.cleared) return delete(chat.id, Key(me, client))
            if (row == null) return
            if (row.seq == null) row.seq = seq
            if (row.mark != Mark.Unsent) row.mark = Mark.Sent
        }
        when (answer) {
            is Answer.Accepted -> when (item.kind) {
                OutboxKind.Message -> placed(answer.seq.toLong())
                OutboxKind.Edit, OutboxKind.Reaction -> item.state = OutboxState.Accepted
                else -> outbox -= client
            }
            is Answer.IdReused -> if (item.kind == OutboxKind.Message) placed(answer.seq.toLong()) else outbox -= client
            Answer.Reseal -> if (item.hasContent) item.state = OutboxState.Ready else outbox -= client
            Answer.Refused, Answer.Expired -> {
                if (item.kind != OutboxKind.Message || row == null || row.mark == Mark.Unsent) { outbox -= client; return }
                item.state = if (answer == Answer.Refused) OutboxState.Failed else OutboxState.Expired
                row.mark = Mark.Failed
            }
        }
    }

    fun retry(client: ID16, new: ID16) {
        val id = outbox[client]?.chat ?: return
        val chat = chats.getValue(id)
        val row = chat.messages[Key(me, client)] ?: return
        if (row.mark != Mark.Failed || Key(me, new) in chat.messages) return
        replay += ReplayKey(me, phone, client)
        chat.messages -= Key(me, client)
        chat.messages[Key(me, new)] = row.also { it.mark = Mark.Queued; it.seq = null }
        outbox -= client
        outbox[new] = Item(OutboxKind.Message, OutboxState.Ready, id, null)
        chat.waiting.replaceAll { (key, e) -> (if (key == Key(me, client)) Key(me, new) else key) to e }
    }
}
