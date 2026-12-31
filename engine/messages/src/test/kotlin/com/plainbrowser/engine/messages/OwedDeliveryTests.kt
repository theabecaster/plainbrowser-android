package com.plainbrowser.engine.messages

import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/** A reply goes out in the process that took it, while its works are asked for (docs/decisions.md, "A reply also goes out directly"). */
@Timeout(10)
class OwedDeliveryTests {
    private val folder: File = Files.createTempDirectory("delivery").toFile()
    private val world = runBlocking { World(folder).open().apply { store.signIn(ME); store.addChat(REF, KnownChat(CHAT, false)) } }
    private val owed get() = world.owed

    @AfterEach fun close() { runBlocking { world.store.close() }; folder.deleteRecursively() }

    /** Ends when every work has ended. */
    private fun test(body: suspend CoroutineScope.(Works) -> Unit) = runBlocking { coroutineScope { body(Works(world, this)) } }
    private suspend fun keep(id: String, ref: String = REF) = (owed.keepReply(ME, ref, "words $id", id, hasNetwork = true) as Kept.Waiting).job
    private suspend fun answer(id: String = "t") = (owed.keepAnswer(ME, KEY, CountdownAnswer.IN, id) as Kept.Waiting).job
    private suspend fun outbox() = world.store.transaction { it.outbox() }
    private suspend fun states() = world.store.transaction { rows -> rows.replies().map { it.state } }
    private suspend fun Works.deliver(job: OwedJob) = delivery.deliver { Kept.Waiting(job) }
    /**
     * Until everything that is able to go on has done so, counted in turns and not in time. The store and this thread both work in order of arrival, so whoever waits
     * for one of them is a step further after two turns at most. No run here has near a hundred steps.
     */
    private suspend fun settle(turns: Int = 300) = repeat(turns) { world.store.transaction { } }
    /** The same inside a send or a read, for the other way to come to the lock. Much shorter, or the test's own [settle] would be over before it. */
    private suspend fun othersCome() = settle(50)

    @Test fun itGoesBeforeItsWorksAreStored() = test { works ->
        val stored = CompletableDeferred<Unit>()
        works.onEnqueue = { stored.await() }
        val delivering = launch { works.deliver(keep("a")) }
        settle()
        assertEquals(listOf("a chat-1 words a"), world.seen("sent"))
        stored.complete(Unit)
        delivering.join()
        assertEquals(listOf(OwedJob.LATER, OwedJob.OUTBOX), works.asked, "both works are asked for all the same")
    }

    @Test fun theWorkWaitsForTheDirectSendAndFindsNothing() = test { works ->
        var under = 0
        var most = 0
        world.onSend = { most = maxOf(most, ++under); othersCome(); under-- }
        works.deliver(keep("a"))
        assertTrue(OwedJob.OUTBOX in works.asked)
        settle()
        assertEquals(listOf(1, 1), listOf(most, world.seen("sent").size))
    }

    @Test fun theDirectSendWaitsForTheWorkAndFindsNothing() = test { works ->
        val sending = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        world.onSend = { sending.complete(Unit); answer.await() }
        val job = keep("a")
        launch { works.run(job) }
        sending.await()
        val delivering = launch { works.deliver(job) }
        settle()
        answer.complete(Unit)
        delivering.join()
        // The receiver ends before the send does.
        settle()
        assertEquals(1, world.seen("sent").size)
    }

    @Test fun withoutANetworkItIsLeftToTheWork() = test { works ->
        works.hasNetwork = false
        works.runs = false
        val asks = mutableListOf<String>()
        world.onSend = { asks += it }
        works.deliver(keep("a"))
        works.deliver(answer())
        works.deliver(keep("b", ref = "ref-2"))
        assertEquals(emptyList<String>(), asks + world.seen("read"))
        assertEquals(listOf(0), outbox().map { it.begun }, "no try was counted")
        assertEquals(listOf(ReplyState.NEW), world.store.transaction { it.replies() }.map { it.state }, "its one try is still there")
        assertEquals(listOf(OwedJob.LATER, OwedJob.OUTBOX, OwedJob.LATER, OwedJob.OUTBOX, OwedJob.LATER, OwedJob.SETTLE), works.asked)
        assertTrue(works.isLaterThere)
    }

    /** The network went between the look and the request. */
    @Test fun aTryWithoutANetworkIsNoQuickTry() = test { works ->
        works.runs = false
        var asks = 0
        world.onSend = { asks++; throw IOException("no network") }
        val job = keep("a")
        repeat(3) { works.deliver(job) }
        assertEquals(listOf(3, 0), listOf(asks, outbox().single().begun))
        world.onSend = {}
        works.deliver(job)
        assertEquals(1, world.seen("sent").size)
    }

    /** The other half is the sender's: here a test's sender keeps the wait, as [MessageSender] says. That a real one does, after a restart too, is 05 M5.4's. */
    @Test fun aSenderThatKeepsTheServersWaitIsAskedAgainAndLeavesTheRestToTheTimedWork() = test { works ->
        var asks = 0
        var requests = 0
        var isWaiting = false
        val workIsThere = CompletableDeferred<Unit>()
        works.onEnqueue = { if (it == OwedJob.OUTBOX) workIsThere.complete(Unit) }
        world.answers = {
            asks++
            if (!isWaiting) { requests++; workIsThere.await(); othersCome(); isWaiting = true }
            Sending.NOT_NOW
        }
        works.deliver(keep("a"))
        settle()
        assertEquals(listOf(2, 1), listOf(asks, requests), "both asked, one request")
        assertEquals(0, outbox().single().begun)
        assertTrue(works.isLaterThere)
        assertEquals(OwedJob.LATER, works.asked.last())
    }

    @Test fun oneReadIsEnoughForBothWays() = test { works ->
        world.onRead = { othersCome(); store.addCountdown(KEY, KnownCountdown(CHAT, isOver = false, isOwn = false)); true }
        works.deliver(answer())
        settle()
        assertEquals(listOf(1, 1), listOf(world.seen("read").size, world.seen("sent").size))
    }

    @Test fun aReplyToAnUnknownChatHasOneTryInBothWays() = test { works ->
        world.onRead = { othersCome(); store.addChat("ref-2", KnownChat("chat-2", false)); true }
        works.deliver(keep("a", ref = "ref-2"))
        settle()
        assertEquals(listOf("a chat-2 words a"), world.seen("sent"))
        assertEquals(listOf(1, 0), listOf(world.seen("read").size, world.seen("row").size))
    }

    @Test fun theTimedWorkGoesWhenNothingIsOwed() = test { works ->
        works.deliver(keep("a"))
        settle()
        assertTrue(OwedJob.LATER in works.asked)
        assertEquals(false, works.isLaterThere)
        world.canSend = false
        works.deliver(keep("b"))
        settle()
        assertTrue(works.isLaterThere, "something is still owed")
    }

    /** The outbox is empty then, and knows nothing of replies. */
    @Test fun aMessageThatWentLeavesTheTimedWorkOfAReplyThatIsNotSettled() = test { works ->
        works.runs = false
        keep("b", ref = "ref-2")
        works.deliver(keep("a"))
        assertEquals(listOf("a chat-1 words a"), world.seen("sent"))
        assertTrue(works.isLaterThere)
    }

    /** What settles replies knows nothing of answers. */
    @Test fun aReplyThatBecameADraftLeavesTheTimedWorkOfAnAnswer() = test { works ->
        works.runs = false
        answer()
        works.deliver(keep("a", ref = "ref-2"))
        assertEquals(listOf("a"), world.seen("row"))
        assertTrue(works.isLaterThere)
    }

    @Test fun aWorkThatCannotHandOverComesAgain() = test { works ->
        world.canSend = false
        val job = keep("a")
        works.onEnqueue = { throw IOException("the queue refuses") }
        assertEquals(true, works.run(job))
        works.onEnqueue = {}
        assertEquals(false, works.run(job))
        assertTrue(works.isLaterThere)
    }

    /** Android started the work, and the direct run was not there any more. */
    @Test fun aWorkTakesTheTimedOneBackToo() = test { works ->
        val job = keep("a")
        works.isLaterThere = true
        works.run(job)
        assertEquals(false, works.isLaterThere)
    }

    @Test fun aReplyBetweenNothingIsOwedAndTheCancelKeepsItsTimedWork() = test { works ->
        val deciding = CompletableDeferred<Unit>()
        val goOn = CompletableDeferred<Unit>()
        works.runs = false
        works.onCancel = { deciding.complete(Unit); goOn.await() }
        val first = launch { works.deliver(keep("a")) }
        deciding.await()
        // Now "nothing is owed" was said, and the timed work still stands.
        world.canSend = false
        val job = keep("b")
        val second = launch { works.deliver(job) }
        settle()
        goOn.complete(Unit)
        first.join(); second.join()
        assertEquals("b", outbox().single().id)
        assertTrue(works.isLaterThere, "b lost its timed work to the cancel for a")
    }

    /** The direct run is the process's, and the receiver only waits for it. */
    @Test fun aReceiverThatEndsDoesNotStopTheDirectRun() = test { works ->
        works.runs = false
        val sending = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        world.onSend = { sending.complete(Unit); answer.await() }
        keep("a")
        val job = keep("b")
        val receiver = launch { works.deliver(job) }
        sending.await()
        settle()
        receiver.cancel()
        receiver.join()
        answer.complete(Unit)
        settle()
        assertEquals(listOf("a chat-1 words a", "b chat-1 words b"), world.seen("sent"))
    }

    @Test fun theReceiverEndsWhenTheUrgentWorkHasBegunAndNotWhenItIsStored() = test { works ->
        val answer = CompletableDeferred<Unit>()
        val start = CompletableDeferred<Unit>()
        world.onSend = { answer.await() }
        works.onStart = { start.await() }
        val receiver = launch { works.deliver(keep("a")) }
        settle()
        assertEquals(listOf(OwedJob.LATER, OwedJob.OUTBOX), works.asked, "stored")
        assertTrue(receiver.isActive, "nothing else holds the process yet")
        start.complete(Unit)
        settle()
        assertEquals(listOf(true, true), listOf(receiver.isCompleted, works.running.getValue(OwedJob.OUTBOX).isActive), "the work holds it now")
        assertEquals(emptyList<String>(), world.seen("sent"))
        answer.complete(Unit)
        settle()
        assertEquals(listOf(1, 0), listOf(world.seen("sent").size, works.running.values.count { it.isActive }))
    }

    /** The second reply's work stops the first one's at once and starts later. Until then its receiver holds the process. */
    @Test fun aSecondReplyInASlowSendLeavesNoMomentWithoutAHold() = test { works ->
        val answer = CompletableDeferred<Unit>()
        world.onSend = { if (it == "a") answer.await() }
        works.deliver(keep("a"))
        val old = works.running.getValue(OwedJob.OUTBOX)
        assertTrue(old.isActive)
        val start = CompletableDeferred<Unit>()
        works.onStart = { start.await() }
        val receiver = launch { works.deliver(keep("b")) }
        settle()
        assertEquals(listOf(false, true), listOf(old.isActive, receiver.isActive), "the old work is gone, the new one has not begun")
        start.complete(Unit)
        settle()
        assertEquals(listOf(true, true), listOf(receiver.isCompleted, works.running.getValue(OwedJob.OUTBOX).isActive))
        answer.complete(Unit)
        settle()
        assertEquals(listOf("a chat-1 words a", "b chat-1 words b"), world.seen("sent"))
    }

    /** The first one's work has been stopped and has not heard of it yet: it holds the process for a moment only. */
    @Test fun aReceiverDoesNotCountTheWorkThatItsOwnReplaces() = test { works ->
        val answer = CompletableDeferred<Unit>()
        val stop = CompletableDeferred<Unit>()
        val start = CompletableDeferred<Unit>()
        world.onSend = { if (it == "a") answer.await() }
        works.deliver(keep("a"))
        works.onStop = { stop.await() }
        works.onStart = { start.await() }
        val receiver = launch { works.deliver(keep("b")) }
        settle()
        val isWaiting = receiver.isActive
        stop.complete(Unit); start.complete(Unit); answer.complete(Unit)
        settle()
        assertEquals(listOf(true, true), listOf(isWaiting, receiver.isCompleted))
    }

    /** The network went while the first one is under way. The second one's own run is over at once, and its work, which has stopped the first one's, cannot begin. */
    @Test fun aSecondReplyWithoutANetworkHoldsTheProcessForTheFirst() = test { works ->
        val answer = CompletableDeferred<Unit>()
        world.onSend = { if (it == "a") answer.await() }
        works.deliver(keep("a"))
        val old = works.running.getValue(OwedJob.OUTBOX)
        works.hasNetwork = false
        works.onStart = { awaitCancellation() }
        val receiver = launch { works.deliver(keep("b")) }
        settle()
        val holds = listOf(old.isActive, receiver.isActive)
        answer.complete(Unit)
        settle()
        works.running.getValue(OwedJob.OUTBOX).cancel()
        assertEquals(listOf(false, true), holds, "nothing holds the process for the first")
        assertTrue(receiver.isCompleted)
        assertEquals("a chat-1 words a", world.seen("sent").first())
    }

    /** The work that settles hands over to `outbox`, which has not started yet, while the direct run sends. */
    @Test fun aWorkDoesNotEndWhileTheDirectRunSends() = test { works ->
        val answer = CompletableDeferred<Unit>()
        world.onRead = { store.addChat("ref-2", KnownChat("chat-2", false)); true }
        world.onSend = { answer.await() }
        works.onStart = { if (it == OwedJob.OUTBOX) awaitCancellation() }
        works.deliver(keep("a", ref = "ref-2"))
        settle()
        assertTrue(OwedJob.OUTBOX in works.asked)
        assertTrue(works.running.getValue(OwedJob.SETTLE).isActive, "nothing holds the process")
        answer.complete(Unit)
        settle()
        assertEquals(false, works.running.getValue(OwedJob.SETTLE).isActive)
        works.running.getValue(OwedJob.OUTBOX).cancel()
        assertEquals(1, world.seen("sent").size)
    }

    /** The 60 s are for a chat that this phone does not know. */
    @Test fun aReplyToAKnownChatNeverBecomesADraftByWaiting() = test { works ->
        works.runs = false
        val sending = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        world.onSend = { if (it == "a") { sending.complete(Unit); answer.await() } }
        val first = launch { works.deliver(keep("a")) }
        sending.await()
        val second = launch { works.deliver(keep("b")) }
        settle()
        world.wait(10.hours)
        answer.complete(Unit)
        first.join(); second.join()
        assertEquals(listOf(2, 0), listOf(world.seen("sent").size, world.seen("row").size))
        assertEquals(emptyMap<String, String>(), world.store.drafts())
    }

    @Test fun neitherFailureStopsTheOther() = test { works ->
        works.onEnqueue = { throw IOException("the queue refuses") }
        works.deliver(keep("a"))
        assertEquals(1, world.seen("sent").size)
        works.onEnqueue = { if (it == OwedJob.LATER) throw IOException("the queue refuses the timed one") }
        works.runs = false
        val job = keep("b")
        world.onTransaction = { throw IOException("the disk refuses") }
        works.deliver(job)
        world.onTransaction = {}
        assertEquals(listOf(OwedJob.OUTBOX), works.asked)
        assertEquals("b", outbox().single().id)
    }

    @Test fun whoSignsOutMeanwhileSendsNothingEitherWay() = test { works ->
        world.onSend = { world.store.signIn(null) }
        works.deliver(keep("a"))
        settle()
        assertEquals(emptyList<String>(), world.seen("sent"))
    }

    /** B's receiver is stopped while B's works wait for the cancel for A. */
    @Test fun aReceiverThatIsStoppedDoesNotStopTheAskingForWorks() = test { works ->
        val deciding = CompletableDeferred<Unit>()
        val goOn = CompletableDeferred<Unit>()
        works.runs = false
        works.onCancel = { deciding.complete(Unit); goOn.await() }
        val first = launch { works.deliver(keep("a")) }
        deciding.await()
        works.hasNetwork = false
        val job = keep("b")
        works.asked.clear()
        val second = launch { works.deliver(job) }
        settle()
        second.cancel()
        settle()
        goOn.complete(Unit)
        first.join(); second.join()
        settle()
        assertEquals(listOf(OwedJob.LATER, OwedJob.OUTBOX), works.asked)
        assertTrue(works.isLaterThere)
    }

    /** What waits on the store hears of the stop only when the commit holds already. */
    @Test fun aReceiverThatIsStoppedAtTheCommitStillAsksForItsWorks() = test { works ->
        works.runs = false
        var receiver: Job? = null
        receiver = launch(start = CoroutineStart.LAZY) {
            works.delivery.deliver { owed.keepReply(ME, REF, "words a", "a", hasNetwork = true).also { receiver!!.cancel(); yield() } }
        }
        receiver.start()
        receiver.join()
        settle()
        assertEquals(listOf(OwedJob.LATER, OwedJob.OUTBOX), works.asked)
        assertEquals(1, world.seen("sent").size)
    }

    @Test fun aSettlerThatIsStoppedWhileItWaitsForASendBeginsNothing() = test { works ->
        works.runs = false
        val sending = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        world.onSend = { sending.complete(Unit); answer.await() }
        world.onRead = { store.addChat("ref-2", KnownChat("chat-2", false)); true }
        keep("a")
        val sender = launch { owed.runOutbox() }
        sending.await()
        val job = keep("b", ref = "ref-2")
        val stopped = launch { works.run(job) }
        settle()
        assertEquals(listOf(ReplyState.NEW), states(), "nothing was tried yet")
        stopped.cancel()
        answer.complete(Unit)
        sender.join(); stopped.join()
        assertEquals(emptyList<String>(), world.seen("read"))
        works.run(job)
        works.run(OwedJob.OUTBOX)
        assertEquals(listOf("a chat-1 words a", "b chat-2 words b"), world.seen("sent"))
    }

    @Test fun theWindowIsLookedAtWhenTheTryBegins() = test { works ->
        works.runs = false
        val sending = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        world.onSend = { sending.complete(Unit); answer.await() }
        keep("a")
        val sender = launch { owed.runOutbox() }
        sending.await()
        val job = keep("b", ref = "ref-2")
        val delivering = launch { works.deliver(job) }
        settle()
        world.wait(61.seconds)
        answer.complete(Unit)
        sender.join(); delivering.join()
        assertEquals(listOf(emptyList<String>(), listOf("b")), listOf(world.seen("read"), world.seen("row")))
    }

    /** The queue refused the work that settles, and no start of a process looks for the reply. */
    @Test fun theTimedWorkSettlesWhatNoOtherWorkDoes() = test { works ->
        works.onEnqueue = { if (it == OwedJob.SETTLE) throw IOException("the queue refuses") }
        works.hasNetwork = false
        world.onRead = { store.addChat("ref-2", KnownChat("chat-2", false)); true }
        works.deliver(keep("a", ref = "ref-2"))
        world.onTransaction = { throw IOException("the disk refuses") }
        assertEquals(true, works.run(OwedJob.LATER), "it comes again")
        world.onTransaction = {}
        assertEquals(false, works.run(OwedJob.LATER))
        assertEquals(listOf("a chat-2 words a"), world.seen("sent"))
    }

    /** `outbox-reply-settle` waits for no network, so that offline the person hears at once that the reply did not go (docs/plan/01, 2.3). */
    @Test fun aReplyToAnUnknownChatIsADraftWhenTheNetworkGoesBeforeItsTry() = test { works ->
        val job = keep("a", ref = "ref-2")
        works.hasNetwork = false
        world.onRead = { throw IOException("no network") }
        works.deliver(job)
        settle()
        assertEquals(listOf(listOf("a"), emptyList<String>()), listOf(world.seen("row"), world.seen("sent")))
        assertEquals(1, world.seen("read").size)
        assertEquals(listOf(ReplyState.DRAFT), states())
        assertEquals(false, works.isLaterThere)
    }

    // The order in a chat, while an earlier reply is not settled yet

    /** Another read brought the chat; the first reply's own work has not run. */
    @Test fun aTextWaitsForAnEarlierReplyThatIsNotSettled() = test { works ->
        works.runs = false
        val first = keep("a", ref = "ref-2")
        world.store.addChat("ref-2", KnownChat("chat-2", false))
        works.deliver(keep("b", ref = "ref-2"))
        works.deliver(keep("c"))
        assertEquals(listOf("c chat-1 words c"), world.seen("sent"), "another chat goes on")
        assertEquals(listOf(0), outbox().map { it.begun })
        works.deliver(first)
        assertEquals(listOf("c chat-1 words c", "a chat-2 words a", "b chat-2 words b"), world.seen("sent"))
    }

    /** A chat can have two references, and the later reply came by the one that was not known yet. */
    @Test fun aTextDoesNotWaitForALaterReply() = test { works ->
        works.runs = false
        world.store.addChat("ref-2", KnownChat("chat-2", false))
        val first = keep("a", ref = "ref-2")
        keep("b", ref = "ref-3")
        world.store.addChat("ref-3", KnownChat("chat-2", false))
        works.deliver(first)
        assertEquals(listOf("a chat-2 words a"), world.seen("sent"))
    }

    /** Stopped between "the chat is known" and the commit that settles the first. It proves the lock around both, and not the order: [aTextWaitsForAnEarlierReplyThatIsNotSettled] does. */
    @Test fun nobodySendsBetweenTheReadAndTheSettlementBehindIt() = test { works ->
        works.runs = false
        val settling = CompletableDeferred<Unit>()
        val goOn = CompletableDeferred<Unit>()
        world.onRead = { store.addChat("ref-2", KnownChat("chat-2", false)); true }
        world.onTransaction = {
            // The read is over and noted, the reply still stands as tried, and its next transaction settles it.
            if (!settling.isCompleted && world.seen("read").isNotEmpty() && world.store.transaction { it.readsBegun == 0 && it.lastWholeRead > 0 }) { settling.complete(Unit); goOn.await() }
        }
        val first = keep("a", ref = "ref-2")
        val one = launch { works.deliver(first) }
        settling.await()
        assertEquals(listOf(ReplyState.TRIED), states())
        val two = launch { works.deliver(keep("b", ref = "ref-2")) }
        settle()
        goOn.complete(Unit)
        one.join(); two.join()
        assertEquals(listOf("a chat-2 words a", "b chat-2 words b"), world.seen("sent"))
    }

    /** The first one's try ended with its process. It becomes a draft, and then the second goes. */
    @Test fun aTextDoesNotWaitForAReplyThatBecameADraft() = test { works ->
        keep("a", ref = "ref-2")
        world.store.transaction { rows -> rows.put(rows.replies().single().copy(state = ReplyState.TRIED)) }
        world.store.addChat("ref-2", KnownChat("chat-2", false))
        val second = keep("b", ref = "ref-2")
        works.runs = false
        works.deliver(second)
        assertEquals(emptyList<String>(), world.seen("sent"))
        world.start()
        assertEquals(listOf("b chat-2 words b"), world.seen("sent"))
        assertEquals(listOf("a"), world.seen("row"))
    }

    // The start of the process looks for what is owed, and finds the reply that its first receiver has just kept

    /** The scan had looked, and only then the work began and the receiver ended. */
    @Test fun theScanDoesNotReplaceAWorkThatThisProcessAskedFor() = test { works ->
        val answer = CompletableDeferred<Unit>()
        world.onSend = { answer.await() }
        works.deliver(keep("a"))
        val work = works.running.getValue(OwedJob.OUTBOX)
        // The found work would start later, and until then nothing would hold the process.
        works.onStart = { awaitCancellation() }
        owed.scan { works.delivery.found(it) }
        settle()
        assertEquals(listOf(true, 1), listOf(work.isActive, works.asked.count { it == OwedJob.OUTBOX }))
        answer.complete(Unit)
        settle()
        works.running.values.forEach { it.cancel() }
        assertEquals(1, world.seen("sent").size)
    }

    /** The reply is found while its work is being stored. */
    @Test fun theScanWaitsForAWorkThatIsBeingAskedFor() = test { works ->
        val stored = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        world.onSend = { answer.await() }
        works.onEnqueue = { if (it == OwedJob.OUTBOX) stored.await() }
        val receiver = launch { works.deliver(keep("a")) }
        settle()
        val scanning = launch { owed.scan { works.delivery.found(it) } }
        settle()
        stored.complete(Unit)
        receiver.join(); scanning.join()
        assertEquals(1, works.asked.count { it == OwedJob.OUTBOX })
        answer.complete(Unit)
    }

    @Test fun theScanStillAsksForWhatADeadProcessLeft() = test { works ->
        works.runs = false
        keep("a"); keep("b", ref = "ref-2")
        owed.scan { works.delivery.found(it) }
        assertEquals(setOf(OwedJob.OUTBOX, OwedJob.SETTLE), works.asked.toSet())
    }

    /** The timed work was taken back, so that this process asked for it once says nothing any more. */
    @Test fun aTimedWorkThatWasTakenBackIsAskedForAgain() = test { works ->
        works.runs = false
        works.deliver(keep("a"))
        assertEquals(false, works.isLaterThere)
        works.delivery.found(OwedJob.LATER)
        assertTrue(works.isLaterThere)
    }
}
