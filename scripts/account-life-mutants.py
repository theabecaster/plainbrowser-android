#!/usr/bin/env python3
"""Breaks the rules of signing in, signing out and deleting an account one by one, in a copy, and checks that the tests notice each.

scripts/account-life-mutants.py [part of a name ...]

Runs in the job queue. It takes about a minute for each rule. Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

LIFE, NOTES, VAULT = "AccountLife.kt", "OwedNotes.kt", "TokenVault.kt"
PROOFS, NOTE = "ResetProofs.kt", "OwedNote.kt"
FOLDER, ROWS, ADAPTER, STORE = "StoreFolder.kt", "UnsentRows.kt", "StoreAccountFolder.kt", "MessagesStore.kt"

# Name, file, the line as it is, the line broken.
# The walk alone has to find these: its model of what each person left is its own (docs/decisions.md, E15).
WALKED = [
    ("walk: what was not sent is not kept", LIFE, "if (note != null) if (isBanned) notes.keepForLater(note) else notes.keep(token, note)", ""),
    ("walk: what a refused session left goes", LIFE, "is NoteAnswer.Refused -> passOn(answer.left)", "is NoteAnswer.Refused -> notes.drop(id)"),
    ("walk: a token that waits for its question is forgotten", LIFE, "id !in owed && id !in needed) keepPending(", "id !in owed && id !in needed && owed.size < 0) keepPending("),
    ("walk: two at once end a session", LIFE, "if (token in signingOut) return@turn null", ""),
    ("walk: a start sweeps every note", LIFE, "notes.tidy { it in known }", "notes.tidy { false }"),
    ("walk: an interrupted sign-out shows its person", LIFE, "AccountLifecycle.isLeaving(state) || state.isFolderEraseOwed -> Who.Nobody", "state.isFolderEraseOwed -> Who.Nobody"),
    ("walk: a sign-in that was cut short is not mended", LIFE, "            orOwed { isReconciled = reconcile() }\n", ""),
    ("walk: the token of a new session is not kept first", LIFE, "{ vault.record(token, ResetProofs.Event.Found(holder)) }", "{ val _ = holder }"),
    ("walk: a deletion without an answer is over", LIFE, "DeletionAnswer.Unknown -> {}", "DeletionAnswer.Unknown -> turn { forget(wish) }"),
    ("walk: a deletion without an answer erases", LIFE, "DeletionAnswer.Unknown -> {}", "DeletionAnswer.Unknown -> deleted(wish.account)"),
    ("walk: the keys of a deleted account stay", LIFE, "attempt { custody.forgetKeys(step.account) }", ""),
    ("walk: the token goes with an answer that never came", LIFE, "server.signOut(token.sent(), turn { ownerOf(ticket.token) }) else null", "(server.signOut(token.sent(), null) ?: SignOutConfirmation(ProofWord.No)) else null"),
]
RULES = [
    ("gate: whoever is cancelled in the middle stops there", LIFE, "gate.withLock { withContext(NonCancellable) { work() } }", "gate.withLock { work() }"),
    ("who: a session over is as one that is on", LIFE, "Who.Here(session.account, it, session.isOver)", "Who.Here(session.account, it, false)"),
    ("sign in: the person is not asked", LIFE, "if (mayLeave) LifecycleEvent.ConfirmSwitch(account, token) else LifecycleEvent.SignIn(account, token)", "LifecycleEvent.ConfirmSwitch(account, token)"),
    ("sign out: a damaged session cannot be left", LIFE, "if (folder.facts().let { it.session != Session.Damaged || it.isEraseOwed == true }) return false", "return false"),
    ("sign out: the note of a session that is over goes", LIFE, "if (isLeaving && !isNoteKept) unsent.take()?.let { notes.keepForLater(it) }", ""),
    ("sign out: the route of a banned one is not written", LIFE, "if (!isBanned) notes.write(notes.signOuts().map { if (it.token == id) OwedSignOut(id, isBanned = true) else it })", ""),
    ("sign out: a banned one is sent all the same", LIFE, "val answer = if (isBanned) NoteAnswer.Banned(note) else server.send(note, token.sent())", "val answer = server.send(note, token.sent())"),
    ("deletion: it is asked before the disk says so", LIFE, "wish.copy(isSent = true).also {", "wish.copy(isSent = false).also {"),
    ("deletion: another request each time", LIFE, "server.delete(it.sent(), wish.account, wish.request, isRepeated)", "server.delete(it.sent(), wish.account, ID16.random(), isRepeated)"),
    ("deletion: it can be called back once it was sent", LIFE, "if (meant.any { it.isSent }) return@turn false", ""),
    ("deletion: a no takes all away", LIFE, "DeletionAnswer.Refused -> turn { forget(wish) }", "DeletionAnswer.Refused -> deleted(wish.account)"),
    ("deletion: the notes stay", LIFE, "            attempt { notes.forget(step.account) }\n", ""),
    ("deletion: the notes stay when a note hears of it", LIFE, "NoteAnswer.Deleted -> notes.forget(note.account)", "NoteAnswer.Deleted -> {}"),
    ("deletion: its answer is asked with the next session", LIFE, "wishes) find(wish.token) else null }", "wishes) custody.token(SecretItem.Session) else null }"),
    ("later: the session that is on does not send it", LIFE, "        orOwed { sendLater() }\n", ""),
    ("later: a banned one is asked", LIFE, "            if (folder.facts().here()?.isBanned == true) return@turn null\n", ""),
    ("damaged: it leaves without its token", LIFE, "if (token != null) call.keepPending(token, note.takeIf { isOfOne }, isBanned = false, ::goes) else goes()", "goes()"),
    ("sign out: the token of the first ask stays", LIFE, "tickets.put(token, held)?.close()", "tickets[token] = held"),
    ("damaged: a failed sign-out is said to have worked", LIFE, "it.isEraseOwed != true }) throw error", "it.isEraseOwed != true }) return true"),
    ("damaged: an erase that is owed does not end", LIFE, "if (facts.isEraseOwed == true) folder.settle(); return true", ""),
    ("notes: it is not read back", NOTES, "if (open(kind, id) == null) throw NotKept()", ""),
    ("start fresh: more than the server takes", LIFE, "if (tokens.size > FixedChoices.messagesResetProofSendLimit)", "if (false)"),
    ("lists: a damaged list of deletions is empty", NOTES, "if (!isDamagedForGood()) throw NotNow()", ""),
    ("lists: the copy of a damaged one goes after it", NOTES, "listOf(DAMAGED, DELETIONS, DAMAGE)", "listOf(DELETIONS, DAMAGED, DAMAGE)"),
    ("lists: the count of a list that is gone stays", NOTES, "return Deletions().also { countAnew() }", "return Deletions()"),
    ("lists: a damaged one is found so once", NOTES, "now.size >= FixedChoices.damagedLedgerRecoveryAttempts", "true"),
    ("lists: one start counts often", NOTES, "if (start in seen) seen else seen + start", "seen + start"),
    ("lists: nothing of a damaged one is kept", NOTES, "Deletions(salvaged(content, ::debt).toMap(), salvaged(content, ::wish))", "Deletions()"),
    ("lists: a damaged list of sign-outs is empty", NOTES, "readable + items.mapNotNull { (it as? SecretItem.SignOutToken)?.id }", "readable + emptyList<ID16>()"),
    ("notes: the note is there before its key", NOTES, "            if (there == null) custody.writeOwed(SecretItem.NoteKey(id), key)\n            files.write(name(kind, id), note.sealed(key, name(kind, id)))",
     "            files.write(name(kind, id), note.sealed(key, name(kind, id)))\n            if (there == null) custody.writeOwed(SecretItem.NoteKey(id), key)"),
    ("notes: a key that cannot be read now is none", NOTES, "SecretRead.Unavailable -> throw NotNow()\n    }\n\n    private suspend fun seal", "SecretRead.Unavailable -> null\n    }\n\n    private suspend fun seal"),
    ("notes: one for each sign-out", NOTES, "seal(LATER, there?.first ?: ID16.random(), there?.second?.plus(note.lasting) ?: note.lasting)", "seal(LATER, ID16.random(), note.lasting)"),
    ("notes: another person's is taken", NOTES, "openOrPass(LATER, id)?.let { if (it.account == account) return id to it }", "openOrPass(LATER, id)?.let { return id to it }"),
    ("notes: a note without its key stays", NOTES, " || note == null) drop(kind, id)", ") drop(kind, id)"),
    ("named: the token that only the session names is not kept", LIFE, "if (!session.isOver) keepNamed(session)", ""),
    ("named: once it is owed the sign-out is not decided", LIFE, "        if (session?.isOver == false && SecretItem.SignOutToken(session.token) in custody.items()) return session.token\n", ""),
    ("named: a session that is over goes by itself", LIFE, "if (session?.isOver == false && SecretItem", "if (session != null && SecretItem"),
    ("named: one that is nowhere holds its person", LIFE, " || find(session.token)?.use { true } == null) return\n", ") return\n"),
    ("late: the end of the session undoes the sign-out", LIFE, "            if (AccountLifecycle.isLeaving(state())) return@turn null\n", ""),
    ("deletion: it takes the waiting tokens of others along", LIFE, "                    oweWaiting(needed) { it != step.account }\n", ""),
    ("deletion: the token of a sent deletion is forgotten", LIFE, "it.isSent }.mapTo(HashSet()) { it.token }", "false }.mapTo(HashSet()) { it.token }"),
    ("deletion: a token that is gone is a no", LIFE, "?: return DeletionAnswer.Unknown", "?: return DeletionAnswer.Refused.also { turn { forget(wish) } }"),
    ("deletion: a token that is gone waits for ever", LIFE, "find(wish.token)?.use { true } == null } == true }) turn { forget(wish) }", "false } == true }) turn { forget(wish) }"),
    ("deletion: wanted again it is another one", LIFE, "before?.takeIf { it.isSent }?.request ?: ID16.random()", "ID16.random()"),
    ("callers: one that is called off frees the others' too", LIFE, "signingOut -= reserved }", "signingOut -= tickets.keys }"),
    ("sign out: only the token's own file counts", LIFE, "val held = own ?: find(token)", "val held = own"),
    ("sign out: a note goes with a token that is gone", LIFE, "                notes.note(token)?.let { notes.keepForLater(it) }\n", ""),
    ("notes: what a banned session left goes", LIFE, "                        passOn(answer.left)", "                        notes.drop(id)"),
    ("notes: what was not sent goes with an answer that never came", LIFE, "is NoteAnswer.Waits -> there?.let { notes.replace(id, it.without(note, answer.left)) }", "is NoteAnswer.Waits -> notes.drop(id)"),
    ("notes: one of a later version is damaged", NOTES, "if (OwedNote.isOfLaterVersion(sealed)) throw LaterNote()", ""),
    ("notes: one of a later version holds its person", NOTES, "catch (_: LaterNote) { return keepForLater(note) }", "catch (error: LaterNote) { throw error }"),
    ("lists: the count goes on after a list that is whole", NOTES, "wishes).also { countAnew() }", "wishes)"),
    ("lists: the count goes on after one that was mended", NOTES, "            write(it)\n            countAnew()\n", "            write(it)\n"),
    ("sign out: a sign-out that is done is owed once more", LIFE, "forgetOthers(it.account, done = token)", "forgetOthers(it.account)"),
    ("vault: a lost copy stays lost", VAULT, "(plan.write ?: plan.kept.firstOrNull { it.id == token.id && custody.token(it.item)?.use { held -> held.id } != token.id })", "plan.write"),
    ("vault: a name is enough", VAULT, "for (name in names) custody.token(name.item)?.use { if (it.id == id) return }", "if (names.isNotEmpty()) return"),
]
PURE = [
    ("proofs: the phone's clock gives a proof its place", PROOFS, "if (next.isProof && word is ProofWord.Proof) word.endedMs else", "if (next.isProof && word is ProofWord.Proof) nowMs else"),
    ("proofs: a clock that is behind puts it first", PROOFS, "maxOf(nowMs, (kept.values.filter { !it.isProof }.maxOfOrNull { it.keptAtMs } ?: 0uL) + 1uL)", "nowMs"),
    ("proofs: a later answer is believed", PROOFS, "current?.isProof == true -> current", "false -> current"),
    ("proofs: a stale file counts", PROOFS, "if (event.holder.fileNamesSignedIn) current?.takeIf { it.isProof } else toAsk(current, word.account)", "current?.takeIf { it.isProof }"),
    ("proofs: a proof goes for somebody else's file", PROOFS, "current?.takeIf { it.isProof } else", "null else"),
    ("proofs: no room", PROOFS, "proofs.take(maxOf(0, proofs.size - FixedChoices.messagesResetProofLimit))", "proofs.take(0)"),
    ("proofs: one to ask about keeps nobody's name", PROOFS, "if (current == null || !current.isProof && current.account == unknownAccount)", "if (current == null)"),
    ("proofs: the first name counts", PROOFS, ".maxWithOrNull(compareBy({ it.isProof }, { it.account != unknownAccount }))", ".firstOrNull()"),
    ("note: its place is not bound", NOTE, 'label("plain/owed-note/$name")', 'label("plain/owed-note")'),
    ("note: the older name counts", NOTE, ".filter { it.id !in all }, newer.rest)", ".filter { it.id !in all }, rest)"),
    ("note: an old name waits too", NOTE, "val lasting get() = OwedNote(account, forgets, records)", "val lasting get() = OwedNote(account, forgets, records, rest)"),
    ("note: what is to be forgotten goes up", NOTE, ".filter { it.id !in all }", ""),
    ("note: a record that went up takes its forget along", NOTE, "forgets.filter { it !in forgotten }", "forgets.filter { it !in forgotten && it !in stored }"),
    ("note: a damaged one is of a later version", NOTE, "private val LATER_FORMS = 2..31", "private val LATER_FORMS = 2..127"),
    ("note: the rest that went up stays", NOTE, "rest.takeUnless { left.rest == null && it.contentEquals(sent.rest) }", "rest"),
    ("note: all is gone once some went", NOTE, "- left.forgets.toSet()", ""),
]
STORED = [
    ("store: one that goes is read", FOLDER, "        if (mark.isThere()) return@turn null\n        // Of a damaged", "        // Of a damaged"),
    ("store: none is one that cannot be read", FOLDER, "if (folder.resolve(MessagesStore.FILE).isThere()) ", "if (true) "),
    ("store: one that is in use is read as nothing", FOLDER, "else -> store.inTurn { UnsentRows.of(it, signedIn) }", "else -> null"),
    ("store: damage keeps its person", FOLDER, "if (UnsentRows.mayHeal(error)) throw IOException(\"the store cannot be read now\", error) else null", "throw IOException(\"the store cannot be read now\", error)"),
    ("store: a disk that fails is nothing", FOLDER, "if (UnsentRows.mayHeal(error)) throw IOException(\"the store cannot be read now\", error) else null", "null"),
    ("store: that of somebody else counts", ROWS, "            if (signedIn != null && signedIn != account) return null\n", ""),
    ("store: the first damage ends the reading", ROWS, "if (mayHeal(error)) throw error", "throw error"),
    ("store: the trusted key does not count", ADAPTER, "rows.key == null || it == rows.key", "true"),
    ("store: a key that waits counts", ADAPTER, "Origin.Pending -> false", "Origin.Pending -> true"),
    ("store: only the first of several keys is tried", ADAPTER, "keys.firstNotNullOfOrNull", "keys.take(1).firstNotNullOfOrNull"),
    ("store: a key that cannot be read now is lost", ADAPTER, "SecretRead.Unavailable -> throw KeyUnknown()", "SecretRead.Unavailable -> {}"),
    ("store: the ids go with the key", ADAPTER, "OwedNote(rows.account, rows.forgets, records)", "OwedNote(rows.account, if (records.isEmpty()) emptyList() else rows.forgets, records)"),
    ("store: the ban outlives its session", ADAPTER, "isBanned = false, ", ""),
    ("store: the end outlives its session", ADAPTER, "isInvalid = false, ", ""),
    ("store: the session does not name its token", ADAPTER, "tokenID = token.uuidString,", ""),
    ("store: why it ended is not kept", ADAPTER, "ended = reason?.wireName?.let(SessionEnd::named)", "ended = null"),
    ("store: the traces stay", ADAPTER, "= traces.clear()", "{}"),
    ("store: the secrets stay", ADAPTER, "override suspend fun signOut() = custody.signOut()", "override suspend fun signOut() {}"),
    ("store: it is opened to be written", STORE, "T = readAtRest(folder.resolve(FILE), body)",
     "T { val pool = com.plainbrowser.core.sqlite.DatabasePool.open(folder.resolve(FILE).path, prepare = ::prepare); try { return pool.writeWithoutTransaction(body) } finally { pool.close() } }"),
    ("store: a session that cannot be read now is nobody's", FOLDER, "if (error.isDamaged) null else throw error", "null"),
    ("store: a newer Plain's keeps its person", ROWS, " && error.resultCode != ResultCode.ERROR", ""),
    ("store: a name that is none ends the reading", ROWS, "isNonsense || !isRead", "!isRead"),
    ("store: a table that is another one ends the reading", ROWS, "isNonsense || !isRead", "isNonsense"),
    ("store: the note goes with any token", LIFE, "vault.entries()[token]?.account == note.account", "true"),
    ("store: the note never goes with its token", LIFE, "vault.entries()[token]?.account == note.account", "false"),
    ("store: the device outlives its session", FOLDER, "stored.copy(isEnrolled = false, enrollmentKey = null, enrollmentPrekeys = emptyList())", "stored.copy(enrollmentKey = null, enrollmentPrekeys = emptyList())"),
    ("store: the enrollment outlives its session", FOLDER, "stored.copy(isEnrolled = false, enrollmentKey = null, enrollmentPrekeys = emptyList())", "stored.copy(isEnrolled = false, enrollmentPrekeys = emptyList())"),
    ("store: its prekeys outlive their session", FOLDER, "stored.copy(isEnrolled = false, enrollmentKey = null, enrollmentPrekeys = emptyList())", "stored.copy(isEnrolled = false, enrollmentKey = null)"),
    ("store: the first key stays when the second fails", ADAPTER, "            found.forEach(AccountData::close)\n            throw error", "            throw error"),
    ("store: the key of a note that failed stays", NOTES, "(there ?: newKey()).use { key ->", "(there ?: newKey()).let { key ->"),
    ("store: the copy put aside stays while its person is here", LIFE, "is Session.Here -> if (facts.isEraseOwed == false) folder.settle()", "is Session.Here -> {}"),
]
REAL = ["StoreAccountFolderTests"]
# What the walk on the real folder has to find alone.
WALKED_REAL = [
    ("real walk: the device outlives its session", FOLDER, "stored.copy(isEnrolled = false, enrollmentKey = null, enrollmentPrekeys = emptyList())", "stored.copy(enrollmentKey = null, enrollmentPrekeys = emptyList())"),
    ("real walk: the enrollment outlives its session", FOLDER, "stored.copy(isEnrolled = false, enrollmentKey = null, enrollmentPrekeys = emptyList())", "stored.copy(isEnrolled = false, enrollmentPrekeys = emptyList())"),
    ("real walk: a record goes up as it lies", ADAPTER, "it.sealRecord(row.id, row.plain)", "row.plain"),
    ("real walk: a key of a scan does not count", ADAPTER, "session.servingJoinedKey == item.key.hex)", "false)"),
    ("real walk: no note of what was not sent", ADAPTER, "val rows = folder.unsent() ?: return null", "val rows = folder.unsent()?.let { UnsentRows(it.account, it.key, it.forgets, emptyList()) } ?: return null"),
    ("real walk: a key stays in memory", ADAPTER, "answer.value.use { found += dataOf(it, account) }", "answer.value.let { found += dataOf(it, account) }"),
]
REALWALK = "AccountLifeWalkOnTheRealFolderTests"
SETS = [
    (WALKED, {LIFE: ["AccountLifeWalkTests"]}, "engine/messages", ["AccountLifeWalkTests"]),
    (RULES, {name: ["AccountLifeTests"] for name in (LIFE, NOTES, VAULT)}, "engine/messages", ["AccountLifeTests"]),
    (PURE, {PROOFS: ["ResetProofsTests"], NOTE: ["OwedNoteTests"]}, "core/messages-core", ["ResetProofsTests", "OwedNoteTests"]),
    (STORED, {name: REAL for name in (LIFE, NOTES, FOLDER, ROWS, ADAPTER, STORE)}, "engine/messages", REAL),
    (WALKED_REAL, {name: [REALWALK] for name in (FOLDER, ADAPTER)}, "engine/messages", [REALWALK]),
]
if __name__ == "__main__":
    chosen = [s for s in SETS if not sys.argv[1:] or any(word in rule[0] for rule in s[0] for word in sys.argv[1:])]
    sys.exit(max([mutants.main("account-life-mutants", rules, tests, module=module, only=[f"*{name}" for name in only]) for rules, tests, module, only in chosen], default=1))
