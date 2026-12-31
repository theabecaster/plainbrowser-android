package com.plainbrowser.platform.android

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The same cases run in both builds (`plain.releaseTests`): a debug process dies of them, a release process does not notice.
 * Only the network ends a release process too: that is Android's own rule for every app. */
@RunWith(AndroidJUnit4::class)
class DebugGuardsTests {
    private val context: Context = InstrumentationRegistry.getInstrumentation().context
    private val isDebug = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    private val told = LinkedBlockingQueue<String>()

    /** "answered" or "died". */
    private inline fun <reified Deed : GuardedService> outcome(crash: String = STRICT): String {
        val began = System.currentTimeMillis()
        val replies = Messenger(object : Handler(Looper.getMainLooper()) {
            override fun handleMessage(message: Message) { told += "answered" }
        })
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                Messenger(service).send(Message.obtain().apply { replyTo = replies })
            }
            override fun onServiceDisconnected(name: ComponentName) { told += "died" }
        }
        val intent = Intent(context, Deed::class.java)
        assertTrue(context.bindService(intent, connection, Context.BIND_AUTO_CREATE))
        val outcome = told.poll(20, TimeUnit.SECONDS) ?: "silent"
        context.unbindService(connection)
        if (outcome == "died") {
            // scripts/lib/run_tests.py counts every crash of ours that no test announced.
            InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
                putString("plainExpectedCrash", crash)
                putString("plainExpectedProcess", "${context.packageName}:${Deed::class.java.simpleName}")
            })
            // The system notes the reason a moment after it says that the process is gone.
            val limit = began + 30_000
            var exit: ApplicationExitInfo? = null
            while (exit == null && System.currentTimeMillis() < limit) {
                exit = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 0)
                    .firstOrNull { it.timestamp >= began && it.processName.endsWith(Deed::class.java.simpleName) }
            }
            assertEquals("${exit?.description}", ApplicationExitInfo.REASON_CRASH, exit?.reason)
        }
        return outcome
    }

    private val broken = if (isDebug) "died" else "answered"

    @Test fun aDiskReadOnTheMainThreadEndsADebugBuild() = assertEquals(broken, outcome<ReadDisk>())
    @Test fun aDiskWriteOnTheMainThreadEndsADebugBuild() = assertEquals(broken, outcome<WriteDisk>())
    @Test fun aNetworkCallOnTheMainThreadEndsEveryBuild() = assertEquals("died", outcome<UseNetwork>(if (isDebug) STRICT else "NetworkOnMainThreadException"))
    @Test fun aBlockingEntryPointOnTheMainThreadEndsADebugBuild() = assertEquals(broken, outcome<PassBoundary>("blocking work on the main thread"))

    @Test fun anotherThreadMayDoAllOfIt() = assertEquals("answered", outcome<ReadDiskElsewhere>())

    /** The control: the same read lives when nobody installed the guards, so it is the guards that end it. */
    @Test fun withoutTheGuardsTheReadLives() = assertEquals("answered", outcome<ReadDiskUnguarded>())

    private companion object { const val STRICT = "StrictMode ThreadPolicy violation" }
}
