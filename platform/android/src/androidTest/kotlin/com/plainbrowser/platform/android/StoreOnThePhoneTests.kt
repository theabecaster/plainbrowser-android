package com.plainbrowser.platform.android

import android.app.Application
import android.content.ComponentCallbacks2
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.signposts.MainThreadGuard
import com.plainbrowser.core.storage.Databases
import com.plainbrowser.core.storage.MemoryRelease
import com.plainbrowser.core.storage.RestoreGate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The databases with Android's own folder, main thread and call for memory. Their rules are tested in :core:storage. */
@RunWith(AndroidJUnit4::class)
class StoreOnThePhoneTests {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Before fun isolated() {
        TestIsolation.start(listOf(TestIsolation.IN_MEMORY), context.cacheDir, restored = false)
        MainThreadGuard.install { Looper.getMainLooper().isCurrentThread }
    }

    @Test fun theFolderIsTheRunsOwnAndNotAskedForOnTheMainThread() {
        assertEquals(TestIsolation.folder("Plain"), storeFolder(context))
        instrumentation.runOnMainSync { assertThrows(IllegalStateException::class.java) { storeFolder(context) } }
    }

    /** A main thread that waited for its database would never come to the end of this. */
    @Test fun theDatabasesOpenWhileTheMainThreadIsHeld() {
        val databases = Databases(RestoreGate.NothingToRestore) { storeFolder(context) }
        val profile = UUID.randomUUID()
        val opened = CountDownLatch(1)
        val migrations = AtomicReference<Set<String>>()
        instrumentation.runOnMainSync {
            CoroutineScope(Dispatchers.Default).launch {
                databases.main()
                migrations.set(databases.database(profile)!!.migrations())
                opened.countDown()
            }
            assertTrue(opened.await(20, TimeUnit.SECONDS))
        }
        assertTrue(storeFolder(context).resolve("plain.sqlite").isFile)
        assertTrue("$migrations", "android.1.tables" in migrations.get())
        val folder = storeFolder(context).resolve("Profiles/${profile.toString().uppercase()}")
        assertTrue(folder.resolve("plain.sqlite").length() > 0)
        assertTrue(runBlocking { databases.remove(profile) })
        assertFalse(folder.exists())
    }

    @Test fun androidsCallForMemoryReachesTheDatabases() {
        val releases = Semaphore(0)
        releaseMemoryWhenAsked(context, MemoryRelease { releases.release() })
        val app = context.applicationContext as Application
        for (level in listOf(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)) {
            instrumentation.runOnMainSync { app.onTrimMemory(level) }
            assertTrue("level $level", releases.tryAcquire(10, TimeUnit.SECONDS))
        }
    }
}
