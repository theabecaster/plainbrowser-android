#!/usr/bin/env python3
"""Breaks the rules of a group that waits: a deletion is about it, its commits are gone through one by one, and what waited ends as its row would (docs/plan/05, MS-205 to 221).

Each break is made in a copy of the repository under build/ and tried there; the files of the working tree are not touched.
scripts/messages-waiting-mutants.py [words of a break's name]
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

ROWS, CHAINS, LEDGER, DRAIN = "ServerRows.kt", "StoreChains.kt", "StoreLedger.kt", "QueueDrain.kt"

BREAKS = [
    ('gone: a group that is not here keeps its words', LEDGER, '                dropWaiting(db, op.conversation, op.throughSeq.toLong()) { hasRemoved = true }\n', ''),
    ('gone: they are not wiped', LEDGER, 'op.throughSeq.toLong()) { hasRemoved = true }', 'op.throughSeq.toLong()) {}'),
    ('gone: a group that is not here is not noted', LEDGER, '                val _ = noteDelete(db, op.conversation, op.deleteID, op.throughSeq.toLong())\n', ''),
    ('gone: it begins with what was deleted', CHAINS, 'StoreLedger.deletedThrough(db, chain.conversationID),', '0L,'),
    ('gone: it waits all the same', ROWS, '                f.seq.toLong() <= StoreLedger.deletedThrough(db, f.conversationID) -> if (chat != null) chains.admit(chat, f.seq) else Unit\n', ''),
    ('gone: whoever put it in brings it back', CHAINS, 'if (seq in 1uL..StoreLedger', 'if (false && seq in 1uL..StoreLedger'),
    ('gone: it is news', ROWS, ' && chains.conversation(name)?.state != ChatState.DELETED) tell', ') tell'),
    ("gone: this phone's own leaves what waits", LEDGER, 'coalesce((SELECT max(seq) FROM held_envelope WHERE conversation_server_id = server_id), 0)', '0'),
    ('gone: one that was left comes back as open', LEDGER, 'THEN ${ChatState.LEFT} ELSE ${ChatState.ACTIVE} END', 'THEN ${ChatState.ACTIVE} ELSE ${ChatState.ACTIVE} END'),
    ('early: it is judged without its chat', ROWS, 'if (chat == null || stored == StoreChains.Stored.Unread || chains', 'if (chat == null) return fail(OpenFailure.NotMember.number)\n            if (stored == StoreChains.Stored.Unread || chains'),
    ("end: the store refuses it and it is tried for ever", DRAIN, "                    open.addAll(0, file(calls, null to work).next)\n                    how", "                    how"),
    ('end: a refused one goes without a word', ROWS, '            lost(Sent(held), chains.conversation(held.chat))\n', ''),
    ('end: a refused one stays', ROWS, 'lost(Sent(held), chains.conversation(held.chat))\n            chains.releaseEnvelope(id)\n', 'lost(Sent(held), chains.conversation(held.chat))\n'),
    ("end: one whose failure is refused too stays", ROWS, "{ refused(one.id) }, { chains.releaseEnvelope(one.id) }", "{ refused(one.id) }, { }"),
    ('end: a refused commit stays', ROWS, 'step(attempt, answers, { refused(name) }) {', 'step(attempt, answers) {'),
    ('each: only the last commit counts', CHAINS, 'filter { it.version > chat.version }', 'filter { it.version > chat.version }.takeLast(1)'),
    ('each: only the last commit is told', ROWS, '.map { it.commit }.ifEmpty { listOf(commit) }', '.map { it.commit }.takeLast(1).ifEmpty { listOf(commit) }'),
    ('each: what comes while it is out is told', ROWS, 'if (!wasOut || !isOut) tell', 'tell'),
    ('each: a name from before counts', ROWS, 'isOfBefore = seq < (chain', 'isOfBefore = false && seq < (chain'),
    ('each: in and out again is in', ROWS, 'Back(standing.takeIf { it != ChatState.LEFT }, commit', 'Back(standing, commit'),
]
CASES = {"EnvelopeRowsTests", "WaitingGroupTests", "QueueDrainTests"}
TESTS = {file: CASES for file in (ROWS, CHAINS, LEDGER, DRAIN)}

if __name__ == "__main__":
    sys.exit(mutants.main("messages-waiting-mutants", BREAKS, TESTS, module="engine/messages", only=sorted(CASES)))
