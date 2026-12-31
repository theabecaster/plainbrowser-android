package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesWaitingPause
import com.plainbrowser.core.http.AnswerHead
import com.plainbrowser.core.http.ApiAnswer
import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.messagescore.AcceptMark
import com.plainbrowser.core.messagescore.AcceptStatement
import com.plainbrowser.core.messagescore.AccountKey
import com.plainbrowser.core.messagescore.Base64URL
import com.plainbrowser.core.messagescore.Bodies
import com.plainbrowser.core.messagescore.Bytes32
import com.plainbrowser.core.messagescore.Commit
import com.plainbrowser.core.messagescore.CommitOp
import com.plainbrowser.core.messagescore.ConversationKind
import com.plainbrowser.core.messagescore.Crypto
import com.plainbrowser.core.messagescore.DeviceKey
import com.plainbrowser.core.messagescore.DeviceList
import com.plainbrowser.core.messagescore.DeviceListBuilder
import com.plainbrowser.core.messagescore.Envelope
import com.plainbrowser.core.messagescore.EnvelopeClass
import com.plainbrowser.core.messagescore.EnvelopeHeader
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.IPhoneEmoji
import com.plainbrowser.core.messagescore.Identifiers
import com.plainbrowser.core.messagescore.JvmCharacters
import com.plainbrowser.core.messagescore.Member
import com.plainbrowser.core.messagescore.MemberRole
import com.plainbrowser.core.messagescore.MessagesRefusal
import com.plainbrowser.core.messagescore.Notify
import com.plainbrowser.core.messagescore.OwnIdentity
import com.plainbrowser.core.messagescore.PrekeyPrivate
import com.plainbrowser.core.messagescore.QueueRow
import com.plainbrowser.core.messagescore.ReplyTarget
import com.plainbrowser.core.messagescore.SignedAccept
import com.plainbrowser.core.messagescore.SignedCommit
import com.plainbrowser.core.messagescore.SignedDeviceList
import com.plainbrowser.core.messagescore.StreamEvent
import com.plainbrowser.core.messagescore.StrictJSON
import com.plainbrowser.core.messagescore.TrustEvent
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.arguments
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue

/** A phone, people who sign what they say, and a server that says of them what a case wants. */
internal abstract class RowsCase {
    protected val zeros = checkNotNull(Bytes32.of(ByteArray(32)))
    protected fun data(bytes: ByteArray) = "\"${Base64URL.encode(bytes)}\""

    /** An account that signs its own lists and commits. */
    protected class Friend(val id: ID16) {
        var key = AccountKey()
        val devices = HashMap<ID16, DeviceKey>()
        val lists = ArrayList<SignedDeviceList>()
        val head get() = lists.last()
        private var made = 0uL

        init { val _ = add(DeviceListBuilder.first(id, key.publicKey, new(), nowMs = 1u)) }

        fun new() = ID16(id.uuidString.hashCode().toULong(), ++made).let { device -> DeviceListBuilder.NewDevice(device, DeviceKey().also { devices[device] = it }.publicKey) }
        private fun add(list: DeviceList) = SignedDeviceList.signing(list, key).also { lists += it }
        fun publish(adding: Int = 0, removing: Set<ID16> = emptySet()) = add(DeviceListBuilder.next(head, List(adding) { new() }, removing, nowMs = 2u))
        fun replaceKey(): SignedDeviceList {
            val next = AccountKey()
            val list = DeviceListBuilder.replacement(head, next.publicKey, new(), nowMs = 3u)
            key = next
            return add(list)
        }
        val newest get() = head.list.devices.last().deviceID
    }

    /** A chat as its members sign it, with the places that the server gives. */
    protected inner class Chat(val id: ID16, val kind: ConversationKind = ConversationKind.Group) {
        val commits = ArrayList<Pair<Int, SignedCommit>>()
        var muted: Long? = null
        val states = HashMap<ID16, String>()
        val proofs = HashMap<ID16, SignedAccept>()
        /** Members that the server does not name. */
        val unnamed = HashSet<ID16>()

        fun add(seq: Int, by: Friend, op: CommitOp, targets: List<ID16>, members: List<Member>, device: ID16 = by.newest, keep: Boolean = true): SignedCommit {
            val last = commits.lastOrNull()?.second?.takeIf { op != CommitOp.Create }
            val commit = Commit.of(id, kind, last?.commit?.newVersion ?: 0u, last?.commitHash ?: zeros, op, by.id, device, 5u, targets, members)
            return SignedCommit.signing(commit, by.devices.getValue(device)).also { if (keep) commits += seq to it }
        }

        fun create(seq: Int, by: Friend, vararg others: Friend) =
            add(seq, by, CommitOp.Create, emptyList(), (listOf(by) + others).map { Member(it.id, if (it === by || kind == ConversationKind.Dm) MemberRole.Admin else MemberRole.Member) })
        val now get() = commits.last().second.commit.members
        fun invite(seq: Int, by: Friend, who: Friend, device: ID16 = by.newest, keep: Boolean = true) =
            add(seq, by, CommitOp.Add, listOf(who.id), now + Member(who.id, MemberRole.Member), device, keep)
        fun remove(seq: Int, by: Friend, who: Friend, device: ID16 = by.newest) = add(seq, by, CommitOp.Remove, listOf(who.id), now.filter { it.account != who.id }, device)
    }

    protected inner class World(private var messages: MessagesStore, val me: Friend, val folder: File) : AccountCalls, QueueListener {
        var db = AccountStore(messages)
            private set
        val ana = Friend(account(2))
        val ben = Friend(account(3))
        val people = arrayListOf(me, ana, ben)
        val chats = ArrayList<Chat>()
        val gone = HashSet<ID16>()
        val asked = CopyOnWriteArrayList<String>()
        val news = CopyOnWriteArrayList<RowNews>()
        /** Versions of commits before which the server's answers end. */
        val hidden = HashSet<ULong>()
        /** The server also shows a group to whoever was a member, as of the commit that took them out. */
        var showsToFormer = false
        /** It names this one too then, who is still in the group. */
        var alsoNames: Friend? = null
        /** Instead of an answer: a word that is part of the path, or after "=" the whole path, and what is thrown. */
        val fails = HashMap<String, () -> ServerError>()
        /** Which of the questions that would fail does. */
        var cutAt: (() -> Boolean)? = null
        /** What becomes of the rows, lists or commits of an answer on their way, by the same names. */
        val cuts = HashMap<String, (List<String>) -> List<String>>()
        /** The same for the whole answer. */
        val turns = HashMap<String, (String) -> String>()
        var acked = 0
        var clock = 1_796_342_400_000L
        var proofFrom = Long.MAX_VALUE
        val mark by lazy { AcceptMark(folder.resolve("accept-proof-required"), proofFrom) { clock } }
        val sent = ArrayList<String>()
        private val phone = me.newest
        val own = OwnIdentity(me.id, phone, "me")
        var last = 0
        val prekey = PrekeyPrivate()
        /** Whoever opens the envelopes instead of [prekey] alone. */
        var opens: EnvelopeOpener? = null
        /** As in the app. [Duration.ZERO], where a case says why: what waits is tried with each reading. */
        var pause = FixedChoices.messagesWaitingPause
        /** Before each question and with its answer, and in each transaction of the drain: a case may let something else happen there. */
        var point: () -> Unit = {}
        /** In each transaction of the drain, before anything of it is done: what it throws ends that transaction. */
        var breaks: () -> Unit = {}
        /** In each transaction of the drain, when all of it is done: what it throws undoes it, as a commit that fails does. */
        var undoes: (Database) -> Unit = {}
        /** The same work, and what it lets go on, with [undoes]. */
        fun RowWork.watched(): RowWork = let { work ->
            object : RowWork {
                private fun <T> watch(batch: QueueBatch, does: () -> T): T {
                    val before = batch.next.size
                    val said = does()
                    for (i in before until batch.next.size) batch.next[i] = batch.next[i].watched()
                    if (said !is Errand) undoes(batch.db)
                    return said
                }
                override fun store(batch: QueueBatch) = watch(batch) { work.store(batch) }
                override fun refused(batch: QueueBatch) = watch(batch) { work.refused(batch) }
                override fun dropped(batch: QueueBatch) = watch(batch) { work.dropped(batch) }
                override fun ended(how: WorkEnd) = work.ended(how)
            }
        }
        /** Keys that cannot be read now. */
        var isLocked = false
        lateinit var works: ServerRows
        private fun receiver(): QueueDrain {
            val opener = EnvelopeOpener { row ->
                if (isLocked) throw KeyNotReadable()
                try { Envelope.open(row.sealed(), prekey, me.id, phone) } catch (_: MessagesRefusal) { null }
            }
            works = ServerRows(own, bodies, mark, opens ?: opener, pause) { news += it }
            val watched = works.let { rows ->
                object : RowWorks {
                    override suspend fun of(row: QueueRow) = rows.of(row).watched()
                    override fun atStart() = rows.atStart()?.watched()
                    override fun atHead(isAll: Boolean) = rows.atHead(isAll).watched()
                }
            }
            return QueueDrain(db, watched, this) { point(); breaks(); clock }
        }
        private var current: QueueDrain? = null
        val drain get() = current ?: receiver().also { current = it }
        /** The server's queue has the numbers from 1 again, and says so. */
        suspend fun queueBeginsAnew() {
            sent.clear(); last = 0
            assertEquals(Drained.Failed(null), read())
            assertEquals(0uL, drain.cursor())
        }
        /** Another device takes the store over, and has a queue of its own. Who it is changes nothing here. */
        suspend fun signsInAgain() {
            sent.clear(); last = 0
            db.write(Write.WIPING) { enroll(it, newDevice(me.id, ByteArray(32)), clock) {} }
            starts()
        }
        /** Whether [words] stand anywhere in the files of the store, also where nothing points to them any more. */
        fun isInAFile(words: String) = folder.walk().filter(File::isFile).any { words in it.readText(Charsets.ISO_8859_1) }
        /** The process begins anew. */
        fun starts() { current = null }
        private var said = 0

        suspend fun close() = messages.close()
        /** The same, and the store is opened again. */
        suspend fun beginsAgain() {
            close()
            messages = MessagesStore.open(folder)
            db = AccountStore(messages)
            starts()
        }

        private fun <T> HashMap<String, T>.of(path: String) = entries.firstOrNull { (key, _) -> if (key.startsWith("=")) path.substringBefore('?') == "/v1/${key.drop(1)}" else key in path }?.value

        override suspend fun ask(limit: Int, call: (token: String) -> ApiCall): ApiAnswer {
            val question = call("token")
            val path = question.path
            asked += path.substringAfter("/v1/")
            point(); yield()
            fails.of(path)?.takeIf { cutAt?.invoke() ?: true }?.let { throw it() }
            fun List<String>.sent() = (cuts.of(path)?.invoke(this) ?: this).joinToString(",")
            fun number(name: String, without: String = "0") = path.substringAfter("$name=", without).substringBefore('&').toULong()
            val parts = path.substringBefore('?').split('/')
            val body = when {
                question.method == "POST" -> { acked = question.body!!.decodeToString().filter(Char::isDigit).toInt(); """{"acked_through":$acked}""" }
                parts[2] == "queue" -> number("after").let { after -> """{"rows":[${sent.drop(after.toInt()).sent()}],"head":$last,"expired_through":0,"retired_prekeys":[]}""" }
                parts.last() == "devices" -> people.first { it.id.uuidString == parts[3] }.let { """{"account_id":"${it.id.uuidString}","handle":"h","deleted":${it.id in gone},"list":${wire(it.head)},"devices":[]}""" }
                parts.last() == "history" -> people.first { it.id.uuidString == parts[3] }.let { who -> """{"lists":[${who.lists.filter { it.list.version > number("after") }.map(::wire).sent()}]}""" }
                parts.last() == "commits" -> chats.first { it.id.uuidString == parts[3] }.let { chat ->
                    // The server has one commit for each version, so of a chat of two the last first one.
                    val all = if (chat.kind == ConversationKind.Dm) chat.commits.takeLast(1) else chat.commits
                    val some = all.filter { (_, c) -> c.commit.newVersion > number("after") && c.commit.newVersion <= number("through", "${ULong.MAX_VALUE}") }.takeWhile { (_, c) -> c.commit.newVersion !in hidden }.take(number("limit").toInt())
                    """{"membership_version":${chat.commits.last().second.commit.newVersion},"commits":[${some.map { (seq, c) -> """{"seq":$seq,"commit":${data(c.c)},"sig":${data(c.sig)}}""" }.sent()}]}"""
                }
                else -> chats.first { it.id.uuidString == parts[3] }.let { chat ->
                    if (chat.now.none { it.account == me.id }) {
                        val out = chat.commits.lastOrNull { (_, c) -> c.commit.actorAccount == me.id && c.commit.op == CommitOp.Leave || c.commit.op == CommitOp.Remove && me.id in c.commit.targets }
                        if (!showsToFormer || out == null) throw refusal(404, "not_found")()
                        return@let """{"id":"${chat.id.uuidString}","kind":"group","membership_version":${out.second.commit.newVersion},"last_seq":${out.first},"members":[{"account_id":"${me.id.uuidString}","role":"member","state":"request"}${alsoNames?.let { """,{"account_id":"${it.id.uuidString}","role":"member","state":"accepted"}""" }.orEmpty()}],"muted_until":null,"generation":null}"""
                    }
                    val members = chat.now.filter { it.account !in chat.unnamed }.joinToString(",") { m ->
                        """{"account_id":"${m.account.uuidString}","role":"member","state":"${chat.states[m.account] ?: "accepted"}","proof":${chat.proofs[m.account]?.let(::wire)}}"""
                    }
                    """{"id":"${chat.id.uuidString}","kind":"${if (chat.kind == ConversationKind.Dm) "dm" else "group"}","membership_version":${chat.commits.last().second.commit.newVersion},"last_seq":0,"members":[$members],"muted_until":${chat.muted}}"""
                }
            }
            point(); yield()
            return ApiAnswer(AnswerHead(200) { null }, (turns.of(path)?.invoke(body) ?: body).toByteArray())
        }

        fun wire(list: SignedDeviceList) = """{"dl":${data(list.dl)},"sig":${data(list.sig)}}"""
        fun wire(accept: SignedAccept) = """{"ap":${data(accept.ap)},"sig":${data(accept.sig)}}"""

        /** Puts a row at the next place of the queue and says which that is. */
        fun put(members: String): Int = (++last).also { sent += """{"q":$it,"at":5,$members}""" }
        fun put(list: SignedDeviceList) = put(""""kind":"device_list","account_id":"${list.list.accountID.uuidString}","list":${wire(list)}""")
        fun put(chat: Chat, commit: SignedCommit, seq: Int = chat.commits.first { it.second === commit }.first) =
            put(""""kind":"commit","seq":$seq,"conversation_id":"${chat.id.uuidString}","commit":${data(commit.c)},"sig":${data(commit.sig)}""")
        /** The name of a message that is made now. */
        fun name() = Identifiers.clientID(clock.toULong(), ++said, 1u)

        /** [by] seals [body] for this phone, as of the commit [at]. Its row comes [late] ms after it was written. [says] changes what the row says beside the envelope. */
        fun says(
            chat: Chat, by: Friend, body: ByteArray, seq: Int, client: ID16 = name(), kind: EnvelopeClass = EnvelopeClass.Message, notify: Notify = Notify.Normal, device: ID16 = by.newest,
            at: SignedCommit = chat.commits.last().second, reply: ReplyTarget? = null, retracts: Int? = null, late: Int = 9, key: PrekeyPrivate = prekey, version: ULong = at.commit.newVersion, says: (String) -> String = { it },
        ): ID16 {
            val header = EnvelopeHeader(
                kind, notify, chat.id, version, at.commitHash, by.id, device, me.id, phone, key.prekeyID, client,
                checkNotNull(Identifiers.clientIDTimestamp(client)), reply, body.size.toUInt(), Crypto.sha256(body),
            )
            val sealed = Envelope.seal(header, body, by.devices.getValue(device), key.publicKey)
            val row = """"kind":"envelope","seq":$seq,"conversation_id":"${chat.id.uuidString}","sender_account":"${by.id.uuidString}","sender_device":"${device.uuidString}",""" +
                """"client_id":"${client.uuidString}","class":"${kind.wireName}","notify":"${notify.wireName}","retract_seq":$retracts,""" +
                """"prekey_id":${data(prekey.prekeyID.bytes)},"enc":${data(sealed.enc.raw)},"ct":${data(sealed.ct)}"""
            sent += """{"q":${++last},"at":${header.senderTs.toLong() + late},${says(row)}}"""
            return client
        }
        fun state(chat: Chat, state: String, generation: Int? = null, muted: Long? = null) =
            put(""""kind":"conversation_state","conversation_id":"${chat.id.uuidString}","state":"$state","generation":$generation,"muted_until":$muted""")
        fun accepted(chat: Chat, by: Friend, proof: SignedAccept? = null) =
            put(""""kind":"request_accepted","conversation_id":"${chat.id.uuidString}","account_id":"${by.id.uuidString}","proof":${proof?.let(::wire)}""")
        fun accept(chat: Chat, by: Friend, device: ID16 = by.newest, asked: Friend = me) =
            SignedAccept.signing(AcceptStatement(chat.id, chat.commits.first().second.commitHash, asked.id, by.id, device, 10u), by.devices.getValue(device))

        /** The newest row, from the stream. */
        suspend fun hears() = assertTrue(drain.take(this, QueueRow.read(StrictJSON.parseWire(sent.last().toByteArray()))))
        suspend fun read(): Drained { asked.clear(); return drain.drain(this) }
        /** All rows are taken. */
        suspend fun reads() { assertEquals(Drained.Whole, read()); assertEquals(last.toULong(), drain.cursor()) }

        /** The same after the pause, when all that waits has its turn again. Nothing came for it: only the server may answer otherwise. */
        suspend fun readsLater() { clock += pause.inWholeMilliseconds; reads() }

        fun group(n: Int = 50) = Chat(account(n)).also { chats += it }
        fun two(peer: Friend) = Chat(Identifiers.dmConversationID(me.id, peer.id), ConversationKind.Dm).also { chats += it }
        suspend fun pins(who: Friend) = db.read { StorePins(it, me.id, clock).pin(who.id) }
        suspend fun members(chat: Chat) = db.read { db ->
            db.texts("SELECT p.account_id FROM member m JOIN contact p ON p.id = m.contact_id JOIN conversation c ON c.id = m.conversation_id WHERE c.server_id = '${chat.id.uuidString}' AND m.left_version IS NULL")
                .map { name -> people.first { it.id.uuidString == name } }.toSet()
        }
        suspend fun number(column: String, chat: Chat) = db.read { it.long("SELECT $column FROM conversation WHERE server_id = '${chat.id.uuidString}'") }
        /** What a person says of a key. */
        suspend fun says(who: Friend, event: TrustEvent) = db.write { StorePins(it, me.id, clock).decide(who.id, event) }
        suspend fun checks(who: Friend) { val _ = says(who, TrustEvent.Code(who.key.publicKey, null, null)) }
        suspend fun accepts(who: Friend) { val _ = says(who, TrustEvent.Accept(who.head.listHash)) }
        /** The same, and what waited for it goes on, as in the app. */
        suspend fun acceptsAll(who: Friend) { accepts(who); drain.goOn(this, works.afterAccept(who.id).watched()) }
        /** As if no list of theirs had ever come. */
        suspend fun forgets(who: Friend) {
            for (table in listOf("contact_list", "contact_device")) write("DELETE FROM $table WHERE contact_id = (SELECT id FROM contact WHERE account_id = ?)", who.id.uuidString)
            write("UPDATE contact SET trust_record = NULL, candidate_list = NULL, key_state = 0 WHERE account_id = ?", who.id.uuidString)
        }
        /** The lines of a changed key: whose, and whether they wait. */
        suspend fun lines(chat: Chat) = db.read { db ->
            db.fetchAll("SELECT p.account_id, k.accepted_at IS NULL FROM key_notice k JOIN contact p ON p.id = k.contact_id JOIN conversation c ON c.id = k.conversation_id WHERE c.server_id = ? ORDER BY k.id", arguments(chat.id.uuidString)) {
                it.text(0) to (it.long(1) == 1L)
            }
        }
        suspend fun count(table: String) = db.read { it.long("SELECT count(*) FROM $table") }
        suspend fun write(sql: String, vararg values: Any?) = db.write { it.execute(sql, arguments(*values)) }
        suspend fun message(chat: Chat, by: Friend, seq: Int, kind: Int = 0) = write(
            "INSERT INTO message (conversation_id, author_id, client_id, seq, sort_key, membership_version, sent_at, kind, state, body) SELECT c.id, p.id, ?, ?, ?, 1, 5, ?, 1, 'words' FROM conversation c, contact p WHERE c.server_id = ? AND p.account_id = ?",
            byteArrayOf(seq.toByte()), seq.toLong(), seq.toLong(), kind.toLong(), chat.id.uuidString, by.id.uuidString,
        )

        override suspend fun missed() {}
        override suspend fun told(event: StreamEvent) {}
        override suspend fun connected(isAgain: Boolean) {}
    }

    protected val bodies = Bodies(IPhoneEmoji, JvmCharacters)
    /** A commit that nobody can read. */
    protected val noCommit = noCommitAt(2)
    /** The same, at the place [seq]. */
    protected fun noCommitAt(seq: Int) = """{"seq":$seq,"commit":"AAAA","sig":"AAAA"}"""
    /** The commits of an answer, and nobody can read the one at [n]. */
    protected fun List<String>.unread(n: Int) = mapIndexed { i, one -> if (i == n) noCommitAt(one.substringAfter("\"seq\":").substringBefore(',').toInt()) else one }
    protected val noNetwork = { ServerError.NoAnswer() }
    /** The server's own word that there is no such thing. */
    protected val isNone = refusal(404, "not_found")
    /** From something between this phone and the server, which knows nothing of what was asked. */
    protected fun page(status: Int) = { ServerError.of(ApiAnswer(AnswerHead(status) { null }, "<html>".toByteArray())) }
    protected fun refusal(status: Int, code: String = "no") = { ServerError.of(ApiAnswer(AnswerHead(status) { null }, """{"error":"$code","message":"m"}""".toByteArray())) }

    protected fun world(body: suspend World.() -> Unit) = withStoreFolder { folder ->
        val messages = MessagesStore.open(folder)
        try {
            val me = Friend(account(1))
            messages.write { enroll(it, newDevice(me.id, ByteArray(32)), 0) {}; val _ = StorePins(it, me.id, 0).decide(me.id, TrustEvent.Enrolled(me.head)) }
            World(messages, me, folder).apply { try { body() } finally { close() } }
        } finally { messages.close() }
    }
}
