package com.plainbrowser.engine.messages

import com.plainbrowser.engine.messages.CountdownAnswer.CANNOT
import com.plainbrowser.engine.messages.CountdownAnswer.IN
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OwedWorkTests {
    private val folder: File = Files.createTempDirectory("owed").toFile()
    private val world = runBlocking { World(folder).open().apply { store.signIn(ME) } }
    private val owed get() = world.owed

    @AfterEach fun close() { runBlocking { world.store.close() }; folder.deleteRecursively() }

    private fun test(body: suspend World.() -> Unit) = runBlocking { world.body() }
    private suspend fun World.reply(id: String = "a", ref: String = REF, hasNetwork: Boolean = true, target: OwedAccount = ME) = owed.keepReply(target, ref, "words $id", id, hasNetwork)
    private suspend fun World.answer(answer: CountdownAnswer = IN, id: String = "t") = owed.keepAnswer(ME, KEY, answer, id)
    private suspend fun World.chatArrives() = store.addChat(REF, KnownChat(CHAT, false))
    private suspend fun World.countdownArrives(isOver: Boolean = false, isOwn: Boolean = false) = store.addCountdown(KEY, KnownCountdown(CHAT, isOver, isOwn))
    private suspend fun <T> World.rows(read: (OwedRows) -> T) = store.transaction(read)

    // Replies

    @Test fun aReplyToAKnownChatIsAMessageAtOnce() = test {
        chatArrives()
        assertEquals(Kept.Waiting(OwedJob.OUTBOX), reply(hasNetwork = false))
        work(OwedJob.OUTBOX)
        assertEquals(listOf("a chat-1 words a"), seen("sent"))
        assertEquals(emptyList<String>(), seen("read"), "a known chat needs no read")
        assertEquals(emptyList<String>(), seen("row"))
    }

    @Test fun aReplyToPlainTeamIsAlwaysADraft() = test {
        store.addChat(REF, KnownChat(CHAT, true))
        assertEquals(Kept.Draft, reply())
        // Known only after the read.
        onRead = { store.addChat("ref-2", KnownChat("team", true)); true }
        assertEquals(Kept.Waiting(OwedJob.SETTLE), reply("b", "ref-2"))
        work(OwedJob.SETTLE)
        assertEquals(mapOf(CHAT to "words a", "team" to "words b"), store.drafts())
        assertEquals(listOf("a", "b"), seen("row"))
        start()
        assertEquals(emptyList<String>(), seen("sent"))
        assertEquals(emptyList<WaitingReply>(), rows { it.replies() })
    }

    @Test fun oneReadBringsTheChatAndTheReplyGoes() = test {
        reply(); reply("b")
        onRead = { chatArrives(); true }
        work(OwedJob.SETTLE)
        assertEquals(1, seen("read").size, "one read for both")
        assertEquals(listOf("a chat-1 words a", "b chat-1 words b"), seen("sent"))
        assertEquals(emptyList<String>(), seen("row"))
    }

    @Test fun offlineItIsADraftAtOnceAndStaysOne() = test {
        assertEquals(Kept.Draft, reply(hasNetwork = false))
        assertEquals(listOf("a"), seen("row"))
        chatArrives()
        start(); start()
        assertEquals(emptyList<String>(), seen("sent"))
        assertEquals(listOf("a"), seen("row"), "said once")
        assertEquals(mapOf(CHAT to "words a"), store.drafts(), "there once")
    }

    @Test fun aReadThatFailsOrBringsNoChatUsesTheTryUp() = test {
        var at = 0
        onRead = { if (at++ == 0) throw IOException("no network") else true }
        reply(); work(OwedJob.SETTLE)
        reply("b"); work(OwedJob.SETTLE)
        chatArrives()
        start()
        assertEquals(emptyList<String>(), seen("sent"))
        assertEquals(listOf("a", "b"), seen("row"))
    }

    @Test fun theWindowIsSixtySecondsToTheNanosecond() = test {
        onRead = { chatArrives(); true }
        reply("late")
        wait(60.seconds + 1.nanoseconds)
        work(OwedJob.SETTLE)
        assertEquals(0, seen("read").size, "no read after the window")
        assertEquals(listOf("late"), seen("row"))
        reply("intime", "ref-3")
        onRead = { store.addChat("ref-3", KnownChat("chat-3", false)); true }
        wait(60.seconds)
        work(OwedJob.SETTLE)
        assertEquals(listOf("intime chat-3 words intime"), seen("sent"))
    }

    /** Also when the chat is there by then, and when the new start has run for longer than the old one. */
    @Test fun afterARestartOfThePhoneNothingIsRead() = test {
        reply("a"); time = BootTime(time.elapsed + 1.seconds, 8)
        chatArrives()
        work(OwedJob.SETTLE)
        reply("b", "ref-2"); time = BootTime(time.elapsed + 1.seconds, null)
        work(OwedJob.SETTLE)
        reply("c", "ref-3")
        work(OwedJob.SETTLE)
        assertEquals(emptyList<String>(), seen("read") + seen("sent"))
        assertEquals(listOf("a", "b", "c"), seen("row"))
    }

    @Test fun theWallClockDecidesNothing() = test {
        onRead = { chatArrives(); true }
        reply(); wall += 1.days
        work(OwedJob.SETTLE)
        reply("b", "ref-2"); wall -= 3.days
        onRead = { store.addChat("ref-2", KnownChat("chat-2", false)); true }
        work(OwedJob.SETTLE)
        assertEquals(listOf("a chat-1 words a", "b chat-2 words b"), seen("sent"))
    }

    /** A newer work took its place while it read. The one try goes on, and the newer work finds what came of it. */
    @Test fun aStoppedWorkEndsTheTryItBegan() = test {
        val reading = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        onRead = { reading.complete(Unit); answer.await(); chatArrives(); true }
        reply()
        coroutineScope {
            val first = launch { owed.settleReplies() }
            reading.await()
            first.cancel()
            val second = async { owed.settleReplies() }
            yield()
            answer.complete(Unit)
            assertEquals(true, second.await(), "the outbox has it")
        }
        assertEquals(1, seen("read").size)
        work(OwedJob.OUTBOX)
        assertEquals(listOf("a chat-1 words a"), seen("sent"))
    }

    @Test fun aStoppedWorkSendsTheMessageItBeganAndNoOther() = test {
        chatArrives(); reply("a"); reply("b")
        val sending = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        onSend = { sending.complete(Unit); answer.await() }
        coroutineScope {
            val first = launch { owed.runOutbox() }
            sending.await()
            first.cancel()
            answer.complete(Unit)
        }
        assertEquals(listOf("a chat-1 words a"), seen("sent"))
        assertEquals(listOf("b"), rows { it.outbox() }.map { it.id })
        work(OwedJob.OUTBOX)
        assertEquals(listOf("a chat-1 words a", "b chat-1 words b"), seen("sent"))
    }

    @Test fun aWorkerOfThisProcessDoesWhatItsStartFound() {
        assertEquals(listOf(OwedJob.OUTBOX, OwedJob.LATER), OwedJob.entries.filter { it.isDoneBy(setOf(OwedJob.LATER)) })
        assertEquals(listOf(OwedJob.OUTBOX), OwedJob.entries.filter { it.isDoneBy(setOf(OwedJob.OUTBOX)) })
        assertEquals(listOf(OwedJob.SETTLE), OwedJob.entries.filter { it.isDoneBy(setOf(OwedJob.SETTLE)) })
        assertEquals(emptyList<OwedJob>(), OwedJob.entries.filter { it.isDoneBy(emptySet()) })
    }

    @Test fun aDraftGoesAfterThirtyDaysOrIntoItsChat() = test {
        reply(hasNetwork = false)
        nextDays(29); start()
        assertEquals(1, rows { it.replies() }.size)
        nextDays(1); start()
        chatArrives(); start()
        assertEquals(emptyMap<String, String>(), store.drafts())
        reply("b", "ref-2", hasNetwork = false); reply("c", "ref-2", hasNetwork = false)
        store.addChat("ref-2", KnownChat("chat-2", false))
        owed.adoptDrafts(); owed.adoptDrafts()
        assertEquals(mapOf("chat-2" to "words b\nwords c"), store.drafts())
    }

    @Test fun theRowIsOwedUntilItStandsOrTheChatWasOpened() = test {
        canShow = false
        reply(hasNetwork = false); reply("b", "ref-2", hasNetwork = false)
        chatArrives(); owed.adoptDrafts()
        assertEquals(listOf(ReplyState.IN_CHAT, ReplyState.DRAFT), rows { it.replies() }.map { it.state })
        owed.chatOpened(REF)
        canShow = true
        start(); start()
        assertEquals(listOf("b"), seen("row"))
        assertEquals(listOf("b"), rows { it.replies() }.map { it.id })
    }

    // Answers

    @Test fun anAnswerIsJudgedAfterAReadLaterThanTheTap() = test {
        countdownArrives()
        assertEquals(Kept.Waiting(OwedJob.OUTBOX), answer())
        onRead = { countdownArrives(isOver = true); true }
        work(OwedJob.OUTBOX)
        assertEquals(emptyList<String>(), seen("sent"), "a cancel waited in the queue")
        assertEquals(emptyList<WaitingTap>(), rows { it.taps() })
    }

    @Test fun oneReadJudgesAllAndASecondIsNotNeeded() = test {
        countdownArrives()
        answer(id = "t"); answer(CANNOT, "u")
        canSend = false
        work(OwedJob.OUTBOX)
        canSend = true
        work(OwedJob.OUTBOX)
        assertEquals(1, seen("read").size)
        assertEquals(listOf("t chat-1 countdown-1=IN", "u chat-1 countdown-1=CANNOT"), seen("sent"))
    }

    @Test fun anAnswerWithoutItsMessageStaysAndHoldsNobodyUp() = test {
        chatArrives()
        answer(); reply()
        assertTrue(owed.runOutbox(), "it asks for another run")
        assertEquals(listOf("a chat-1 words a"), seen("sent"))
        countdownArrives()
        start()
        assertEquals(listOf("a chat-1 words a", "t chat-1 countdown-1=IN"), seen("sent"))
    }

    @Test fun aReadThatFailsJudgesNothing() = test {
        countdownArrives(); answer()
        onRead = { false }
        assertTrue(owed.runOutbox())
        onRead = { throw IOException("gone") }
        assertTrue(owed.runOutbox())
        assertEquals(emptyList<String>(), seen("sent"))
        onRead = { true }
        assertEquals(false, owed.runOutbox())
        assertEquals(1, seen("sent").size)
    }

    @Test fun anOwnCountdownTakesNoAnswer() = test {
        countdownArrives(isOwn = true); answer(); work(OwedJob.OUTBOX)
        assertEquals(emptyList<String>(), seen("sent"))
        assertEquals(emptyList<WaitingTap>(), rows { it.taps() })
    }

    @Test fun aCountdownKnownToBeOverKeepsNothing() = test {
        countdownArrives(isOver = true)
        assertEquals(Kept.Over, answer())
        assertEquals(emptyList<WaitingTap>(), rows { it.taps() })
    }

    @Test fun cannotTakesTheReminderAwayInTheSameCommit() = test {
        store.addDeadline(KEY); store.addDeadline("other")
        answer(IN)
        assertEquals(2, store.deadlines().size)
        answer(CANNOT, "u")
        assertEquals(listOf("other"), store.deadlines())
    }

    /** Nobody has looked for a cancel that came with it. A slow read says as little about it as a whole one. */
    @Test fun anAnswerTappedDuringTheReadWaitsForTheNext() = test {
        countdownArrives(); answer()
        onRead = { answer(id = "u"); true }
        assertTrue(owed.runOutbox(), "it asks for another run")
        assertEquals(listOf("t chat-1 countdown-1=IN"), seen("sent"))
        onRead = { countdownArrives(isOver = true); true }
        assertEquals(false, owed.runOutbox())
        assertEquals(1, seen("sent").size, "the cancel waited in the queue")
    }

    /** Its countdown reached zero on this phone, and an extension waits in the queue behind what that read has fetched. */
    @Test fun anAnswerTappedDuringAReadIsNotDroppedByIt() = test {
        for (hasFailed in listOf(false, true)) {
            val key = "countdown $hasFailed"
            answer(id = "first $hasFailed")
            onRead = {
                store.addCountdown(key, KnownCountdown(CHAT, isOver = false, isOwn = false))
                owed.keepAnswer(ME, key, IN, "second $hasFailed")
                store.addCountdown(key, KnownCountdown(CHAT, isOver = true, isOwn = false))
                if (hasFailed) throw IOException("no network") else true
            }
            assertEquals(true, owed.runOutbox())
            onRead = { store.addCountdown(key, KnownCountdown(CHAT, isOver = false, isOwn = false)); countdownArrives(); true }
            assertEquals(false, owed.runOutbox(isLater = true))
            assertTrue("second $hasFailed chat-1 $key=IN" in seen("sent"), "${seen("sent")}")
        }
    }

    @Test fun aSlowReadJudgesWhatWasTappedBeforeIt() = test {
        store.close(); readLimit = 1.seconds; open()
        countdownArrives(); answer()
        onRead = { answer(id = "u"); awaitCancellation() }
        assertTrue(owed.runOutbox())
        assertEquals(listOf("t chat-1 countdown-1=IN"), seen("sent"))
        assertEquals(listOf("u"), rows { it.taps() }.map { it.id })
    }

    /** The countdown ends while its answer waits for the server. The message behind it goes. */
    @Test fun anAnswerPastTheEndIsDroppedWhenItIsAboutToLeave() = test {
        chatArrives(); countdownArrives(); answer(); reply()
        canSend = false
        assertTrue(owed.runOutbox())
        countdownArrives(isOver = true)
        canSend = true
        assertEquals(false, owed.runOutbox())
        assertEquals(listOf("a chat-1 words a"), seen("sent"))
        assertEquals(emptyList<OutboxMessage>(), rows { it.outbox() })
    }

    /** It ends while the sender seals. */
    @Test fun anAnswerIsLookedAtOnceMoreRightBeforeItLeaves() = test {
        chatArrives(); countdownArrives(); answer(); reply()
        onSend = { if (it == "t") countdownArrives(isOver = true) }
        assertEquals(false, owed.runOutbox())
        assertEquals(listOf("a chat-1 words a"), seen("sent"))
    }

    /** The first whole read came before the server had the countdown's message. */
    @Test fun aCountdownThatComesWithALaterReadIsAnswered() = test {
        answer()
        assertTrue(owed.runOutbox())
        assertTrue(owed.runOutbox())
        assertEquals(1, seen("read").size, "no read more than the first at once")
        onRead = { countdownArrives(); true }
        assertEquals(false, owed.runOutbox(isLater = true))
        assertEquals(listOf("t chat-1 countdown-1=IN"), seen("sent"))
    }

    /** By then every countdown is over, so nobody waits for its message for ever. */
    @Test fun anAnswerWhoseCountdownNeverComesGoesWithTheLongestCountdown() = test {
        answer()
        wait(4.hours + 15.minutes - 1.nanoseconds); owed.scan { }
        assertEquals(1, rows { it.taps() }.size)
        wait(1.nanoseconds)
        assertEquals(false, owed.runOutbox(isLater = true))
        assertEquals(emptyList<WaitingTap>(), rows { it.taps() })
        assertEquals(0, seen("read").size)
        // Without a network only the scan runs.
        answer(id = "u"); wait(5.hours)
        val asked = mutableListOf<OwedJob>()
        owed.scan { asked += it }
        assertEquals(emptyList<OwedJob>(), asked)
        assertEquals(emptyList<WaitingTap>(), rows { it.taps() })
    }

    /** No read ever succeeds. Without this the answer would be tried for ever. */
    @Test fun anAnswerThatNoReadCanJudgeGoesWithItsCountdown() = test {
        countdownArrives(); answer()
        onRead = { throw IOException("no server") }
        assertEquals(OwedEnd.Again, owed.run(OwedJob.LATER, isFound = false))
        assertEquals(1, rows { it.taps() }.size)
        countdownArrives(isOver = true)
        assertEquals(OwedEnd.Done, owed.run(OwedJob.LATER, isFound = false))
        assertEquals(emptyList<WaitingTap>(), rows { it.taps() })
    }

    @Test fun anAnswerThatNoReadCanJudgeGoesWithTheLongestCountdownToo() = test {
        countdownArrives(); answer()
        onRead = { throw IOException("no server") }
        wait(4.hours + 15.minutes)
        assertEquals(OwedEnd.Done, owed.run(OwedJob.LATER, isFound = false))
        assertEquals(emptyList<WaitingTap>(), rows { it.taps() })
    }

    /** The phone thinks it is over, and 5 more minutes wait in the queue: the read is asked first. */
    @Test fun anExtensionThatWaitsInTheQueueSavesTheAnswer() = test {
        countdownArrives(); answer(); countdownArrives(isOver = true)
        owed.scan { }
        onRead = { countdownArrives(isOver = false); true }
        assertEquals(OwedEnd.Done, owed.run(OwedJob.OUTBOX, isFound = false))
        assertEquals(listOf("t chat-1 countdown-1=IN"), seen("sent"))
    }

    /** Nobody knows how long the phone was off: only the time since its start is certain. */
    @Test fun anAnswerIsNeverDroppedEarlyAfterARestartOfThePhone() = test {
        time = BootTime(10.hours, 7); answer()
        time = BootTime(4.hours, 8); wall += 3.days; owed.scan { }
        assertEquals(1, rows { it.taps() }.size)
        wait(15.minutes); owed.scan { }
        assertEquals(emptyList<WaitingTap>(), rows { it.taps() })
    }

    // Accounts, order, the scan

    /** They signed out while the sender sealed, and the store of that account is empty. */
    @Test fun nothingLeavesForAnAccountThatSignedOutAfterTheClaim() = test {
        chatArrives(); reply()
        // The sign-out was cut off before it emptied the store.
        onSend = { store.signIn(null) }
        owed.runOutbox()
        assertEquals(emptyList<String>(), seen("sent"))
        assertEquals(listOf("a"), rows { it.outbox() }.map { it.id })
    }

    /** An id is made once, so this cannot happen. Whoever reads the rules need not know that. */
    @Test fun aRowOfAnotherAccountIsNeverTakenForTheMessage() = test {
        chatArrives(); reply()
        val next = ME.copy(generation = 2)
        val replace: suspend () -> Unit = { store.signIn(next); store.transaction { rows -> rows.put(rows.outbox().single().copy(account = next, begun = 0)) } }
        onSend = { replace() }
        // The row of the next account is a message of its own, and goes as that.
        val asked = mutableListOf<String>()
        answers = { asked += it; Sending.NOT_NOW }
        owed.runOutbox()
        assertEquals(emptyList<String>(), asked)
        onSend = {}; answers = { store.transaction { rows -> rows.put(rows.outbox().single().copy(account = ME.copy(generation = 3))) }; Sending.SENT }
        owed.runOutbox()
        assertEquals(1, rows { it.outbox() }.size)
    }

    @Test fun aFailedSendBringsNothingBackAfterASignOut() = test {
        chatArrives(); reply()
        answers = { store.signIn(null); store.transaction { it.removeMessage("a") }; Sending.NOT_NOW }
        owed.runOutbox()
        assertEquals(emptyList<OutboxMessage>(), rows { it.outbox() })
        // The next account signed in meanwhile, and a sign-out that was cut off has left the row.
        store.signIn(ME); answers = { store.signIn(ME.copy(tag = "you")); Sending.REFUSED }
        reply("b")
        owed.runOutbox()
        assertEquals(listOf(false), rows { it.outbox() }.map { it.isRefused }, "nothing was written for the account that left")
    }

    /**
     * As on the iPhone (`drainDue`: "they never block regular messages"). An answer is a mark on its message, so nobody sees whether it left before or after a text;
     * a text that waits for it would be seen by everybody.
     */
    @Test fun aReplyNeverWaitsForAnAnswer() = test {
        chatArrives(); countdownArrives()
        // It was tapped during the read, so it waits for the next one.
        onRead = { answer(); reply("a"); true }
        answer(id = "first")
        owed.runOutbox()
        assertEquals(listOf("first chat-1 countdown-1=IN", "a chat-1 words a"), seen("sent"))
        // It was judged, and the server does not take it now.
        onRead = { true }
        answers = { if (it == "t") Sending.NOT_NOW else Sending.SENT }
        reply("b")
        assertTrue(owed.runOutbox())
        assertEquals("b chat-1 words b", seen("sent").last())
        assertEquals(listOf("t"), rows { it.outbox() }.map { it.id })
    }

    /** But an answer waits for the texts before it in its chat, and answers leave one at a time in the order they were tapped. */
    @Test fun anAnswerWaitsForWhatIsBeforeIt() = test {
        chatArrives(); countdownArrives(); store.addCountdown("other", KnownCountdown("chat-2", isOver = false, isOwn = false))
        reply("a"); answer(); owed.keepAnswer(ME, "other", IN, "u")
        answers = { if (it == "a") Sending.NOT_NOW else Sending.SENT }
        assertTrue(owed.runOutbox())
        assertEquals(emptyList<String>(), seen("sent"))
        answers = { Sending.SENT }
        assertEquals(false, owed.runOutbox())
        assertEquals(listOf("a", "t", "u"), seen("sent").map { it.substringBefore(' ') })
    }

    @Test fun aMessageThatAlwaysFailsHoldsItsOwnChatAlone() = test {
        chatArrives(); store.addChat("ref-2", KnownChat("chat-2", false))
        reply("a"); reply("b"); reply("c", ref = "ref-2")
        answers = { if (it == "a") throw IOException("too big for this network") else Sending.SENT }
        assertTrue(owed.runOutbox()); assertTrue(owed.runOutbox())
        assertEquals(listOf("c chat-2 words c"), seen("sent"))
        assertEquals(listOf("a", "b"), rows { it.outbox() }.map { it.id })
    }

    @Test fun whatTheServerRefusesIsKeptForThePersonAndHoldsNobodyUp() = test {
        chatArrives(); countdownArrives()
        reply("a"); answer(); reply("b")
        answers = { if (it == "b") Sending.SENT else Sending.REFUSED }
        assertEquals(false, owed.runOutbox(), "nothing is left to try")
        assertEquals(listOf("b chat-1 words b"), seen("sent"))
        // An answer is undone instead (MS-196).
        assertEquals(listOf("a" to true), rows { it.outbox() }.map { it.id to it.isRefused })
        val asked = mutableListOf<OwedJob>()
        owed.scan { asked += it }
        assertEquals(emptyList<OwedJob>(), asked)
    }

    @Test fun aSessionThatIsOverEndsTheRun() = test {
        chatArrives(); store.addChat("ref-2", KnownChat("chat-2", false))
        reply("a"); reply("b", ref = "ref-2")
        val asked = mutableListOf<String>()
        answers = { asked += it; Sending.STOPPED }
        assertEquals(OwedEnd.Done, owed.run(OwedJob.OUTBOX, isFound = false), "nothing would go, so nothing is asked for")
        assertEquals(OwedEnd.Done, owed.run(OwedJob.LATER, isFound = false), "one that waits already ends too")
        assertEquals(listOf("a", "a"), asked)
        assertEquals(listOf(0, 0), rows { it.outbox() }.map { it.begun })
        // The next start of Plain tries once, and whoever signs in or updates starts it.
        val jobs = mutableListOf<OwedJob>()
        owed.scan { jobs += it }
        assertEquals(listOf(OwedJob.OUTBOX), jobs)
        answers = { Sending.SENT }
        work(OwedJob.OUTBOX)
        assertEquals(2, seen("sent").size)
    }

    /** The receiver's time was up and the person was told so. They may write it again. */
    @Test fun whatWasSaidToHaveFailedIsNotStored() = test {
        chatArrives()
        val gate = object : KeepGate { var kept = 0; override fun mayKeep() = false; override fun kept() { kept++ } }
        assertEquals(Kept.TooLate, owed.keepReply(ME, REF, "words", "a", hasNetwork = true, gate))
        assertEquals(Kept.TooLate, owed.keepReply(ME, "ref-2", "words", "b", hasNetwork = false, gate))
        assertEquals(Kept.TooLate, owed.keepAnswer(ME, KEY, CANNOT, "t", gate))
        assertEquals(0, rows { it.replies().size + it.taps().size + it.outbox().size })
        assertEquals(0, gate.kept)
    }

    /** What a start of the process found stays that through every work it goes on to. */
    @Test fun aReplyThatAStartFoundLeavesTheGrownWaitAlone() = test {
        canSend = false
        onRead = { chatArrives(); true }
        reply()
        assertEquals(OwedEnd.Then(OwedJob.OUTBOX, isFound = true), owed.run(OwedJob.SETTLE, isFound = true))
        assertEquals(OwedEnd.Then(OwedJob.LATER, isFound = true), owed.run(OwedJob.OUTBOX, isFound = true))
        assertEquals(OwedEnd.Then(OwedJob.OUTBOX, isFound = false), owed.run(OwedJob.SETTLE, isFound = false))
        assertEquals(OwedEnd.Again, owed.run(OwedJob.LATER, isFound = true))
    }

    @Test fun aDiskThatRefusesLeavesTheReplyItsTry() = test {
        reply()
        onRead = { chatArrives(); true }
        onTransaction = { throw IOException("full") }
        assertEquals(OwedEnd.Again, owed.run(OwedJob.SETTLE, isFound = false))
        assertEquals(listOf(ReplyState.NEW), rows { it.replies() }.map { it.state })
        onTransaction = {}
        work(OwedJob.SETTLE)
        assertEquals(listOf("a chat-1 words a"), seen("sent"))
    }

    /** It refuses behind the try. There is no second one. */
    @Test fun aDiskThatRefusesAfterTheReadMakesADraft() = test {
        reply()
        onRead = { onTransaction = { throw IOException("full") }; true }
        assertEquals(OwedEnd.Again, owed.run(OwedJob.SETTLE, isFound = false))
        assertEquals(listOf(ReplyState.TRIED), rows { it.replies() }.map { it.state })
        onTransaction = {}
        assertEquals(OwedEnd.Done, owed.run(OwedJob.SETTLE, isFound = false))
        assertEquals(1, seen("read").size)
        assertEquals(listOf("a"), seen("row"))
    }

    @Test fun nothingGoesForAnotherAccount() = test {
        chatArrives(); countdownArrives()
        assertEquals(Kept.NotOurs, reply(target = ME.copy(generation = 2)))
        assertEquals(Kept.NotOurs, owed.keepAnswer(ME.copy(tag = "you"), KEY, IN, "x"))
        reply(); answer(); reply("b", "ref-2")
        for (other in listOf(null, ME.copy(generation = 2), ME.copy(tag = "you"))) {
            store.signIn(other)
            start(); work(OwedJob.SETTLE); work(OwedJob.OUTBOX); owed.chatOpened(REF)
        }
        assertEquals(emptyList<String>(), seen(""))
        assertEquals(1, rows { it.outbox() }.size)
        assertNull(rows { it.replies() }.firstOrNull { it.state != ReplyState.NEW })
    }

    @Test fun whatCannotGoKeepsTheOrder() = test {
        chatArrives()
        reply(); reply("b")
        canSend = false
        assertTrue(owed.runOutbox())
        canSend = true
        reply("c")
        work(OwedJob.OUTBOX)
        assertEquals(listOf("a", "b", "c"), seen("sent").map { it.first().toString() })
    }

    @Test fun theScanAsksForWhatIsOwedAndAFailedEnqueueStopsNothing() = test {
        val asked = mutableListOf<OwedJob>()
        owed.scan { asked += it }
        assertEquals(emptyList<OwedJob>(), asked)
        answer(); reply()
        assertThrows(IOException::class.java) { runBlocking { owed.scan { asked += it; throw IOException("no room") } } }
        assertEquals(listOf(OwedJob.OUTBOX, OwedJob.SETTLE), asked)
        wait(2.minutes)
        repeat(3) { owed.scan { } }
        assertEquals(2, rows { it.replies().size + it.taps().size })
    }

    /** WorkManager starts with the first work, so a start that asks for none never makes it. */
    @Test fun aStartWithNothingOwedAsksForNoWork() = test {
        val asked = mutableListOf<OwedJob>()
        owed.scan { asked += it }
        chatArrives(); reply("a")
        assertEquals(false, owed.runOutbox())
        owed.scan { asked += it }
        assertEquals(emptyList<OwedJob>(), asked)
        assertEquals(1, seen("sent").size)
    }

    // What ends the process

    /** An end of the process that nothing here can catch, as good as one: no rule of ours catches an `Error`. */
    private class Dead : Error()
    private class Work(var due: Int, val isFound: Boolean = false, var runs: Int = 0)

    /**
     * When a message is tried in the first 10 minutes, with the times of WorkManager and the policies of OwedQueue. A work that was cut off is tried again after
     * 30 s, then twice as long each time. Android may start the process again at once for the job that was cut off, but WorkManager puts that work back with its
     * wait before a worker is made: in such a start only the scan runs. [isScanFirst]: whether the scan is ahead of the worker the process was started for.
     * [left]: what else a dead process has left behind when one starts at that second.
     */
    private fun tries(isScanFirst: Boolean, left: suspend World.(Int) -> Unit = {}, send: () -> Nothing): List<Int> {
        runBlocking { world.chatArrives(); world.reply("a") }
        val works = mutableMapOf(OwedJob.OUTBOX to Work(0))
        val tries = mutableListOf<Int>()
        fun ask(job: OwedJob, now: Int, isFound: Boolean) {
            val old = works[job].takeIf { job.keepsItsWait(isFound) }
            works[job] = old ?: Work(if (job == OwedJob.LATER) now + 30 else now, isFound)
        }
        var now = 0
        var isCutOff = false
        while (true) {
            val job = works.minBy { it.value.due }.key
            if (!isCutOff) now = maxOf(now, works.getValue(job).due)
            if (now > 600) return tries
            val begun = if (isCutOff || isScanFirst) emptySet() else setOf(job)
            val process = runBlocking { World(folder).open() }
            runBlocking { process.left(now) }
            process.onSend = {
                tries += now
                // A rule that is broken may try it for ever at one moment.
                assertTrue(tries.size <= 100, "no end: ${tries.take(20)}")
                send()
            }
            try {
                runBlocking {
                    process.owed.scan { found -> if (!found.isDoneBy(begun)) ask(found, now, isFound = true) }
                    // One process does all that is due, also what a work of it has just asked for.
                    while (true) {
                        val each = works.entries.firstOrNull { it.value.due <= now }?.key ?: break
                        val work = works.getValue(each).apply { runs++; due = now + (30 shl (runs - 1)) }
                        val end = process.owed.run(each, work.isFound)
                        if (end != OwedEnd.Again) works -= each
                        if (end is OwedEnd.Then) ask(end.job, now, end.isFound)
                    }
                }
                isCutOff = false
            } catch (_: Dead) {
                isCutOff = true
            } finally {
                runBlocking { process.store.close() }
            }
        }
    }

    /** [atOnce]: at one moment the start's urgent work tries it, and the later one that is due by then. */
    private fun assertWaitsGrow(tries: List<Int>, atOnce: Int = 2) {
        assertTrue(tries.groupingBy { it }.eachCount().values.max() <= atOnce, "$tries")
        val waits = tries.distinct().zipWithNext { one, next -> next - one }
        assertTrue(waits == waits.sorted() && waits.last() >= 200, "$tries")
    }

    @Test fun whatEndsTheProcessEachTimeIsTriedLessAndLess() {
        val tries = tries(isScanFirst = true) { throw Dead() }
        assertEquals(listOf(0, 0), tries.take(2), "the second try waits for nothing: $tries")
        assertTrue(tries.size <= 8, "$tries")
        assertWaitsGrow(tries)
    }

    @Test fun whatEndsTheProcessIsTriedLessAndLessBehindAWorkerToo() {
        val tries = tries(isScanFirst = false) { throw Dead() }
        assertTrue(tries.size <= 8, "$tries")
        assertWaitsGrow(tries)
    }

    @Test fun aServerThatIsDownIsAskedLessAndLess() = assertWaitsGrow(tries(isScanFirst = true) { throw IOException("no server") })

    /** Each start finds a reply that waits, settles it, and hands it to the outbox, which tries once more at that moment. */
    @Test fun repliesThatStartsFindLeaveTheGrownWaitAlone() {
        val seconds = mutableSetOf<Int>()
        val left: suspend World.(Int) -> Unit = { now -> if (seconds.add(now)) { owed.keepReply(ME, "ref at $now", "words", "at $now", hasNetwork = true) } }
        assertWaitsGrow(tries(isScanFirst = true, left = { now -> left(now); onRead = { store.addChat("ref at $now", KnownChat(CHAT, false)); true } }) { throw IOException("no server") }, atOnce = 3)
        assertTrue(seconds.size >= 4, "$seconds")
    }

    private suspend fun World.dies(body: suspend World.() -> Unit) { try { body() } catch (_: Dead) { return }; error("it lived") }

    @Test fun whatEndedTheProcessHoldsUpItsOwnChatAlone() = test {
        chatArrives(); store.addChat("ref-2", KnownChat("chat-2", false))
        reply("a")
        onSend = { if (it == "a") throw Dead() }
        repeat(2) { dies { owed.runOutbox() } }
        reply("b"); reply("c", ref = "ref-2")
        assertEquals(true, owed.runOutbox())
        assertEquals(listOf("c chat-2 words c"), seen("sent"))
        val asked = mutableListOf<OwedJob>()
        owed.scan { asked += it }
        assertEquals(listOf(OwedJob.LATER), asked)
        onSend = {}
        assertEquals(false, owed.runOutbox(isLater = true))
        assertEquals(listOf("c chat-2 words c", "a chat-1 words a", "b chat-1 words b"), seen("sent"))
    }

    @Test fun aTryThatPlainOutlivesDoesNotCount() = test {
        chatArrives(); reply("a")
        onSend = { throw Dead() }
        dies { owed.runOutbox() }
        onSend = { throw IOException("no server") }
        repeat(3) { assertEquals(true, owed.runOutbox()) }
        onSend = { throw Dead() }
        dies { owed.runOutbox() }
        onSend = {}
        assertEquals(false, owed.runOutbox())
        assertEquals(listOf("a chat-1 words a"), seen("sent"))
    }

    /** A receiver keeps it when the settlement has begun and has not looked at the replies yet. The timed work settles too, with nothing to settle at first. */
    @Test fun aReplyThatIsKeptRightBeforeTheSettlementHasItsTry() = test {
        for (job in listOf(OwedJob.SETTLE, OwedJob.LATER)) {
            var isFirst = true
            onRead = { store.addChat("ref of $job", KnownChat("chat of $job", false)); true }
            onTransaction = { if (isFirst) { isFirst = false; wait(1.seconds); reply("$job", ref = "ref of $job") } }
            work(job)
        }
        assertEquals(emptyList<String>(), seen("row"), "a draft without a try")
        assertEquals(listOf("SETTLE chat of SETTLE words SETTLE", "LATER chat of LATER words LATER"), seen("sent"))
        assertEquals(2, seen("read").size)
    }

    /** Nobody can stop a try, so it needs an end of its own. */
    @Test fun aSenderThatHangsHoldsNothingElseUp() = test {
        store.close(); sendLimit = 200.milliseconds; open()
        chatArrives(); store.addChat("ref-2", KnownChat("chat-2", false))
        reply(); reply("b", ref = "ref-2")
        val never = CompletableDeferred<Unit>()
        onSend = { if (it == "a") never.await() }
        val isOver = coroutineScope {
            val sending = launch { owed.runOutbox() }
            withTimeoutOrNull(3.seconds) { sending.join(); true }.also { never.complete(Unit) }
        }
        assertEquals(true, isOver, "the run did not end")
        assertEquals(listOf("b chat-2 words b"), seen("sent"))
        assertEquals(listOf("a" to 0), rows { it.outbox() }.map { it.id to it.begun }, "it goes again, with its id, and counts for no dead process")
        assertEquals(false, owed.runOutbox())
        assertEquals(listOf("b chat-2 words b", "a chat-1 words a"), seen("sent"))
    }

    /** Stopped while the count was being stored. A try that was counted is made, or two such stops would leave the message to the later work alone. */
    @Test fun aWorkThatIsStoppedAtTheCountMakesThatTryAndNoOther() = test {
        chatArrives(); reply("a"); reply("b")
        var working: Job? = null
        val other = World(folder) { place -> if (place == "before the commit") working?.cancel() }.open()
        coroutineScope {
            val job = launch(start = CoroutineStart.LAZY) { other.owed.runOutbox() }
            working = job
            job.join()
        }
        assertEquals(listOf("a chat-1 words a"), seen("sent"))
        assertEquals(listOf("b" to 0), rows { it.outbox() }.map { it.id to it.begun })
        other.store.close()
    }

    @Test fun aReadThatEndsTheProcessIsLeftToTheLaterTry() = test {
        answer()
        onRead = { throw Dead() }
        repeat(2) { dies { owed.runOutbox() } }
        onRead = { countdownArrives(); true }
        assertEquals(true, owed.runOutbox())
        assertEquals(2, seen("read").size)
        val asked = mutableListOf<OwedJob>()
        owed.scan { asked += it }
        assertEquals(listOf(OwedJob.LATER), asked)
        assertEquals(false, owed.runOutbox(isLater = true))
        assertEquals(1, seen("sent").size)
        // One that came to its end sets the count back.
        answer(id = "u")
        assertEquals(false, owed.runOutbox())
        assertEquals(2, seen("sent").size)
    }

    @Test fun aNoticeThatEndsTheProcessIsGivenUpAndOneThatFailsIsNot() = test {
        onShow = { throw IOException("not now") }
        reply("a", hasNetwork = false)
        repeat(3) { start() }
        onShow = {}
        start()
        assertEquals(listOf("a"), seen("row"))
        onShow = { throw Dead() }
        dies { reply("b", hasNetwork = false) }
        dies { start() }
        assertTrue(try { start(); true } catch (_: Dead) { false }, "shown a third time")
        assertEquals(listOf(false, false), rows { it.replies() }.map { it.isNoticeOwed })
        assertEquals(listOf("words a", "words b"), rows { it.replies() }.map { it.text })
    }

    @Test fun twoWorksAtTheSameMomentSendEachMessageOnce() = test {
        chatArrives()
        repeat(20) { reply("m$it") }
        coroutineScope { repeat(4) { launch(Dispatchers.Default) { owed.runOutbox() } } }
        assertEquals(List(20) { "m$it chat-1 words m$it" }, seen("sent"))
    }
}
