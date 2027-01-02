package com.plainbrowser.platform.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.os.Process
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.browsercore.downloadNoticeDelay
import java.util.UUID

/** What the notification says. @property percent null: nobody knows how much is to come. @property cancel the word on its button. Null: it has none. @property files that the button cancels */
data class DownloadNotice(val title: String, val text: String?, val percent: Int?, val cancel: String?, val files: Set<UUID>) {
    override fun toString() = "DownloadNotice"
}

/**
 * Tells Android that the person waits for files, so that they come also when Plain is left: one user-initiated job for all of them, with the notification that such a job must have. The work is
 * not the job's: where Android refuses it, or the person allowed no notifications, the files come all the same, for as long as the process lives. [DownloadBatches] has the rules. Main thread.
 *
 * @param channel the name of these notifications in the phone's settings
 * @param cancelled the button of the notification
 * @param ended the person has ended it in the phone's list of what is at work
 */
class DownloadJobs(private val context: Context, private val channel: String, private val icon: Int, cancelled: (Set<UUID>) -> Unit, ended: () -> Unit) {
    /** Of this process alone: a button of one before does nothing. */
    private val action = "${context.packageName}.CANCEL_DOWNLOADS.${Process.getStartUptimeMillis()}"
    private val button = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = batches.pressed(intent.getIntExtra(BUTTON, 0))
    }
    internal val batches = DownloadBatches(Scheduler(), cancelled, ended)

    /** Null: nothing runs any more. */
    fun show(next: DownloadNotice?) {
        // A test run leaves nothing with the system.
        if (TestIsolation.isActive) return
        val isFirst = batches.notice == null && next != null
        if (isFirst) {
            current = this
            context.registerReceiver(button, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
            // Seen in the list, with no sound: the person has just asked for it.
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, channel, NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        }
        val isLast = batches.notice != null && next == null
        batches.show(next)
        if (isLast) {
            context.unregisterReceiver(button)
            current = null
        }
    }

    /** A window is at the front. */
    fun windowCame() = batches.windowCame()

    private inner class Scheduler : DownloadBatches.Phone {
        private val scheduler get() = context.getSystemService(JobScheduler::class.java)

        override fun schedule(batch: Int): Boolean {
            val job = JobInfo.Builder(JOB, ComponentName(context, DownloadJob::class.java)).setUserInitiated(true).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setExtras(PersistableBundle().apply { putInt(BATCH, batch) }).build()
            // No window is seen, or the phone allows no such job: then without.
            return try { scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS } catch (_: IllegalArgumentException) { false } catch (_: IllegalStateException) { false } catch (_: SecurityException) { false }
        }

        override fun unschedule() = scheduler.cancel(JOB)
        override fun finish() { DownloadJob.running?.finish() }
        override fun post(notice: DownloadNotice, cancel: Int) { DownloadJob.running?.post(notification(notice, cancel)) }
    }

    /** Each button has an intent of its own, so that one still seen does not change its files. */
    private fun notification(notice: DownloadNotice, button: Int): Notification {
        val builder = Notification.Builder(context, CHANNEL).setSmallIcon(icon).setContentTitle(notice.title).setContentText(notice.text)
            .setProgress(100, notice.percent ?: 0, notice.percent == null).setOngoing(true).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_PROGRESS)
            .setContentIntent(PendingIntent.getActivity(context, 0, opens(), PendingIntent.FLAG_IMMUTABLE))
        notice.cancel?.let {
            val cancel = PendingIntent.getBroadcast(context, button, Intent(action).setPackage(context.packageName).putExtra(BUTTON, button), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            builder.addAction(Notification.Action.Builder(null as Icon?, it, cancel).build())
        }
        return builder.build()
    }

    /** As the launcher does it: the window that was last used. Android looks for it when it is tapped, and not the main thread before. */
    private fun opens() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    companion object {
        /** Those whose files run. */
        internal var current: DownloadJobs? = null
        const val CHANNEL = "downloads"
        const val JOB = 7_190
        internal const val BATCH = "batch"
        private const val BUTTON = "button"
    }
}

/** Keeps the process at work while files come. After the process has died nothing runs, and a job that Android begins again ends at once. */
class DownloadJob : JobService() {
    private val main = Handler(Looper.getMainLooper())
    private var parameters: JobParameters? = null

    private val JobParameters.batch get() = extras.getInt(DownloadJobs.BATCH)

    override fun onStartJob(params: JobParameters): Boolean {
        val batches = DownloadJobs.current?.batches ?: return false
        val batch = params.batch
        if (!batches.started(batch)) return false
        over()
        parameters = params
        running = this
        // Android waits ten seconds for the notification.
        val _ = main.postDelayed({ batches.due(batch) }, FixedChoices.downloadNoticeDelay.inWholeMilliseconds)
        return true
    }

    internal fun post(notification: Notification) { parameters?.let { setNotification(it, DownloadJobs.JOB, notification, JOB_END_NOTIFICATION_POLICY_REMOVE) } }

    internal fun finish() {
        val params = parameters ?: return
        over()
        jobFinished(params, false)
    }

    /** The one of an earlier batch may be told late, and the next one works on. */
    override fun onStopJob(params: JobParameters): Boolean {
        if (parameters?.batch == params.batch) over()
        return DownloadJobs.current?.batches?.stopped(params.batch, byPerson = params.stopReason == JobParameters.STOP_REASON_USER) == true
    }

    override fun onDestroy() {
        parameters?.let { DownloadJobs.current?.batches?.gone(it.batch) }
        over()
        super.onDestroy()
    }

    private fun over() {
        main.removeCallbacksAndMessages(null)
        parameters = null
        if (running === this) running = null
    }

    internal companion object { var running: DownloadJob? = null }
}
