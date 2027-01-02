package com.plainbrowser.platform.android

import java.util.UUID

/**
 * Which job, which notification and which Cancel belong to which files. Files that run without a gap are one batch with a number. Its job goes with its last file, whether
 * Android has begun it, has taken it back or has not come to it yet. Main thread.
 *
 * @param cancelled the files that were named when the button was shown: one that began later goes on
 * @param ended the person has ended Plain's work in the phone's own list: all that runs is to go
 */
internal class DownloadBatches(private val phone: Phone, private val cancelled: (Set<UUID>) -> Unit, private val ended: () -> Unit) {
    interface Phone {
        /** False: Android allows no job now. */
        fun schedule(batch: Int): Boolean
        /** The job that waits. */
        fun unschedule()
        /** The job that works. */
        fun finish()
        /** On the job that works. [cancel] is for [pressed]. */
        fun post(notice: DownloadNotice, cancel: Int)
    }

    private enum class Job {
        None, Waits, Works, Shows,
        /** By the person. Only a file that begins after that brings another. */
        Ended,
    }

    private var job = Job.None
    private var batch = 0
    var notice: DownloadNotice? = null
        private set

    /** The files behind each button of this batch. */
    private val buttons = HashMap<Int, Set<UUID>>()
    private var button = 0

    /** Null: nothing runs any more. */
    fun show(next: DownloadNotice?) {
        val before = notice
        if (before == next) return
        notice = next
        if (next == null) {
            buttons.clear()
            when (job) {
                Job.None, Job.Ended -> Unit
                Job.Waits -> phone.unschedule()
                Job.Works, Job.Shows -> phone.finish()
            }
            job = Job.None
            return
        }
        val hasMore = before == null || !buttons.getValue(button).containsAll(next.files)
        val isNew = before == null || job == Job.Ended && hasMore
        // Also for fewer: one that the list hides now runs on, and is not to be cancelled from here.
        if (isNew || buttons.getValue(button) != next.files) buttons[++button] = next.files
        if (isNew) {
            batch++
            schedule()
        }
        if (job == Job.Shows) phone.post(next, button)
    }

    /** Android allows a job while a window is seen, and may not have when the files began. */
    fun windowCame() { if (notice != null && job == Job.None) schedule() }

    private fun schedule() { job = if (phone.schedule(batch)) Job.Waits else Job.None }

    /** Android begins a job. False: nobody waits for it any more. */
    fun started(batch: Int): Boolean = (isNow(batch) && job == Job.Waits).also { if (it) job = Job.Works }

    /** Most files are there sooner. */
    fun due(batch: Int) {
        if (!isNow(batch) || job != Job.Works) return
        job = Job.Shows
        phone.post(notice!!, button)
    }

    /** Android takes a job back, for want of a network or of coolness, or because the person wants it. True: it is to come again. */
    fun stopped(batch: Int, byPerson: Boolean): Boolean {
        if (!isNow(batch)) return false
        job = if (byPerson) Job.Ended else Job.Waits
        if (byPerson) ended()
        return !byPerson
    }

    /** Android took it away without a word, and brings it back no more. */
    fun gone(batch: Int) { if (isNow(batch)) job = Job.None }

    fun pressed(button: Int) { buttons[button]?.let(cancelled) }

    private fun isNow(batch: Int) = notice != null && batch == this.batch
}
