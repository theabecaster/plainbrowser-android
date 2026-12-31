package com.plainbrowser.google.credentials

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.auth.blockstore.Blockstore
import com.google.android.gms.common.GoogleApiAvailabilityLight
import com.plainbrowser.engine.messages.BackupUnavailable
import com.plainbrowser.engine.messages.NoKeyBackup
import java.util.concurrent.Executor
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Block Store on an emulator with Play services and without any account: what it does on the phone itself. A reinstall, a cable and a cloud need more than that (docs/plan/04, D3). Never on a
 * person's phone. Nothing is ever given to a cloud here.
 */
@RunWith(AndroidJUnit4::class)
class BlockStoreOnAnEmulatorTests {
    private val context: Context = InstrumentationRegistry.getInstrumentation().context
    private var began = false
    private var canBeUsed = true
    private val store by lazy { BlockStoreBackup(Blockstore.getClient(context)) { canBeUsed } }

    private fun note(text: String) { val _ = Log.i("PlainSecrets", text) }

    @Before fun onlyOnAnEmulator() {
        assumeTrue(Build.HARDWARE == "ranchu")
        note("Play services: ${GoogleApiAvailabilityLight.getInstance().isGooglePlayServicesAvailable(context)}, version ${GoogleApiAvailabilityLight.getInstance().getApkVersion(context)}")
        began = true
        clean()
    }

    @After fun clean() {
        if (began) runBlocking { for (name in store.entries().keys) store.delete(name) }
    }

    @Test fun whatIsStoredComesBackUntilItIsDeleted() = runBlocking {
        withTimeout(60_000) {
            assertEquals(emptyMap<String, ByteArray>(), store.entries())
            val one = ByteArray(83) { it.toByte() }
            note("stored in ${measureTimeMillis { store.store("one", one, toCloud = false) }} ms")
            store.store("two", ByteArray(83), toCloud = false)
            store.store("two", one, toCloud = false)
            note("read in ${measureTimeMillis { assertArrayEquals(one, store.entries().getValue("one")) }} ms")
            assertEquals(setOf("one", "two"), store.entries().keys)
            assertArrayEquals("the later one", one, store.entries().getValue("two"))
            store.delete("one")
            store.delete("one")
            assertEquals(setOf("two"), store.entries().keys)
            note("the cloud's copy would be encrypted: ${store.isCloudEncrypted()}")
        }
    }

    @Test fun playServicesThatWantSomethingFirstAreNotAsked() = runBlocking {
        canBeUsed = false
        try {
            assertTrue(runCatching { store.store("one", ByteArray(83), toCloud = false) }.exceptionOrNull() is BackupUnavailable)
            assertTrue(runCatching { store.entries() }.exceptionOrNull() is BackupUnavailable)
        } finally {
            canBeUsed = true
        }
        assertEquals(emptyMap<String, ByteArray>(), store.entries())
    }

    /** Whoever asks on the main thread waits there, and nothing of it runs there. */
    @Test fun nothingRunsOnTheMainThread() = runBlocking {
        var wasMain: Boolean? = null
        val main = Handler(Looper.getMainLooper()).let { handler -> Executor { handler.post(it) } }.asCoroutineDispatcher()
        val one = BlockStoreBackup(Blockstore.getClient(context)) { true.also { wasMain = Looper.getMainLooper().isCurrentThread } }
        withContext(main) { assertEquals(emptyMap<String, ByteArray>(), one.entries()) }
        assertEquals(false, wasMain)
        assertTrue(withContext(main) { phoneKeyBackup(context) } !== NoKeyBackup)
    }
}
