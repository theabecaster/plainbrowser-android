package com.plainbrowser.platform.android

import android.app.KeyguardManager
import android.content.Context
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.TabRestorationState
import com.plainbrowser.core.storage.ClearGeneration
import com.plainbrowser.core.storage.KeyLosses
import com.plainbrowser.core.storage.KeyRefusal
import com.plainbrowser.core.storage.KeyRefusal.Reason
import com.plainbrowser.core.storage.SealedFiles
import com.plainbrowser.core.storage.TabStateFiles
import com.plainbrowser.core.storage.TabStateFiles.Read
import com.plainbrowser.testing.phone.PhoneSettings
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Sets a screen lock, locks the phone and takes the lock away again. So it runs on an emulator only, and only where somebody asks for it: `-e lockPhone yes`. */
@RunWith(AndroidJUnit4::class)
class KeystoreOnALockedPhoneTests {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.context
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val folder: File = context.noBackupFilesDir.resolve("locked-tests")
    private var began = false

    private fun waitFor(what: String, holds: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 20_000
        while (!holds()) {
            check(SystemClock.elapsedRealtime() < end) { "$what: it never happened" }
            SystemClock.sleep(100)
        }
    }

    @Before fun onlyOnAnEmulator() {
        assumeTrue(PhoneSettings.isEmulator && InstrumentationRegistry.getArguments().getString("lockPhone") == "yes" && !keyguard.isDeviceSecure)
        began = true
        clean()
    }

    @After fun takeTheLockAway() {
        if (!began) return
        if (keyguard.isDeviceSecure) {
            if (keyguard.isDeviceLocked) unlock()
            PhoneSettings.clearPin(PIN)
        }
        clean()
    }

    private fun clean() {
        val keys = KeystoreKeys(context)
        for (name in keys.names()) if (name.startsWith("plain.")) keys.delete(name)
        folder.deleteRecursively()
    }

    private fun lock() {
        PhoneSettings.screenOff()
        waitFor("locked") { keyguard.isDeviceLocked }
    }

    private fun unlock() {
        PhoneSettings.screenOn()
        SystemClock.sleep(1_500)
        PhoneSettings.enter(PIN)
        waitFor("unlocked") { !keyguard.isDeviceLocked }
    }

    /** As a new process would see it. */
    private fun process(): TabStateFiles = runBlocking {
        val generation = ClearGeneration { folder }.also { it.load() }
        TabStateFiles(SealedFiles("locked-tests", KeystoreKeys(context), KeyLosses { folder }) { folder.resolve("files") }, generation)
    }

    private fun TabStateFiles.put(tab: UUID, state: TabRestorationState) = runBlocking { save(tab, isPrivate = false, state, 0); flush() }

    @Test fun aKeyWaitsForThePhoneAndOutlivesItsLock() = runBlocking {
        val (tab, late) = UUID.randomUUID() to UUID.randomUUID()
        val state = TabRestorationState("https://a.example/", "a")
        // Made while the phone has no screen lock at all, as on a new phone.
        val before = process()
        before.put(tab, state)
        PhoneSettings.setPin(PIN)
        waitFor("a screen lock") { keyguard.isDeviceSecure }
        assertEquals("a lock was added", Read.Found(state), process().read(tab))
        lock()
        val keys = KeystoreKeys(context)
        assertTrue(!keys.isPhoneUnlocked)
        val refusal = runCatching { keys.seal(keys.names().first { it.startsWith("plain.locked-tests.") }, ByteArray(32), ByteArray(1)) }.exceptionOrNull()
        assertEquals(Reason.NotNow, (refusal as? KeyRefusal)?.reason)
        // Saved as the phone locked, by the process that has the file key.
        before.put(late, state)
        assertEquals(Read.Unreadable, process().read(tab))
        assertTrue("nothing counts against it", !folder.resolve("key-loss").exists())
        unlock()
        assertEquals(listOf(Read.Found(state), Read.Found(state)), process().run { listOf(read(tab), read(late)) })
        PhoneSettings.clearPin(PIN)
        waitFor("no screen lock") { !keyguard.isDeviceSecure }
        assertEquals("the lock was removed", listOf(Read.Found(state), Read.Found(state)), process().run { listOf(read(tab), read(late)) })
    }

    private companion object {
        const val PIN = "1111"
    }
}
