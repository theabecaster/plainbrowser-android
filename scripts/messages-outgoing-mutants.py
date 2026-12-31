#!/usr/bin/env python3
"""Breaks the rules of what leaves this phone one by one, in a copy, and checks that the tests of :core:messages-core notice each.

scripts/messages-outgoing-mutants.py [part of a name ...]

Runs in the job queue. Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
The names begin with the part they belong to (body, to, plan, copy, team, prekey, seal), to run one alone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

OUTGOING, PLANNER, SEALER = "Outgoing.kt", "BundlePlanner.kt", "BundleSealer.kt"

# Name, file, the line as it is, the line broken.
BREAKS = [
    ("body: an unsend is told as nothing", OUTGOING, "body is Body.Unsend -> Notify.Retract", "body is Body.Unsend -> Notify.None"),
    ("body: a reaction is told to all", OUTGOING, "if (!body.remove && body.targetAuthor == account) Notify.Quiet", "if (!body.remove) Notify.Quiet"),
    ("body: one that is taken back is told", OUTGOING, "if (!body.remove && body.targetAuthor == account) Notify.Quiet", "if (body.targetAuthor == account) Notify.Quiet"),
    ("body: who is called by name hears no more than any", OUTGOING, "if (account in pings || reply?.senderAccount == account)", "if (reply?.senderAccount == account)"),
    ("body: who is answered hears no more than any", OUTGOING, "if (account in pings || reply?.senderAccount == account)", "if (account in pings)"),
    ("body: one call is for all", OUTGOING, "if (account in pings || ", "if (pings.isNotEmpty() || "),
    ("body: a group's name keeps the old commit", OUTGOING, "if (body !is Body.GroupMeta || body.commit == hash) return", "if (bytes.isNotEmpty()) return"),
    ("body: whoever made it can change it", OUTGOING, "val bytes = body.clone()", "val bytes = body"),
    ("body: whoever seals it can change it", OUTGOING, "return bytes.clone()", "return bytes"),
    ("body: whoever called by name can change it", OUTGOING, "java.util.Set.copyOf(pings))", "pings)"),
    ("body: an id without a time", OUTGOING, "?: refuse(OutgoingError.ClientID)", "?: 0uL"),
    ("body: of any size", OUTGOING, "bytes.size !in 1..MessagesRules.maxBodyBytes", "bytes.isEmpty()"),
    ("body: an empty one", OUTGOING, "bytes.size !in 1..MessagesRules.maxBodyBytes", "bytes.size > MessagesRules.maxBodyBytes"),
    ("body: a countdown goes out", OUTGOING, "listOf(CountdownBody.MEMBER, ", "listOf("),
    ("body: a change of one goes out", OUTGOING, "CountdownBody.CHANGE, ", ""),
    ("body: an answer goes out", OUTGOING, ", CountdownBody.ANSWER)", ")"),
    ("body: a reaction answers a message", OUTGOING, "(reply != null || pings.isNotEmpty())", "pings.isNotEmpty()"),
    ("body: a reaction calls somebody", OUTGOING, "(reply != null || pings.isNotEmpty())", "reply != null"),
    ("body: an unsend without a place", OUTGOING, "            if (read is Body.Unsend && read.targetSeq == 0uL) refuse(OutgoingError.Target)\n", ""),
    ("body: a typing sign is a bundle", OUTGOING, "BodyKind.Typing, BodyKind.Resend -> refuse(OutgoingError.Kind)", "BodyKind.Typing, BodyKind.Resend -> EnvelopeClass.Control"),
    ("body: a kind that nobody knows", OUTGOING, "else if (isForTeam(json)) EnvelopeClass.Control else refuse(OutgoingError.Kind)", "else EnvelopeClass.Control"),
    ("body: a scanned code is no message", OUTGOING, "if (Met.nonce(json) != null) EnvelopeClass.Message", "if (Met.nonce(json) == null) EnvelopeClass.Message"),
    ("to: nobody is refused", OUTGOING, "if (!fits(read, envelopeClass, to))", "if (bytes.isEmpty() && !fits(read, envelopeClass, to))"),
    ("to: a reaction for one", OUTGOING, "body.kind?.isMessage == true && to is Recipients.One", "to is Recipients.One"),
    ("to: no copy for one", OUTGOING, "to == Recipients.Everyone || body.kind?.isMessage == true && to is Recipients.One", "to == Recipients.Everyone"),
    ("to: a setting for others", OUTGOING, "EnvelopeClass.SelfCopy -> to == Recipients.Own", "EnvelopeClass.SelfCopy -> to != Recipients.Everyone"),
    ("to: a question for all", OUTGOING, "BodyKind.ResendRequest, null -> to is Recipients.One", "BodyKind.ResendRequest, null -> to is Recipients.One || to == Recipients.Members"),
    ("to: how far one has read is for all", OUTGOING, "if ((body as Body.Receipt).seq != null) to is Recipients.Others", "if ((body as Body.Receipt).seq != null) to != Recipients.Everyone && to != Recipients.Own"),
    ("to: what came is for the others", OUTGOING, "to is Recipients.Others else to is Recipients.One", "to is Recipients.Others else to is Recipients.One || to is Recipients.Others"),
    ("to: an edit for the own devices alone", OUTGOING, "else -> to == Recipients.Members ||", "else -> to == Recipients.Own || to == Recipients.Members ||"),
    ("to: an edit names who is left out", OUTGOING, "else -> to == Recipients.Members ||", "else -> to == Recipients.Everyone || to == Recipients.Members ||"),
    ("to: whoever asks can change them", OUTGOING, "java.util.Set.copyOf(accounts)", "accounts"),
    ("to: one prints", OUTGOING, '        override fun toString() = "One"\n', ""),
    ("plan: it seals for a chat that does not hold", PLANNER, "SendRefusal.CannotVerify -> return CannotSend.CannotVerify", "SendRefusal.CannotVerify -> Unit"),
    ("plan: it seals for one that this account left", PLANNER, "SendRefusal.NotMember -> return CannotSend.NotMember", "SendRefusal.NotMember -> Unit"),
    ("plan: one who left gets it", PLANNER, "(to.account == facts.own || state.role(to.account) == null)", "to.account == facts.own"),
    ("plan: this account is another", PLANNER, "(to.account == facts.own || state.role(to.account) == null)", "state.role(to.account) == null"),
    ("plan: a missing prekey leaves somebody out", PLANNER, "        if (audience.waiting.isNotEmpty()) return BundlePlan.WaitForPrekey(audience.waiting)\n", ""),
    ("plan: a chat of two goes without the other", PLANNER, "audience.excluded.isNotEmpty() && outgoing.to == Recipients.Everyone && facts.chain.kind", "audience.excluded.size > 99 && outgoing.to == Recipients.Everyone && facts.chain.kind"),
    ("plan: an edit waits for a key", PLANNER, "outgoing.to == Recipients.Everyone && facts.chain.kind == ConversationKind.Dm", "facts.chain.kind == ConversationKind.Dm"),
    ("plan: a group waits for a key", PLANNER, " && facts.chain.kind == ConversationKind.Dm) return", ") return"),
    ("plan: who is left out gets it", PLANNER, "audience.targets.filter { it.account !in left }", "audience.targets"),
    ("plan: this account is left out", PLANNER, "leaving.intersect(members.toSet()) - facts.own", "leaving.intersect(members.toSet())"),
    ("plan: a stranger is left out", PLANNER, "leaving.intersect(members.toSet()) - facts.own", "leaving - facts.own"),
    ("plan: nobody gets it", PLANNER, "        if (targets.isEmpty()) return BundlePlan.Never(CannotSend.NoDevices)\n", ""),
    ("plan: who has a new key is not named", PLANNER, "audience.excluded + left", "left.toList()"),
    ("plan: who is left out is not named", PLANNER, "audience.excluded + left", "audience.excluded"),
    ("plan: one is named twice", PLANNER, "excluded.distinct().sorted()", "excluded.sorted()"),
    ("plan: they are named in any order", PLANNER, "excluded.distinct().sorted()", "excluded.distinct()"),
    ("plan: an edit names somebody", PLANNER, "            else -> emptyList()\n", "            else -> audience.excluded\n"),
    ("plan: a receipt for this account", PLANNER, "it != facts.own && it in to.accounts", "it in to.accounts"),
    ("plan: a receipt for who came later", PLANNER, " && it in to.accounts", ""),
    ("plan: a receipt for who is blocked", PLANNER, " && it !in facts.blocked", ""),
    ("copy: the own devices do not get it", PLANNER, "if (isMessage) listOf(facts.own, to.account) else listOf(to.account)", "listOf(to.account)"),
    ("copy: an edit is one", PLANNER, "?.account?.takeIf { outgoing.isMessage }", "?.account"),
    ("copy: it goes without a reader who has a new key", PLANNER, "(copyTo in audience.excluded || copyTo in left)", "copyTo in left"),
    ("copy: it goes without a reader who is left out", PLANNER, "(copyTo in audience.excluded || copyTo in left)", "copyTo in audience.excluded"),
    ("copy: it goes to the own phones alone", PLANNER, "copyTo != null && audience.targets.none { it.account == copyTo }", "copyTo != null && audience.targets.isEmpty()"),
    ("copy: it waits for an account that is gone", PLANNER, "if (facts.trust(copyTo)?.deleted == true) BundlePlan.Never(CannotSend.RecipientLeft) else ", ""),
    ("copy: it names its reader", PLANNER, "it != copyTo && it != facts.own", "it != facts.own"),
    ("copy: it names this account", PLANNER, "it != copyTo && it != facts.own", "it != copyTo"),
    ("team: its words go to anybody", PLANNER, "        if (outgoing.isForTeam && (to as? Recipients.One)?.account != facts.team?.account) return CannotSend.PlainTeam\n", ""),
    ("team: any key that is pinned", PLANNER, "!facts.team.isPinned(facts.trust)", "facts.team.key == null"),
    ("team: no key is one", PLANNER, "key != null && trust(account)", "trust(account)"),
    ("team: its key stops what is not for it", PLANNER, "facts.team.account in members && ", ""),
    ("team: a group with it is its chat", PLANNER, "state.kind == ConversationKind.Dm && facts.team", "facts.team"),
    ("team: it takes messages", PLANNER, "(outgoing.isMessage || outgoing.body.kind == BodyKind.Edit", "(outgoing.body.kind == BodyKind.Edit"),
    ("team: it takes edits", PLANNER, "outgoing.body.kind == BodyKind.Edit || ", ""),
    ("team: it takes reactions", PLANNER, " || outgoing.body.kind == BodyKind.Reaction)", ")"),
    ("prekey: the server's time says nothing", PLANNER, "facts.serverNowMs ?: facts.nowMs", "facts.nowMs"),
    ("prekey: a clock that is slow has no time", PLANNER, ", MessagesRules.prekeyClockAllowanceMs)", ", 0u)"),
    ("prekey: the server's time takes somebody away", PLANNER, "(first.audience.targets + second.audience.targets)", "second.audience.targets"),
    ("prekey: the server's time is asked about all", PLANNER, "AudiencePlanner.plan(first.audience.waiting, ", "AudiencePlanner.plan(members, "),
    ("prekey: who still waits is forgotten", PLANNER, "first.audience.excluded, second.audience.waiting))", "first.audience.excluded, emptyList()))"),
    ("prekey: who has a new key is forgotten", PLANNER, "first.audience.excluded, second.audience.waiting))", "emptyList(), second.audience.waiting))"),
    ("seal: the own copy is a message", SEALER, "if (isOwn) EnvelopeClass.SelfCopy else outgoing.envelopeClass", "outgoing.envelopeClass"),
    ("seal: the own devices are told", SEALER, "if (isOwn) Notify.None else outgoing.notifyFor(target.account)", "outgoing.notifyFor(target.account)"),
    ("seal: the reply is lost", SEALER, "outgoing.reply, body.size.toUInt()", "null, body.size.toUInt()"),
    ("seal: the unsend's place is lost", SEALER, "outgoing.retractSeq, plan.excluded", "null, plan.excluded"),
    ("seal: nobody is named", SEALER, "outgoing.retractSeq, plan.excluded", "outgoing.retractSeq, emptyList()"),
    ("seal: the request has another hash", SEALER, '"hash" to jsonOf(hash)', '"hash" to jsonOf(input.membershipHash)'),
    ("seal: the request can be changed", SEALER, "get() = json.clone()", "get() = json"),
    ("seal: it prints", SEALER, '    override fun toString() = "SealedBundle"\n', ""),
]

# The tests of each file's rules: only their assertions count (scripts/lib/mutants.py).
TESTS = {OUTGOING: {"OutgoingTests", "BundleTests"}, PLANNER: {"BundleTests"}, SEALER: {"BundleTests"}}

if __name__ == "__main__":
    sys.exit(mutants.main("messages-outgoing-mutants", BREAKS, TESTS, module="core/messages-core"))
