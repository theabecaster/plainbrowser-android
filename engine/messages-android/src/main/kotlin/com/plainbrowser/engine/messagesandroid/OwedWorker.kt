package com.plainbrowser.engine.messagesandroid

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkRequest
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.workDataOf
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.browsercore.owedTimedWorkDelay
import com.plainbrowser.engine.messages.BootTime
import com.plainbrowser.engine.messages.OwedClock
import com.plainbrowser.engine.messages.OwedDelivery
import com.plainbrowser.engine.messages.OwedJob
import com.plainbrowser.engine.messages.WorkQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.nanoseconds

/** The process's one core. Whoever builds a worker must not wait for it, so the worker asks. Null: this build has no Messages store yet (05 M7.2). */
fun interface CoreProvider { suspend fun delivery(): OwedDelivery? }

/** Which unique work does a job, and how. The names stay for good: WorkManager keeps them over an update. */
private val OwedJob.workName get() = when (this) {
    OwedJob.OUTBOX -> "outbox"
    OwedJob.SETTLE -> "outbox-reply-settle"
    OwedJob.LATER -> "outbox-waiting"
}

/** Which jobs a worker of this process has begun, before it asked for the core. One that got no core is not among them. */
private val begun: MutableSet<OwedJob> = ConcurrentHashMap.newKeySet()

/** The way to WorkManager. The records are the truth: a work lost here is asked for again by the next scan. */
class OwedQueue(private val context: Context) : WorkQueue {
    override fun isBegun(job: OwedJob) = job.isDoneBy(begun)

    /** Returns once WorkManager has stored it. An isolated run has no works: they would outlive it, and belong to the person's store. */
    override suspend fun enqueue(job: OwedJob, isFound: Boolean): String? {
        if (TestIsolation.isActive) return null
        val request = OneTimeWorkRequest.Builder(OwedWorker::class.java).setInputData(workDataOf(JOB to job.name, FOUND to isFound)).apply {
            if (job != OwedJob.SETTLE) setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            if (job == OwedJob.LATER) {
                // Whoever asks for this has just tried, or is trying.
                setInitialDelay(FixedChoices.owedTimedWorkDelay.inWholeMilliseconds, TimeUnit.MILLISECONDS)
                setBackoffCriteria(BackoffPolicy.EXPONENTIAL, WorkRequest.DEFAULT_BACKOFF_DELAY_MILLIS, TimeUnit.MILLISECONDS)
            } else {
                setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            }
        }.build()
        // Never appended: a work whose process died waits 30 s and more for its next try, no longer as an urgent one, and all that is appended waits with it.
        // The one that is replaced may be running. It ends the read or the message it is at, and this one waits for that inside OwedWork.
        val policy = if (job.keepsItsWait(isFound)) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE
        WorkManager.getInstance(context).enqueueUniqueWork(job.workName, policy, request).await()
        return request.id.toString()
    }

    override suspend fun cancelLater() {
        if (TestIsolation.isActive) return
        WorkManager.getInstance(context).cancelUniqueWork(OwedJob.LATER.workName).await()
    }
}

/** Never answers "failed": what is owed would then wait for the next start of Plain. */
internal class OwedWorker(context: Context, parameters: WorkerParameters, private val provider: CoreProvider) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        // Android started a work of the person's inside a test's process. The test's store owes nothing, so the work would end as done.
        if (TestIsolation.isActive) return Result.retry()
        val job = OwedJob.valueOf(inputData.getString(JOB)!!)
        begun += job
        val delivery = try {
            provider.delivery() ?: return Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            begun -= job
            return Result.retry()
        }
        return if (delivery.work(job, isFound = inputData.getBoolean(FOUND, false), id = id.toString())) Result.retry() else Result.success()
    }
}

private const val JOB = "job"
private const val FOUND = "found"

/** WorkManager calls it on a thread of its own and waits: it builds the worker and nothing else. */
class OwedWorkerFactory(private val provider: CoreProvider) : WorkerFactory() {
    override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker? =
        if (workerClassName == OwedWorker::class.java.name) OwedWorker(appContext, workerParameters, provider) else null
}

class PhoneClock(private val context: Context) : OwedClock {
    override fun sinceBoot() = BootTime(
        SystemClock.elapsedRealtimeNanos().nanoseconds,
        try { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT) } catch (_: Settings.SettingNotFoundException) { null },
    )

    override fun wall() = Clock.System.now()
}
