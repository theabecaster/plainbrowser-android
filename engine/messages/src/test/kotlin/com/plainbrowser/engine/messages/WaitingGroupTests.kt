package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.Body
import com.plainbrowser.core.messagescore.BodyEncoder
import com.plainbrowser.core.messagescore.EnvelopeClass
import com.plainbrowser.core.messagescore.Notify
import com.plainbrowser.core.messagescore.SignedCommit
import com.plainbrowser.core.sqlite.DatabaseException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * A group that waits, in every order that the protocol allows: what the server sends of the group keeps its order, and the deletion, the list of whoever speaks and the commit that could not be
 * read come anywhere between. Judged by what a person may read at the end, and by what lies in the files.
 */
internal class WaitingGroupTests : RowsCase() {
    private enum class Step {
        /** This account is put in. */
        Invited,
        /** The group is given a name, and somebody says something there. */
        Said,
        Removed, Readmitted,
        /** Something is said after all that. */
        SaidLater,
        /** The list that names the device of whoever speaks. */
        List,
        /** The server's commits can be read from now on. */
        Readable,
        DeletedHere, DeletedElsewhere,
    }

    /** What happens to the rows of a step, and to all that is asked with them, before they come once more. */
    private enum class Trouble { NoNetwork, FullDisk, /** The server gives the same rows again, in a queue that began anew. */ NewQueue }

    private class Case(val order: List<Step>, val areLost: Boolean = false, val trouble: Trouble? = null, val at: Int = -1) {
        override fun toString() = "$order${if (areLost) ", the commits' rows lost" else ""}${if (trouble != null) ", $trouble at ${order[at]}" else ""}"
    }

    /** [rows] in their order, with [free] at every place between them. */
    private fun orders(rows: List<Step>, free: List<Step>): List<List<Step>> =
        free.fold(listOf(rows)) { all, step -> all.flatMap { order -> (0..order.size).map { order.take(it) + step + order.drop(it) } } }

    @Test fun inEveryOrderOnlyWhatMayBeReadIsThere() {
        val all = listOf(Step.Invited, Step.Said, Step.Removed, Step.Readmitted, Step.SaidLater)
        val waits = listOf(Step.List, Step.Readable)
        val deletions = listOf(Step.DeletedHere, Step.DeletedElsewhere)
        val cases = buildList {
            for (deletion in deletions) {
                // The rows of the two commits are gone at the server, and only the last message shows them.
                for (areLost in listOf(false, true)) orders(all, waits + deletion).forEach { add(Case(it, areLost)) }
                orders(all.take(3), waits + deletion).forEach { add(Case(it)) }
            }
            orders(listOf(Step.Invited, Step.Said, Step.SaidLater), waits + deletions).forEach { add(Case(it)) }
            // What was said comes before the invitation too, and each step fails once.
            for (rows in listOf(listOf(Step.Invited, Step.Said, Step.SaidLater), listOf(Step.Said, Step.Invited, Step.SaidLater))) for (order in orders(rows, waits)) {
                add(Case(order))
                for (trouble in Trouble.entries) for (at in order.indices) add(Case(order, trouble = trouble, at = at))
            }
            // Nobody deletes a group on another phone before this account is in it.
        }.filter { case -> case.order.indexOf(Step.DeletedElsewhere).let { it < 0 || it > case.order.indexOf(Step.Invited) } }
        val wrong = cases.parallelStream().map { case ->
            val said = try { wrong(case) } catch (error: Throwable) { listOf("$error") }
            said.map { "$case: $it" }
        }.toList().flatten()
        assertEquals(0, wrong.size, "of ${cases.size}: " + wrong.sortedBy { it.length }.take(12).joinToString("\n", "\n"))
    }

    private fun wrong(case: Case): List<String> {
        val (order, areLost) = case.order to case.areLost
        val wrong = ArrayList<String>()
        world {
            put(ana.head); put(ben.head)
            val other = group()
            put(other, other.create(1, ana, me, ben))
            put(me.publish(adding = 1)); reads()
            val known = ana.newest
            val list = ana.publish(adding = 1)
            ana.lists.removeLast()
            val new = list.list.devices.last().deviceID
            val chat = group(51)
            val _ = chat.create(1, ana, ben)
            cuts["${chat.id.uuidString}/commits"] = { it.unread(0) }
            // The server made it before anything was said to this account, also when its row comes later.
            val invitation = chat.invite(2, ana, me, device = known)
            fun row(commit: SignedCommit) { if (!areLost) put(chat, commit) }

            /** The last place that this phone was sent, and the last one that the server gave. */
            var here = 0
            var there = 0
            /** Up to where the group was deleted. */
            var deleted = 0
            var beganBefore = true
            var isIn = false
            var wasOut = false
            /** The rows of its commits may be gone when something is said after all. Then that waits, and the group begins with its next commit. */
            var isKnown = true
            suspend fun state() = number("state", chat)
            suspend fun words() = db.read { it.texts("SELECT body FROM message WHERE body IS NOT NULL") }
            for ((n, step) in order.withIndex()) {
                val before = sent.size
                when (step) {
                    Step.Invited -> { put(chat, invitation); there = maxOf(there, 2); here = maxOf(here, 2); isIn = true }
                    Step.Said -> {
                        val _ = says(chat, ana, BodyEncoder.groupMeta(chat.commits.last().second.commitHash, Body.GroupChange.Name("secretname", null)), 3, kind = EnvelopeClass.Control, notify = Notify.None, device = new)
                        val _ = says(chat, ana, BodyEncoder.text("firstword"), 4, device = new)
                        there = 4; here = 4
                    }
                    Step.Removed -> { beganBefore = state() != null; row(chat.remove(5, ana, me, device = known)); there = 5; if (!areLost) here = 5; isIn = false; wasOut = true }
                    Step.Readmitted -> { row(chat.invite(6, ana, me, device = known)); there = 6; if (!areLost) here = 6; isIn = true }
                    Step.SaidLater -> { isKnown = Step.Removed !in order || state() != null || count("held_commit") != 0L; val _ = says(chat, ana, BodyEncoder.text("laterword"), 7, device = new); there = 7; here = 7 }
                    Step.List -> { ana.lists += list; put(list) }
                    Step.Readable -> cuts.clear()
                    Step.DeletedHere -> if (state().let { it != null && it != ChatState.DELETED }) {
                        val id = checkNotNull(number("id", chat))
                        db.write(Write.WIPING) { val _ = StoreLedger(it, id, own, bodies, clock).deleteConversation(account(77)) }
                        deleted = maxOf(deleted, here)
                    }
                    Step.DeletedElsewhere -> {
                        val _ = says(other, me, BodyEncoder.syncDelete(chat.id, there.toULong(), account(78)), 20, kind = EnvelopeClass.SelfCopy, notify = Notify.None, device = me.newest)
                        deleted = maxOf(deleted, there)
                    }
                }
                if (n == case.at) when (case.trouble) {
                    Trouble.NoNetwork -> { fails["conversations"] = noNetwork; fails["accounts"] = noNetwork; val _ = read(); fails.clear() }
                    Trouble.FullDisk -> {
                        write("CREATE TRIGGER no BEFORE UPDATE OF queue_committed ON account BEGIN SELECT RAISE(ABORT, 'full'); END")
                        try { val _ = read() } catch (_: DatabaseException) {}
                        write("DROP TRIGGER no")
                    }
                    Trouble.NewQueue -> {
                        fails["conversations"] = noNetwork; val _ = read(); fails.clear()
                        val rows = sent.drop(before)
                        queueBeginsAnew()
                        for (row in rows) sent += row.replaceFirst(Regex("\"q\":\\d+"), "\"q\":${++last}")
                    }
                    null -> {}
                }
                reads()
                if (deleted >= 4 && isInAFile("firstword")) wrong += "after $step the first word is in a file"
                if (deleted >= 3 && isInAFile("secretname")) wrong += "after $step the name is in a file"
                if (deleted >= 7 && isInAFile("laterword")) wrong += "after $step the later word is in a file"
            }
            reads(); starts(); reads()
            val words = words()
            val title = db.read { it.texts("SELECT title FROM conversation WHERE server_id = '${chat.id.uuidString}' AND title IS NOT NULL") }.singleOrNull()
            fun same(what: String, expected: Any?, actual: Any?) { if (expected != actual) wrong += "$what: $actual and not $expected" }
            if (deleted >= 4) same("the first word", false, "firstword" in words)
            // One that a group could not begin with before this account was out of it is nobody's loss: the server shows it to members only.
            else if (beganBefore) same("the first word", true, "firstword" in words)
            same("the later word", Step.SaidLater in order && isKnown && deleted < 7, "laterword" in words)
            val waits = Step.SaidLater in order && !isKnown && deleted < 7
            same("the name", if (deleted == 0 && !wasOut) "secretname" else null, title)
            // What was said in a group that did not begin has its own time.
            val restWaits = Step.Said in order && deleted < 4 && state() == null
            for ((word, isThere) in listOf("firstword" to ("firstword" in words || restWaits), "laterword" to ("laterword" in words || waits), "secretname" to (title != null || restWaits))) same("$word in a file", isThere, isInAFile(word))
            same("what waits", (if (waits) 1L else 0L) + (if (restWaits) 2L else 0L) to 0L, count("held_envelope") to count("held_commit"))
            val isShown = isIn && isKnown && ((if (wasOut) 6 else 2) > deleted || "firstword" in words || "laterword" in words)
            same("the group in the list", isShown, state().let { it == ChatState.ACTIVE || it == ChatState.REQUEST })
        }
        return wrong
    }
}
