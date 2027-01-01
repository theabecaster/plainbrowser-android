package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.KeyReach
import com.plainbrowser.core.browsercore.diskWatch
import com.plainbrowser.core.messagescore.AccountData
import com.plainbrowser.core.messagescore.AccountKey
import com.plainbrowser.core.messagescore.AccountOpened
import com.plainbrowser.core.messagescore.Base64URL
import com.plainbrowser.core.messagescore.Blob
import com.plainbrowser.core.messagescore.EndReason
import com.plainbrowser.core.messagescore.HistoryRecord
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.OwedNote
import com.plainbrowser.core.messagescore.ProofWord
import com.plainbrowser.core.messagescore.ResetProofs
import com.plainbrowser.core.messagescore.Secret
import com.plainbrowser.core.messagescore.SignOutConfirmation
import com.plainbrowser.core.messagescore.StatusReply
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.storage.KeyLosses
import com.plainbrowser.core.storage.NoteFiles
import com.plainbrowser.core.storage.SealedSecrets
import com.plainbrowser.core.storage.StandInKeys
import com.plainbrowser.engine.messages.FolderFacts.Session
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.jupiter.api.Assertions.assertNotNull

internal fun watchDisk(watch: ((String, File) -> Unit)?) { diskWatch = watch?.let { { step, file -> it(step.name, file) } } }

/** Whoever an account belongs to in a test, and everything of it that nobody else may ever read. */
internal class Person(val name: String, number: Int) {
    val id = ID16(0xACCAuL + number.toULong(), ID16.random().lo)

    /** The account's own, which a scan brings to each phone. */
    val key = AccountKey()

    /** The id of a new record of this person's history. A store takes no other one. */
    fun record(): ID16 {
        val message = ID16.random()
        return AccountData(key, id).use { it.snapshotRecordID(id, id, message) }.also { messages[it] = message }
    }
    private val messages = HashMap<ID16, ID16>()
    private val words = HashMap<ID16, String>()
    fun record(id: ID16, text: String): HistoryRecord =
        HistoryRecord.Snapshot(this.id, 1u, 1u, this.id, messages.getValue(id), Blob(text.encodeToByteArray())).also { words[id] = text }

    /** Whether this person's other devices read in [blob] what was written under [id]. */
    fun reads(id: ID16, blob: ByteArray): Boolean = AccountData(key, this.id).use { data ->
        ((data.openRecord(id, blob) as? AccountOpened.Read)?.value as? HistoryRecord.Snapshot)?.json?.bytes?.decodeToString().let { it != null && it == words[id] }
    }
    init { all[id] = this }

    val signedIn = NewSession(id, 7u, 1u, "email", name)
    private var made = 0

    /** Every text of this person that a phone has had. */
    val texts = ArrayList<String>()
    fun text(what: String) = "$name's $what ${++made}".also { texts += it }
    override fun toString() = name

    companion object {
        private val all = ConcurrentHashMap<ID16, Person>()
        fun of(account: ID16) = all.getValue(account)
    }
}

/** The server: it outlives every death of a phone. */
internal class LifeServer : EndedSessions {
    /** [isHeld]: the phone has had its token on its disk, and from then on it has to end it. One that a death takes before that nobody can end, and it ends by itself. */
    data class Known(val person: Person, var hasDevice: Boolean = true, var isOver: Boolean = false, var why: EndReason? = null, var isHeld: Boolean = false, var word: ProofWord = ProofWord.No)

    fun copy() = LifeServer().also { other ->
        other.sent += sent
        other.refusals += refusals
        for ((token, known) in sessions) other.sessions[token] = known.copy()
        other.deleted += deleted
        other.banned += banned
        for ((id, all) in records) other.records[id] = HashMap(all)
        for ((id, all) in forgotten) other.forgotten[id] = HashSet(all)
        for ((id, all) in rests) other.rests[id] = ArrayList(all)
        for ((id, all) in requests) other.requests[id] = HashSet(all)
        other.isMixed = isMixed
        other.isSealed = isSealed
        other.unread += unread
        other.confirmed += confirmed
    }

    /** The phone has the real store, so what comes up is sealed, and [unread] are those records that the account's key does not open. */
    var isSealed = false
    val unread = HashSet<ID16>()

    /** Every deletion that was sent, whether or not the server heard of it, and those of them that got a no. */
    val sent = LinkedHashMap<ID16, Person>()
    val refusals = HashSet<ID16>()

    /** While one request had no answer, the same person's deletion was sent as another one. */
    var isSentAnew = false

    /** By the text of the token. */
    val sessions = LinkedHashMap<String, Known>()
    val deleted = LinkedHashSet<Person>()
    val banned = HashSet<Person>()

    /** Those of [deleted] of whom the phone has heard, by a deletion of its own or because the session that was on had ended. */
    val told = HashSet<Person>()
    val asked = ArrayList<String>()

    /** What each account's history holds, and what was forgotten in it. */
    val records = HashMap<ID16, MutableMap<ID16, String>>()
    val forgotten = HashMap<ID16, MutableSet<ID16>>()
    val rests = HashMap<ID16, MutableList<String>>()

    /** Something came with the token of another account. */
    var isMixed = false
    /** Those that were not refused. */
    val requests = HashMap<ID16, MutableSet<ID16>>()

    var isSilent = false

    /** The sign-outs, by the text of the token, of which the phone has heard that they are done. */
    val confirmed = HashSet<String>()

    /** Those of which the phone asked for the end once more, and how often. */
    val askedAfterYes = HashMap<ID16, Int>()

    /** The sign-outs that the server has heard of, the last one last. */
    val ended = Collections.synchronizedList(ArrayList<ID16>())

    /** The process that asks has died, and only a test still runs it. */
    var isAskerDead = false

    /** It does what it was asked, and its answer is lost. */
    var losesAnswers = false

    /** No to a deletion. */
    var refuses = false
    var before: suspend (String) -> Unit = {}

    /** What it says to a note, whatever holds by then: it was decided before. */
    var toNote: ((OwedNote) -> NoteAnswer)? = null
    fun open(person: Person): Secret = Secret.random().also { sessions[text(it)] = Known(person) }
    fun known(token: Secret) = sessions.getValue(text(token))
    fun known(id: ID16) = sessions.entries.first { ResetProofs.tokenID(Base64URL.decode(it.key)!!) == id }.value
    fun live(person: Person) = sessions.values.count { it.person == person && !it.isOver && it.isHeld }
    fun held() = sessions.filterValues { it.isHeld && !it.isOver }.mapKeys { ResetProofs.tokenID(Base64URL.decode(it.key)!!)!! }
    fun look(phone: LifePhone) {
        if (isAskerDead) return
        val names = phone.root.resolve("Keys").list().orEmpty().filter { !it.endsWith(".new") }
        for ((token, known) in sessions) if (!known.isHeld) { val id = ResetProofs.tokenID(Base64URL.decode(token)!!)!!.hex; known.isHeld = names.any { id in it } }
    }
    private fun text(token: Secret) = token.read { Base64URL.encode(it) }

    fun delete(person: Person) {
        deleted += person
        sessions.values.filter { it.person == person && !it.isOver }.forEach { it.isOver = true; it.why = EndReason.AccountDeleted }
        for (known in sessions.values) if (known.person == person && known.word is ProofWord.Proof) { known.word = ProofWord.No; known.why = EndReason.AccountDeleted }
    }

    /** Two callers ended the same session at the same time. The second note is no such thing: it goes with the session that is on, and may go twice. */
    var isAskedTwiceAtOnce = false
    private val ending = Collections.synchronizedSet(HashSet<String>())

    private suspend fun ask(what: String, token: SessionToken): Boolean {
        val isEnding = what == "sign out"
        val isAlone = !isEnding || ending.add(token.text)
        if (!isAlone && !isAskerDead) isAskedTwiceAtOnce = true
        try { before(what) } finally { if (isEnding && isAlone) { val _ = ending.remove(token.text) } }
        if (isSilent || isAskerDead) return false
        asked += what
        return true
    }

    private fun <T : Any> said(answer: T): T? = answer.takeIf { !losesAnswers }

    override suspend fun status(token: SessionToken, account: ID16?): StatusReply? {
        if (!ask("status", token)) return null
        val known = sessions.getValue(token.text)
        return said(if (!known.isOver) StatusReply.Live else StatusReply.SessionInvalid(known.why == EndReason.AccountDeleted, known.why == null && known.word == ProofWord.No, known.word, known.why))
    }

    override suspend fun signOut(token: SessionToken, account: ID16?): SignOutConfirmation? {
        if (!ask("sign out", token)) return null
        val known = sessions.getValue(token.text)
        ended += token.id
        if (token.text in confirmed) { val _ = askedAfterYes.merge(token.id, 1, Int::plus) }
        val word = if (known.isOver) known.word else ProofWord.CannotSay
        known.isOver = true
        return said(SignOutConfirmation(word))?.also { confirmed += token.text }
    }

    override suspend fun send(note: OwedNote, token: SessionToken): NoteAnswer {
        if (!ask("send", token)) return NoteAnswer.Waits(note)
        toNote?.let { return it(note) }
        val known = sessions.getValue(token.text)
        if (known.person.id != note.account) isMixed = true
        return when {
            known.why == EndReason.AccountDeleted -> NoteAnswer.Deleted
            known.isOver -> NoteAnswer.Refused(note)
            known.person in banned -> NoteAnswer.Banned(note)
            !known.hasDevice -> NoteAnswer.Refused(note)
            else -> {
                val gone = forgotten.getOrPut(note.account) { HashSet() }.also { it += note.forgets }
                val there = records.getOrPut(note.account) { HashMap() }
                for (record in note.records) {
                    there[record.id] = record.blob.decodeToString()
                    if (isSealed && !known.person.reads(record.id, record.blob)) unread += record.id
                }
                there.keys -= gone
                note.rest?.let { rests.getOrPut(note.account) { ArrayList() } += it.decodeToString() }
                said(NoteAnswer.Sent) ?: NoteAnswer.Waits(note)
            }
        }
    }

    override suspend fun delete(token: SessionToken, account: ID16, request: ID16, isRepeated: Boolean): DeletionAnswer {
        val person = sessions.getValue(token.text).person
        if (!isAskerDead) {
            if (sent.any { (other, of) -> of === person && other != request && other !in refusals }) isSentAnew = true
            sent[request] = person
        }
        if (!ask("delete", token)) return DeletionAnswer.Unknown
        val known = sessions.getValue(token.text)
        val isRefused = if (known.isOver) known.why != EndReason.AccountDeleted else refuses
        if (isRefused && !losesAnswers) refusals += request
        if (!isRefused) requests.getOrPut(known.person.id) { HashSet() } += request
        if (known.why == EndReason.AccountDeleted && !losesAnswers) told += known.person
        if (known.isOver && !isRefused) return said(DeletionAnswer.Deleted) ?: DeletionAnswer.Unknown
        if (isRefused) return said(DeletionAnswer.Refused) ?: DeletionAnswer.Unknown
        delete(known.person)
        if (!losesAnswers) told += known.person
        return said(DeletionAnswer.Deleted) ?: DeletionAnswer.Unknown
    }
}

/** What Messages shows outside its folder: it stands for rows, alarms, jobs and shortcuts, and here for a planted countdown too. */
internal class OutsideFiles(private val files: NoteFiles) : AccountTraces {
    suspend fun show(name: String, text: String) = files.write(name, text.encodeToByteArray())
    suspend fun shown() = files.names().associateWith { files.read(it)!!.decodeToString() }
    override suspend fun clear() { for (name in files.names()) files.delete(name) }
}

/** The folder of Messages, and what a test does in it as the engine would. */
internal interface LifeFolder : AccountFolder, Unsent {
    /** [id]: of the record, or of what is to be forgotten. */
    suspend fun store(kind: String, id: ID16?, text: String)

    /** Whatever a person could read in Messages now. */
    suspend fun shown(): List<String>
    suspend fun banned()

    /** The list that a scan brings beside its key. */
    suspend fun checkpoint(key: AccountKey) {}
}

/** The real one, with a store in it once something is written. */
internal class RealFolder(private val phone: LifePhone, custody: KeyCustody, traces: AccountTraces) : LifeFolder {
    val folder = StoreFolder(phone.messages, PhoneSecrets(custody, traces))
    private val adapter = StoreAccountFolder(folder, custody) { phone.clock }

    /** As an engine that has just connected has it. */
    suspend fun open(): AccountStore {
        val session = folder.signedIn()!!
        return try { folder.open(session) } catch (_: NotEnrolled) {
            val token = folder.stored(session).tokenID.also { assertNotNull(it, "the session names no token") }!!
            folder.enroll(session, token) { it.execute("UPDATE contact SET account_key = ? WHERE id = (SELECT self_contact_id FROM account)", arguments(Person.of(session.account).key.publicKey.raw)) }.also { phone.letIn += token }
        }
    }

    /** As far as an engine comes that dies before the server's answer. */
    suspend fun beginEnrollment() { val session = folder.signedIn()!!; folder.beginEnrollment(session, ID16.random(), folder.stored(session).tokenID!!) }

    suspend fun isLetIn() = try { folder.signedIn()?.let { folder.stored(it).isEnrolled } == true } catch (_: IOException) { false } catch (_: EraseIsOwed) { false }

    /** Null: this phone works as a device that the server let in for the session that is on, or as none. Else what is wrong. */
    suspend fun unbound(): String? {
        val stored = try { folder.signedIn()?.let { folder.stored(it) } } catch (_: IOException) { null } catch (_: EraseIsOwed) { null } ?: return null
        if (stored.isEnrolled && stored.tokenID !in phone.letIn) return "a device of the session before"
        return "an enrollment of the session before".takeIf { stored.enrollmentKey != null && stored.enrollmentKey != stored.tokenID }
    }

    /** Whose the store is, by itself, and which records wait in it. */
    suspend fun waiting(): Pair<Person, Set<ID16>>? {
        if (!phone.store.exists()) return null
        return MessagesStore.look(phone.messages) { db ->
            val owner = if (db.tableExists("account")) db.fetchOne("SELECT account_id FROM account") { it.text(0) } else null
            owner?.let { Person.of(ID16.parse(it)!!) to db.fetchAll("SELECT record_id FROM history_out") { row -> ID16.of(row.blob(0)!!)!! }.toSet() }
        }
    }

    override suspend fun store(kind: String, id: ID16?, text: String) {
        val session = folder.signedIn()!!
        if (kind == "name") { val _ = folder.update(session) { it.copy(profileName = text) }; return }
        open().write { db ->
            when (kind) {
                "record" -> db.execute("INSERT OR REPLACE INTO history_out VALUES (?, ?, 0)", arguments(id!!.bytes, Person.of(session.account).record(id, text).plaintext()))
                "forget" -> {
                    db.execute("DELETE FROM history_out WHERE record_id = ?", arguments(id!!.bytes))
                    db.execute("INSERT OR REPLACE INTO history_forget VALUES (?)", arguments(id.bytes))
                }
            }
            db.execute("INSERT INTO engine_value (key, value) SELECT 'test.' || count(*), ? FROM engine_value", arguments(text.encodeToByteArray()))
        }
    }

    override suspend fun shown(): List<String> {
        val name = folder.signedIn()?.let { folder.stored(it).profileName }.orEmpty()
        val file = phone.messages.resolve(MessagesStore.FILE)
        val texts = if (!file.exists()) emptyList() else MessagesStore.look(phone.messages) { db -> db.fetchAll("SELECT value FROM engine_value WHERE key LIKE 'test.%'") { it.blob(0)!!.decodeToString() } }
        return texts + listOf(name).filter { it.isNotEmpty() }
    }

    override suspend fun checkpoint(key: AccountKey) = folder.scanned(folder.signedIn()!!, JoinCheckpoint(1u, "the hash", key.publicKey.hex))

    override suspend fun banned() { val _ = folder.update(folder.signedIn()!!) { it.copy(isBanned = true) } }

    /** What each look at the folder finds, before [AccountLife] hears of it: it may wait, and it may fail. */
    var looks: suspend (FolderFacts) -> FolderFacts = { it }
    override suspend fun facts() = looks(adapter.facts())
    /** A second look at the session would fail. */
    var hidesLease = false
    override suspend fun signedIn() = if (hidesLease) null else adapter.signedIn()
    override suspend fun signIn(person: NewSession, token: ID16, keep: suspend () -> Unit) = adapter.signIn(person, token, keep)
    /** Hears of each stop as soon as it holds, on the thread that says it. */
    var hearsStop: () -> Unit = {}
    override fun stopJoined(token: ID16) { adapter.stopJoined(token); hearsStop() }
    override suspend fun settleStop(forget: suspend (ID16, Boolean) -> Unit) = adapter.settleStop(forget)
    override suspend fun ended(session: SessionLease, reason: EndReason?) = adapter.ended(session, reason)
    override suspend fun signOut(session: SessionLease?) = adapter.signOut(session)
    override suspend fun settle() = adapter.settle()
    override suspend fun take() = adapter.take()
}

/** The [n]th look from now on cannot tell who is signed in, and no other. The number of looks there were is given back by the function. */
internal fun RealFolder.missesLook(n: Int): () -> Int {
    var count = 0
    looks = { facts -> if (count++ == n) FolderFacts(Session.NotNow, facts.isEraseOwed, facts.hasOthers) else facts }
    return { count }
}

/**
 * A folder of Messages without a database, for the many walks (docs/plan/05, M5.2). It keeps what [AccountFolder] says, with files as simple as they can be: the session, a mark for an erase, and
 * a store with one text on each line.
 */
internal class StandInFolder(private val files: NoteFiles, private val custody: KeyCustody, private val traces: AccountTraces) : LifeFolder {
    private class Lease(val account: ID16) : SessionLease {
        @Volatile var isOver = false
        override fun check() { if (isOver) throw StoreRetired() }
    }

    private val gate = Mutex()
    private var lease: Lease? = null
    private val stopped: MutableSet<ID16> = Collections.synchronizedSet(HashSet())

    private suspend fun session(): Session {
        val text = try { files.read(SESSION)?.decodeToString() } catch (_: IOException) { return Session.NotNow } ?: return Session.Nobody
        val parts = text.split(' ')
        if (parts.size != 4) return Session.Damaged
        return Session.Here(ID16.parse(parts[0])!!, ID16.parse(parts[1])!!, parts[2] == "over", parts[3] == "banned")
    }

    private suspend fun write(session: Session.Here) =
        files.write(SESSION, "${session.account} ${session.token} ${if (session.isOver) "over" else "on"} ${if (session.isBanned) "banned" else "-"}".encodeToByteArray())

    override suspend fun facts(): FolderFacts = gate.withLock {
        val names = try { files.names() } catch (_: IOException) { null }
        val session = session().let { if (it is Session.Here && names != null && MARK !in names) it.copy(lease = leaseOf(it)) else it }
        FolderFacts(session, names?.contains(MARK), names?.any { it != MARK && it != SESSION })
    }

    override suspend fun signedIn(): SessionLease? = gate.withLock {
        val session = session() as? Session.Here ?: return@withLock null
        if (MARK in files.names()) null else leaseOf(session)
    }

    private fun leaseOf(session: Session.Here) = lease ?: Lease(session.account).also { lease = it }

    override suspend fun signIn(person: NewSession, token: ID16, keep: suspend () -> Unit): SessionLease = gate.withLock {
        val account = person.account
        if (MARK in files.names()) throw IOException("an erase is owed")
        when (val before = session()) {
            Session.Nobody -> empty()
            is Session.Here -> if (before.account != account) throw StoreOfAnotherAccount()
            Session.Damaged, Session.NotNow -> throw IOException("who is signed in cannot be read")
        }
        keep()
        write(Session.Here(account, token))
        lease?.isOver = true
        Lease(account).also { lease = it }
    }

    override suspend fun ended(session: SessionLease, reason: EndReason?) = gate.withLock {
        if (session !== lease) throw StoreRetired()
        write((session() as Session.Here).copy(isOver = true))
    }

    /** It has no key of its own: the walk on the real one shows which key serves. */
    override fun stopJoined(token: ID16) { stopped += token }
    override suspend fun settleStop(forget: suspend (ID16, Boolean) -> Unit) = gate.withLock { (session() as? Session.Here)?.let { if (it.token in stopped) forget(it.account, true) } ?: Unit }
    override suspend fun checkpoint(key: AccountKey) = gate.withLock { val _ = stopped.remove((session() as Session.Here).token) }

    override suspend fun banned() = gate.withLock { write((session() as Session.Here).copy(isBanned = true)) }

    override suspend fun signOut(session: SessionLease?) = gate.withLock {
        if (if (session == null) session() != Session.Damaged else session !== lease) throw StoreRetired()
        empty()
    }

    override suspend fun settle() = gate.withLock { if (MARK in files.names() || session() == Session.Nobody) empty() }

    private suspend fun empty() {
        val names = files.names()
        if (names.isNotEmpty()) try { files.write(MARK, ByteArray(0)) } catch (_: IOException) { files.delete(SESSION) }
        lease?.isOver = true
        lease = null
        var first: IOException? = null
        suspend fun attempt(work: suspend () -> Unit) { try { work() } catch (error: IOException) { first = first ?: error } }
        attempt { traces.clear() }
        attempt { for (name in names.sortedBy { it != SESSION }) if (name != MARK) files.delete(name) }
        attempt { custody.signOut() }
        first?.let { throw it }
        files.delete(MARK)
    }

    // The store

    private val nothing get() = emptyList<List<String>>()
    private suspend fun lines(): List<List<String>> = files.read(STORE)?.decodeToString()?.lines()?.filter { it.isNotEmpty() }?.map { it.split('|') } ?: nothing
    override suspend fun store(kind: String, id: ID16?, text: String) = gate.withLock {
        val account = (session() as Session.Here).account
        files.write(STORE, (lines() + listOf(listOf("$account", kind, "${id ?: "-"}", text))).joinToString("\n") { it.joinToString("|") }.encodeToByteArray())
    }

    override suspend fun shown() = gate.withLock { lines().map { it[3] } }

    override suspend fun take(): OwedNote? = gate.withLock {
        val lines = lines()
        val account = lines.firstOrNull()?.let { ID16.parse(it[0]) } ?: return@withLock null
        OwedNote(
            account, lines.filter { it[1] == "forget" }.map { ID16.parse(it[2])!! }, lines.filter { it[1] == "record" }.map { OwedNote.Record(ID16.parse(it[2])!!, it[3].encodeToByteArray()) },
            lines.lastOrNull { it[1] == "name" }?.get(3)?.encodeToByteArray(),
        ).takeIf { !it.isEmpty }
    }

    companion object {
        const val SESSION = "session.json"
        const val MARK = "erase-owed"
        const val STORE = "store"
    }
}

/** Everything of a phone that outlives a process. [isReal]: with [StoreFolder] and its database. */
internal class LifePhone(val root: File, val isReal: Boolean = false, val keys: StandInKeys = StandInKeys(), val backup: StandInBackup = StandInBackup(), var starts: Int = 0) {
    val messages get() = root.resolve("Messages")
    val owed get() = root.resolve("Owed")
    val outside get() = root.resolve("Outside")
    val store get() = messages.resolve(if (isReal) MessagesStore.FILE else StandInFolder.STORE)
    var now = 1_000uL

    /** Runs before each step into the folder of the secrets or of what is owed. What it throws is the disk's. */
    @Volatile var onDisk: () -> Unit = {}
    fun part(name: String): File { onDisk(); return root.resolve(name) }

    /** The names of the sessions for which the server has let this phone in as a device. */
    val letIn = HashSet<String>()

    /** For the age of a file. */
    var ahead = 0L
    val clock get() = System.currentTimeMillis() + ahead

    fun copy(to: File) = LifePhone(
        to.also { val _ = root.copyRecursively(it) }, isReal, StandInKeys().also { it.there += keys.there; it.whileLocked += keys.whileLocked },
        StandInBackup(LinkedHashMap(backup.there)).also { it.inCloud += backup.inCloud }, starts,
    ).also { it.now = now; it.letIn += letIn }

    /** Every file, by its place. */
    fun files() = root.walk().filter { it.isFile }.associate { it.relativeTo(root).path to it.readBytes() }
}

/** One process of Plain. */
/** Null: it waits for the person's yes. */
internal suspend fun AccountLife.leaseOf(begun: Standing, person: Person, token: Secret, mayLeave: Boolean = false) = (signIn(begun, person.signedIn, token, mayLeave) as? Taken.In)?.lease

internal class LifeProcess(val phone: LifePhone, val server: LifeServer) {
    val custody = KeyCustody(SealedSecrets("plain.messages", phone.keys, KeyLosses { phone.root }) { phone.part("Keys") }, phone.backup, KeyReach.AlsoByCable)
    val outside = OutsideFiles(NoteFiles { phone.outside })
    val folder: LifeFolder = if (phone.isReal) RealFolder(phone, custody, outside) else StandInFolder(NoteFiles { phone.messages }, custody, outside)
    val real get() = folder as RealFolder
    val notes = OwedNotes(NoteFiles { phone.part("Owed") }, custody, "start ${phone.starts++}")
    /** Hears of each look at what was not sent, when it begins. */
    var beforeTake: suspend () -> Unit = {}
    val life = AccountLife(custody, folder, notes, { beforeTake(); folder.take() }, server, outside) { phone.now }
    init { if (phone.isReal) server.isSealed = true }

    suspend fun signIn(person: Person, mayLeave: Boolean = false): SessionLease? =
        server.open(person).use { token -> life.leaseOf(life.begins(), person, token, mayLeave).also { if (it != null && !server.isAskerDead) server.known(token).isHeld = true } }

    /** What was asked for last is sent. */
    suspend fun sendDeletion() = life.sendDeletion(notes.deletions().wishes.lastOrNull()?.account ?: throw PlanIsOld())

    /** The person has begun, and the server has said yes to [token]: what is left is to take it. */
    suspend fun adopts(person: Person, token: Secret): suspend () -> SessionLease? = life.begins().let { begun -> { life.leaseOf(begun, person, token) } }

    /** A scan brings the account's key: its list first, as the iPhone has it. */
    suspend fun scan(person: Person, lease: SessionLease, key: AccountKey = person.key) {
        lease.check()
        folder.checkpoint(key)
        custody.storeJoined(person.id, key, lease)
    }

    /** What a person sees on this phone. */
    suspend fun shown(): List<String> = when (life.who()) {
        is AccountLife.Who.Here -> folder.shown() + outside.shown().values
        else -> outside.shown().values.toList()
    }
}
