package com.plainbrowser.engine.messages

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** WorkManager as far as the rules see it: an urgent work starts at once beside everything else, and the timed one only stands there. */
internal class Works(private val world: World, private val scope: CoroutineScope) : WorkQueue {
    var hasNetwork = true
    val delivery = OwedDelivery(world.owed, this, scope) { hasNetwork }

    val asked = mutableListOf<OwedJob>()
    var isLaterThere = false
    /** False: Android has not started the urgent work yet. */
    var runs = true
    /** Before a work is stored. An exception is a WorkManager that refuses. */
    var onEnqueue: suspend (OwedJob) -> Unit = {}
    /** When it was decided to take the timed work back, and it still stands. */
    var onCancel: suspend () -> Unit = {}
    /** Between the storing of a work and its start. Android takes its time there. */
    var onStart: suspend (OwedJob) -> Unit = {}
    /** Before the work that a new one replaces hears of it. Android tells it a moment later. */
    var onStop: suspend () -> Unit = {}
    /** The works of now, also those that have not started. */
    val running = mutableMapOf<OwedJob, Job>()
    private var count = 0

    /** The one of this name that was there is stopped, and this one starts later: WorkManager does not wait with the first for the second. */
    override suspend fun enqueue(job: OwedJob, isFound: Boolean): String {
        world.step("before the enqueue")
        onEnqueue(job)
        asked += job
        world.step("after the enqueue")
        val id = "${++count}"
        if (job == OwedJob.LATER) { isLaterThere = true; return id }
        running.remove(job)?.let { old -> scope.launch { onStop(); old.cancel() } }
        if (runs) running[job] = scope.launch { onStart(job); delivery.work(job, isFound, id) }
        return id
    }

    /** Asked when it is about to be answered: what happens right behind that answer. */
    var onLook: () -> Unit = {}
    override fun isBegun(job: OwedJob) = false.also { onLook() }

    /** Android runs a work that nobody waits for. */
    suspend fun run(job: OwedJob) = delivery.work(job, isFound = false, id = "a work of its own")

    override suspend fun cancelLater() {
        onCancel()
        isLaterThere = false
    }
}
