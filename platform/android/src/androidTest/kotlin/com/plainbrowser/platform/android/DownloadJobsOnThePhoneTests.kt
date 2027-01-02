package com.plainbrowser.platform.android

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.downloadNoticeDelay
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The job and its notification as Android runs them, from a window that is seen. */
@RunWith(AndroidJUnit4::class)
class DownloadJobsOnThePhoneTests {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val notices = context.getSystemService(NotificationManager::class.java)
    private val scheduler = context.getSystemService(JobScheduler::class.java)
    private val cancels = LinkedBlockingQueue<Set<UUID>>()
    private val a = UUID(0, 1)
    private val b = UUID(0, 2)
    private val jobs = DownloadJobs(context, "Downloads", android.R.drawable.stat_sys_download, { cancels += it }) { ends.incrementAndGet() }
    private val ends = AtomicInteger()
    private val screen = instrumentation.startActivitySync(Intent(context, AccessScreen::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    init { instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS) }

    @After fun end() {
        show(null)
        instrumentation.runOnMainSync { screen.finish() }
    }

    private fun show(notice: DownloadNotice?) = instrumentation.runOnMainSync { jobs.show(notice) }
    private fun notice(text: String, percent: Int? = null, files: Set<UUID> = setOf(a)) = DownloadNotice("a.zip", text, percent, "Cancel Download", files)
    private fun shown(): Notification? = notices.activeNotifications.singleOrNull { it.id == DownloadJobs.JOB }?.notification
    private fun Notification.said(what: String) = extras.getCharSequence(what)?.toString()

    /** Android's own answer, which no event tells here. */
    private fun <T : Any> waitFor(what: String, look: () -> T?): T {
        val limit = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < limit) look()?.let { return it } ?: SystemClock.sleep(50)
        error("no $what")
    }

    @Test fun theNotificationFollowsTheFilesAndGoesWithThem() {
        show(notice("1 MB of 4 MB", 25))
        assertTrue(scheduler.getPendingJob(DownloadJobs.JOB)!!.isUserInitiated)
        val first = waitFor("notification") { shown() }
        assertEquals(listOf("a.zip", "1 MB of 4 MB", 25), listOf(first.said(Notification.EXTRA_TITLE), first.said(Notification.EXTRA_TEXT), first.extras.getInt(Notification.EXTRA_PROGRESS)))
        show(notice("2 MB of 4 MB", 50))
        val _ = waitFor("next state") { shown()?.takeIf { it.said(Notification.EXTRA_TEXT) == "2 MB of 4 MB" } }
        first.actions.single().actionIntent.send()
        assertEquals(setOf(a), cancels.poll(10, TimeUnit.SECONDS))
        show(null)
        val _ = waitFor("end") { true.takeIf { shown() == null && scheduler.getPendingJob(DownloadJobs.JOB) == null } }
    }

    @Test fun aFileThatIsThereAtOnceShowsNone() {
        show(notice("Starting"))
        val _ = waitFor("job") { DownloadJob.running }
        show(null)
        val limit = SystemClock.uptimeMillis() + FixedChoices.downloadNoticeDelay.inWholeMilliseconds + 500
        // Nothing tells of a notice that does not come.
        while (SystemClock.uptimeMillis() < limit) {
            assertNull(shown())
            SystemClock.sleep(50)
        }
        val _ = waitFor("end") { true.takeIf { scheduler.getPendingJob(DownloadJobs.JOB) == null } }
    }

    /** One that is still seen while the next file begins. */
    @Test fun aButtonCancelsWhatItWasShownFor() {
        show(notice("1 MB"))
        val first = waitFor("notification") { shown() }
        show(notice("2 MB", files = setOf(a, b)))
        val second = waitFor("next state") { shown()?.takeIf { it.said(Notification.EXTRA_TEXT) == "2 MB" } }
        first.actions.single().actionIntent.send()
        assertEquals(setOf(a), cancels.poll(10, TimeUnit.SECONDS))
        second.actions.single().actionIntent.send()
        assertEquals(setOf(a, b), cancels.poll(10, TimeUnit.SECONDS))
        show(null)
        show(notice("1 MB", files = setOf(b)))
        second.actions.single().actionIntent.send()
        val third = waitFor("the next batch") { shown()?.takeIf { it.said(Notification.EXTRA_TEXT) == "1 MB" } }
        third.actions.single().actionIntent.send()
        assertEquals("the one of before does nothing", setOf(b), cancels.poll(10, TimeUnit.SECONDS))
        assertTrue(cancels.isEmpty())
    }

    @Test fun aJobThatAndroidHasNotBegunGoesWithItsFiles() {
        instrumentation.runOnMainSync {
            jobs.show(notice("Starting"))
            jobs.show(null)
        }
        assertNull(scheduler.getPendingJob(DownloadJobs.JOB))
        assertNull(DownloadJob.running)
    }

    /** In the phone's list of what is at work. */
    @Test fun whoEndsItThereEndsTheFiles() {
        show(notice("1 MB"))
        val _ = waitFor("notification") { shown() }
        instrumentation.uiAutomation.executeShellCommand("cmd jobscheduler stop -s ${JobParameters.STOP_REASON_USER} ${context.packageName} ${DownloadJobs.JOB}").use { val _ = ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
        val _ = waitFor("end") { ends.get().takeIf { it == 1 } }
        instrumentation.runOnMainSync { jobs.windowCame() }
        assertNull("it comes again", scheduler.getPendingJob(DownloadJobs.JOB))
        val _ = waitFor("no notification") { true.takeIf { shown() == null } }
    }

    /** Android begins it again after Plain's process has died, and the files died with that. */
    @Test fun aJobOfAnEarlierProcessEndsAtOnce() {
        val job = JobInfo.Builder(DownloadJobs.JOB, ComponentName(context, DownloadJob::class.java)).setUserInitiated(true).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build()
        instrumentation.runOnMainSync { assertEquals(JobScheduler.RESULT_SUCCESS, scheduler.schedule(job)) }
        val _ = waitFor("end") { true.takeIf { scheduler.getPendingJob(DownloadJobs.JOB) == null } }
        assertNull(shown())
        assertNull(DownloadJob.running)
    }

    /** What the list hides has no button. */
    @Test fun aNoticeMayHaveNoButton() {
        show(DownloadNotice("Downloads", null, null, null, emptySet()))
        val bare = waitFor("notification") { shown() }
        assertEquals("Downloads" to null, bare.said(Notification.EXTRA_TITLE) to bare.said(Notification.EXTRA_TEXT))
        assertEquals(0, bare.actions?.size ?: 0)
    }

    /** After one batch the next has a job of its own. */
    @Test fun theNextFilesHaveTheirOwn() = repeat(2) {
        show(notice("Starting"))
        val _ = waitFor("notification") { shown() }
        show(null)
        val _ = waitFor("end") { true.takeIf { shown() == null } }
    }
}
