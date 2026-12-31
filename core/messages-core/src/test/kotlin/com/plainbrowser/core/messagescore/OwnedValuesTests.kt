package com.plainbrowser.core.messagescore

import com.plainbrowser.core.messagescore.ConversationLedger.Incoming
import com.plainbrowser.core.messagescore.ConversationLedger.Message
import com.plainbrowser.core.messagescore.ConversationLedger.MessageKey
import com.plainbrowser.core.messagescore.ConversationLedger.MessageState
import com.plainbrowser.core.messagescore.ConversationLedger.Reaction
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** The iPhone's are structs: what one was made of may change afterwards, and what it hands out may be changed, and it stays as it was. */
class OwnedValuesTests {
    private val account = TestAccount(1)
    private val photo = AttachmentRef(id(5), Bytes32.zero, Bytes32.zero, 16u, AttachmentRef.MediaType.Jpeg, 1u, 1u, null, 1u, null)

    /** [make] from a list, then changes that list, and then each one that [given] hands out. */
    private fun <V, T : Any> owns(items: List<V>, make: (List<V>) -> T, given: (T) -> Collection<*>) {
        val name = make(items).javaClass.name
        val mine = items.toMutableList()
        val value = make(mine)
        mine.clear()
        assertEquals(items.size, given(value).size, name)
        assertThrows<UnsupportedOperationException>(name) { (given(value) as MutableCollection<*>).clear() }
        assertEquals(items.size, given(value).size, name)
    }

    @Test fun `a value owns the lists it was made of`() {
        val ids = listOf(id(1), id(2))
        owns(ids, { Body.Text("x", it) }, Body.Text::mentions)
        owns(ids, { Body.Text("x", it).copy(text = "y") }, Body.Text::mentions)
        owns(listOf(photo), { Body.Media(it, null) }, Body.Media::items)
        owns(listOf(photo), { Body.Media(it, null).copy(text = "y") }, Body.Media::items)
        owns(ids, { Body.Receipt(Body.ReceiptState.Read, it, null) }, Body.Receipt::targets)
        owns(ids, { Body.ResendRequest(it) }, Body.ResendRequest::targets)
        owns(listOf<Body>(Body.Text("x")), { Message(1u, 1u, MessageState.Sent, null, history = it) }, Message::history)
        owns(ids, { Message(1u, 1u, MessageState.Sent, null, reactions = Changing(it)) }, { it.reactions.keys })
        owns(listOf(MentionRange(id(1), 0, 1)), { OpenedEnvelope(plaintext(), Body.Text("x"), it, Notify.Normal) }, OpenedEnvelope::mentionRanges)
        owns(ids, { ListSuccession.Follows(it, emptyList(), false) }, ListSuccession.Follows::added)
        owns(ids, { ListSuccession.Follows(emptyList(), it, false) }, ListSuccession.Follows::removed)
        owns(ids, { ListOutcome.Accepted(it, emptyList()) }, ListOutcome.Accepted::added)
        owns(ids, { ListOutcome.Accepted(emptyList(), it) }, ListOutcome.Accepted::removed)
        owns(listOf(Member(id(1), MemberRole.Admin)), { MembershipState(ConversationKind.Group, 1u, Bytes32.zero, it) }, MembershipState::members)
        owns(listOf(account.head), { FetchedLists.Lists(it) }, FetchedLists.Lists::lists)
        owns(listOf(account.head), { TrustEvent.EarlierLists(it) }, TrustEvent.EarlierLists::lists)
        owns(listOf(JSONValue.Bool(true)), { JSONValue.Array(it) }, JSONValue.Array::items)
        owns(listOf(JSONValue.Member("a", JSONValue.Bool(true))), { JSONValue.Object(it) }, JSONValue.Object::members)
    }

    /** A map that goes empty with the list it stands on. */
    private class Changing(private val of: List<ID16>) : AbstractMap<ID16, Reaction>() {
        override val entries: Set<Map.Entry<ID16, Reaction>> get() = of.associateWith { Reaction("\uD83D\uDC4D", 1u) }.entries
    }

    private fun plaintext() = EnvelopePlaintext(
        EnvelopeHeader(EnvelopeClass.Message, Notify.Normal, id(1), 1u, Bytes32.zero, id(1), id(1), id(1), id(1), id(1), id(1), 1u, null, 0u, Bytes32.zero),
        ByteArray(0), ByteArray(0), ByteArray(0), 0,
    )

    @Test fun `a value owns the bytes it was made of`() {
        fun owns(make: (ByteArray) -> Any, size: Int = 64, given: (Any) -> ByteArray) {
            val mine = ByteArray(size) { 1 }
            val value = make(mine)
            mine.fill(2)
            given(value).fill(3)
            assertEquals(make(ByteArray(size) { 1 }), value, value.javaClass.name)
        }
        owns(::Blob) { (it as Blob).bytes }
        owns({ SealedEnvelope(Bytes32.zero, it) }) { (it as SealedEnvelope).ct }
        owns({ need(Bytes32.of(it)) }, size = 32) { (it as Bytes32).raw }
        owns({ SignedDeviceList(account.head.dl, it) }) { (it as SignedDeviceList).sig }
    }

    /**
     * What Kotlin writes for a data class keeps and hands out what it was given. So none has a list, a map or bytes, whoever adds one: such a
     * value is written as a class that copies, as [Body.Text] is.
     */
    @Test fun `no data class keeps a collection or bytes`() {
        val root = File(Body::class.java.protectionDomain.codeSource.location.toURI())
        val names = if (root.isDirectory) root.walk().map { it.relativeTo(root).path }.toList() else java.util.zip.ZipFile(root).use { zip -> zip.entries().toList().map { it.name } }
        val classes = names.filter { it.startsWith("com/plainbrowser/core/messagescore/") && it.endsWith(".class") }
            .map { Class.forName(it.removeSuffix(".class").replace('/', '.'), false, javaClass.classLoader) }
        expect(classes.size > 100)
        val keeping = classes.filter { c ->
            c.declaredMethods.any { m ->
                m.name.startsWith("component") && (Collection::class.java.isAssignableFrom(m.returnType) || Map::class.java.isAssignableFrom(m.returnType) || m.returnType.isArray)
            }
        }
        assertEquals(emptyList<String>(), keeping.map { it.simpleName })
    }

    /** Written by hand for these, so that one more part is easily forgotten. */
    @Test fun `two values are the same when all of their parts are`() {
        val (one, two) = listOf(id(1)) to listOf(id(2))
        val alike = listOf<() -> List<Any>>(
            { listOf(Body.Text("x", one), Body.Text("y", one), Body.Text("x", two), Body.Text("x")) },
            { listOf(Body.Media(listOf(photo), "x"), Body.Media(listOf(photo), null), Body.Media(listOf(photo, photo), "x")) },
            {
                val read = Body.ReceiptState.Read
                listOf(Body.Receipt(read, one, 1u), Body.Receipt(read, one, null), Body.Receipt(read, two, 1u), Body.Receipt(Body.ReceiptState.Delivered, one, 1u))
            },
            { listOf(Body.ResendRequest(one), Body.ResendRequest(two)) },
            {
                val m = Message(1u, 1u, MessageState.Sent, Body.Text("x"))
                val changed = listOf(
                    m.copy(seq = 2u), m.copy(state = MessageState.Failed), m.copy(content = null), m.copy(editCount = 1), m.copy(lastEffectSeq = 1u),
                    m.copy(history = listOf(Body.Text("w"))), m.copy(cardFilled = true), m.copy(reactions = mapOf(id(1) to Reaction(null, 1u))),
                )
                changed + listOf(m, Message(1u, 2u, MessageState.Sent, Body.Text("x")), Message(1u, 1u, MessageState.Sent, Body.Text("x"), isPlaceholder = true))
            },
        )
        for (make in alike) {
            val (values, again) = make() to make()
            for ((i, a) in values.withIndex()) for ((j, b) in again.withIndex()) assertEquals(i == j, a == b, "$a $i $j")
            assertEquals(values.map { it.hashCode() }, again.map { it.hashCode() })
        }
    }

    /** What waits is handed out and kept by copies of a ledger: also what is left after another phone deleted a part. */
    @Test fun `what waits in a ledger cannot be changed from outside`() {
        val l = ConversationLedger(id(1), id(0x11), Bodies(IPhoneEmoji, JvmCharacters))
        val target = Identifiers.clientID(1_796_342_400_000uL, 9, 9u)
        fun from(sender: ID16, n: Int, body: Body) = Incoming(sender, id(0x21), Identifiers.clientID(1_796_342_400_000uL, n, n.toULong()), n.toULong(), 1_796_342_400_000uL, body)
        for (n in 1..3) l.ingest(from(id(2), n, Body.EditText(target, "$n")))
        val key = MessageKey(id(2), target)
        fun waits(size: Int) {
            val held = l.copy()
            assertThrows<UnsupportedOperationException> { (l.parked.getValue(key) as MutableList<*>).removeAt(0) }
            assertEquals(size, l.parked.getValue(key).size)
            assertEquals(held, l)
        }
        waits(3)
        l.ingest(from(id(1), 4, Body.Sync(Body.SyncOp.DeleteConversation(id(9), 1u, null))))
        waits(2)
    }
}
