package com.plainbrowser.engine.messages

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The direct run says so in its context, for the phone's tests: from outside it looks like a work's. */
val direct = CoroutineName("direct")

/** Asks Android to start works, also after this process has died. */
interface WorkQueue {
    /** Returns once it is stored, and the name of this very work, which its run tells [OwedDelivery.work]. [isFound] as in [OwedJob.keepsItsWait]. */
    suspend fun enqueue(job: OwedJob, isFound: Boolean): String?
    /** Whether a worker that this process has begun does this job ([OwedJob.isDoneBy]). */
    fun isBegun(job: OwedJob): Boolean
    /** Takes the waiting [OwedJob.LATER] back, if there is one. */
    suspend fun cancelLater()
}

/**
 * Brings what a receiver has kept on its way: in this process at once, and by works, which are the promise. The rules are [OwedWork]'s, whoever runs it.
 *
 * One for the process.
 */
class OwedDelivery(private val owed: OwedWork, private val works: WorkQueue, private val process: CoroutineScope, private val hasNetwork: () -> Boolean) {
    /** Whoever asks for works, and whoever takes the timed one back because nothing is owed. Between that look and the cancel nobody may ask for one. */
    private val asking = Mutex()
    /** The works that run in this process now, by name. */
    private val running = MutableStateFlow(emptySet<String>())
    /** How many direct runs there are. */
    private val underWay = MutableStateFlow(0)
    /** What this process has asked for itself. Only behind [asking]. */
    private val asked = mutableSetOf<OwedJob>()

    /**
     * Keeps something, by [OwedWork.keepReply] or [OwedWork.keepAnswer], and brings it on its way. Returns when it is sent or left to the works, and they are stored.
     *
     * Between the commit and the asking nobody can be stopped, and from then on both ways belong to the process ([process]). A receiver only waits here, until
     * something else holds the process: Android brings it no other broadcast before it has ended, so a slow send would keep the next reply from being stored.
     * What fails is found by the next start of Plain.
     */
    suspend fun deliver(keep: suspend () -> Kept): Kept {
        var wait: suspend () -> Unit = {}
        return withContext(NonCancellable) {
            keep().also { kept ->
                if (kept is Kept.Waiting) {
                    val asked = process.async { askFor(kept.job) }
                    sendDirectly(kept.job)
                    wait = { waitUntilHeld(asked.await()) }
                }
            }
        }.also { wait() }
    }

    /**
     * Until [work] holds the process, or nothing needs it any more. It is the urgent work that was asked for just now, and not one before it: that one has been
     * stopped by it. So every direct run counts, not only this receiver's own: an earlier one has lost its work, and this one may have to wait for a network.
     */
    private suspend fun waitUntilHeld(work: String?) {
        combine(running, underWay) { works, runs -> runs == 0 || work != null && work in works }.first { it }
    }

    private fun sendDirectly(job: OwedJob) {
        underWay.update { it + 1 }
        process.launch(direct) { try { quietly { run(job) } } finally { underWay.update { it - 1 } } }
    }

    /** The timed one first: it alone brings back a process that dies now. Returns the urgent one's name, null if the queue refused. */
    private suspend fun askFor(job: OwedJob): String? {
        quietly { ask(OwedJob.LATER, isFound = false) }
        var urgent: String? = null
        quietly { urgent = ask(job, isFound = false) }
        return urgent
    }

    /**
     * For what the start of the process found, which may be a reply that a receiver keeps right now. It never takes the place of a work that this process has asked
     * for: that one finds the same, and the receiver may have ended because it runs.
     */
    suspend fun found(job: OwedJob): Unit = asking.withLock {
        if (job in asked || works.isBegun(job)) return
        withContext(NonCancellable) { works.enqueue(job, isFound = true) }
    }

    /**
     * What a work does when Android runs it. True: the same again, later. [id] is the name that [WorkQueue.enqueue] gave it: from here on it holds the process.
     * It does not end while a direct run is under way. Its receiver may have ended, and the work that this one hands over to has not begun yet.
     */
    suspend fun work(job: OwedJob, isFound: Boolean, id: String): Boolean {
        running.update { it + id }
        try {
            return finish(job, isFound).also { underWay.first { it == 0 } }
        } finally {
            running.update { it - id }
        }
    }

    private suspend fun finish(job: OwedJob, isFound: Boolean): Boolean = when (val end = owed.run(job, isFound)) {
        OwedEnd.Done -> false.also { if (job != OwedJob.LATER) quietly { takeLaterBack() } }
        OwedEnd.Again -> true
        // The queue's own store refused: this work is still in it, and its next run finds the same left.
        is OwedEnd.Then -> !quietly { ask(end.job, end.isFound) }
    }

    /** Asks for no work: those are asked for already. Without a network nothing is begun: what is to be sent waits for one, and whether a reply's only try is worth it is its work's to say. */
    private suspend fun run(job: OwedJob) {
        if (!hasNetwork()) return
        var next: OwedJob? = job
        while (next != null && next != OwedJob.LATER) {
            val end = owed.run(next, isFound = false)
            if (end == OwedEnd.Done) takeLaterBack()
            next = (end as? OwedEnd.Then)?.job
        }
    }

    private suspend fun ask(job: OwedJob, isFound: Boolean): String? = asking.withLock { withContext(NonCancellable) { works.enqueue(job, isFound).also { asked += job } } }

    /** Or every reply would start Plain once more for nothing. */
    private suspend fun takeLaterBack() = asking.withLock { withContext(NonCancellable) { if (owed.isNothingOwed()) { works.cancelLater(); asked -= OwedJob.LATER } } }

    /** False: it failed. */
    private suspend fun quietly(body: suspend () -> Unit): Boolean = try {
        body()
        true
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        false
    }
}
