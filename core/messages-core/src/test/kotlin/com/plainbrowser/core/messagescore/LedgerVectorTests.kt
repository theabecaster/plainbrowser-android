package com.plainbrowser.core.messagescore

import com.plainbrowser.core.messagescore.ConversationLedger.Answer
import com.plainbrowser.core.messagescore.ConversationLedger.Incoming
import com.plainbrowser.core.messagescore.ConversationLedger.MessageKey
import com.plainbrowser.core.messagescore.ConversationLedger.OutboxKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** `ledger.json`: scripts for one conversation on one phone, the outcome of every step, and all that is left after the last. */
class LedgerVectorTests {
    private val bodies = Bodies(IPhoneEmoji, JvmCharacters)

    private class Names(file: Row) {
        val people = ids(file, "people")
        val devices = ids(file, "devices")
        fun ids(row: Row, name: String): Map<String, ID16> = row.row(name).run { names().toSet().associateWith { uuid(text(it)) } }
    }

    @Test fun `each recorded script of the ledger`() = vectors("ledger.json") { file ->
        val names = Names(file)
        val me = names.people.getValue(file.text("own_account"))
        val phone = names.devices.getValue(file.text("own_device"))
        assertEquals(40, file.rows("scripts").size)
        file.each("scripts") { script ->
            val ids = names.ids(script, "ids")
            val name = script.text("name")
            val ledger = ConversationLedger(me, phone, bodies)
            script.each("steps") { step ->
                val said = play(ledger, step, names, ids)
                if (step.has("is")) assertEquals(step.text("is"), said, "$name: $step") else assertEquals(null, said, "$name: $step")
            }
            compare(script.row("end"), ledger, names, ids, name)
        }
    }

    /** What the call says, null when it says nothing. */
    private fun play(ledger: ConversationLedger, step: Row, names: Names, ids: Map<String, ID16>): String? {
        fun id(member: String) = ids.getValue(step.text(member))
        fun person(member: String) = names.people.getValue(step.text(member))
        fun device() = names.devices.getValue(step.text("device"))
        fun body() = bodies.read(step.text("body").toByteArray())
        when (val what = step.text("do")) {
            "take" -> return ledger.ingest(Incoming(person("from"), device(), id("message"), step.number("seq"), step.number("sent_at"), body())).name.lowercase()
            "take one that does not open" -> {
                val shows = ledger.ingestUndecryptable(person("from"), device(), id("message"), step.number("seq"), step.number("now"))
                return if (shows) "a placeholder" else "nothing shown"
            }
            "send" -> ledger.send(id("message"), body(), step.number("sent_at"))
            "send an effect" -> ledger.sendEffect(id("message"), OutboxKind.valueOf(step.text("kind").replaceFirstChar(Char::uppercase)), MessageKey(person("author"), id("on")))
            "unsend" -> ledger.sendUnsend(id("message"), id("on"))
            "seal" -> ledger.markSealed(id("message"))
            "answer" -> {
                val seq = step.numberOrNull("seq")
                ledger.answer(id("message"), when (val answer = step.text("answer")) {
                    "accepted" -> Answer.Accepted(need(seq))
                    "id reused" -> Answer.IdReused(need(seq))
                    "refused" -> Answer.Refused
                    "expired" -> Answer.Expired
                    "reseal" -> Answer.Reseal
                    else -> error("no such answer: $answer")
                })
            }
            "retry" -> ledger.retry(id("message"), id("as"))
            "delete" -> ledger.deleteMessage(MessageKey(person("author"), id("message")))
            "delete the conversation" -> return ledger.deleteConversation().toString()
            else -> error("no such step: $what")
        }
        return null
    }

    private fun compare(end: Row, ledger: ConversationLedger, names: Names, ids: Map<String, ID16>, script: String) {
        val all = (ids + names.people + names.devices).entries.associate { it.value to it.key }
        fun name(id: ID16) = all.getValue(id)
        fun key(k: MessageKey) = "${name(k.author)} ${name(k.clientID)}"
        fun check(member: String, held: Collection<String>) = assertEquals(end.texts(member).sorted(), held.sorted(), "$script: $member")
        assertEquals(end.number("cleared_seq") to end.number("processed_seq"), ledger.clearedSeq to ledger.processedSeq, script)
        val messages = ledger.messages.entries.associate { key(it.key) to it.value }.toMutableMap()
        for (row in end.rows("messages")) {
            val m = need(messages.remove(row.text("message")))
            val where = "$script: $row"
            assertEquals(listOf(row.numberOrNull("seq"), row.number("sent_at"), row.number("last_effect_seq")), listOf(m.seq, m.sentAt, m.lastEffectSeq), where)
            assertEquals(row.text("state"), m.state.name.lowercase(), where)
            assertEquals(listOf(row.on("placeholder"), row.on("card_filled"), row.int("edits")), listOf(m.isPlaceholder, m.cardFilled, m.editCount), where)
            assertEquals(row.textOrNull("is"), words(m.content), where)
            assertEquals(row.texts("before"), m.history.map(::words), where)
            assertEquals(row.texts("reactions").sorted(), m.reactions.map { (who, r) -> "${name(who)} ${r.emoji ?: "-"} ${r.seq}" }.sorted(), where)
            row.done()
        }
        assertEquals(emptySet<String>(), messages.keys, "$script: messages that the iPhone has not")
        check("replay", ledger.replay.map { "${name(it.senderAccount)} ${name(it.senderDevice)} ${name(it.clientID)}" })
        check("failures", ledger.failures.map { (k, has) -> "${name(k.sender)} ${name(k.senderDevice)} ${name(k.clientID)}: ${if (has) "a placeholder" else "none"}" })
        check("parked", ledger.parked.map { (k, waiting) -> "${key(k)}: " + waiting.joinToString(", ") { "${name(it.clientID)} ${it.seq}" } })
        check("outbox", ledger.outbox.map { (id, item) ->
            "${name(id)}: ${item.kind.name.lowercase()} ${item.state.name.lowercase()}" + item.target?.let { " on ${key(it)}" }.orEmpty() + if (item.hasContent) "" else ", emptied"
        })
        end.done()
    }

    private fun words(body: Body?): String? = when (body) {
        is Body.Text -> body.text
        is Body.Card -> "${body.card.url} | ${body.card.title ?: "-"} | ${body.text ?: "-"}"
        is Body.Media -> "${body.items.size} items | ${body.text ?: "-"}"
        is Body.File -> "${body.file.name} | ${body.text ?: "-"}"
        is Body.Unknown -> "unknown ${body.t}"
        else -> null
    }
}
