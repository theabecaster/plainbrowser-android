package com.plainbrowser.platform.android

import android.app.KeyguardManager
import android.content.Context
import android.os.SystemClock
import android.os.UserManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.storage.KeyLosses
import com.plainbrowser.core.storage.SealedSecrets
import com.plainbrowser.core.storage.SecretClass
import com.plainbrowser.core.storage.SecretRead
import com.plainbrowser.core.storage.SecretsUnavailable
import com.plainbrowser.testing.phone.PhoneSettings
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What of the secrets opens on a locked phone, also after a restart and before the first unlock (docs/plan/05, 2.3). The restart is between the parts, so
 * `scripts/locked-secrets-emulator.sh` runs them in turn: `-e part store`, a restart, `-e part restarted`, `-e part unlocked`. They set a screen lock and take it away, so they run on an
 * emulator only.
 */
@RunWith(AndroidJUnit4::class)
class SecretsAcrossARestartTests {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.context
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val users = context.getSystemService(UserManager::class.java)
    private val part = InstrumentationRegistry.getArguments().getString("part")
    private val folder: File = context.noBackupFilesDir.resolve("restart-tests")
    private val keys = KeystoreKeys(context)

    @Before fun onlyOnAnEmulator() { assumeTrue(PhoneSettings.isEmulator && part != null) }

    private fun waitFor(what: String, holds: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 30_000
        while (!holds()) {
            check(SystemClock.elapsedRealtime() < end) { "$what: it never happened" }
            SystemClock.sleep(100)
        }
    }

    private fun lock() {
        PhoneSettings.screenOff()
        waitFor("locked") { keyguard.isDeviceLocked }
    }

    private fun unlock() {
        PhoneSettings.screenOn()
        SystemClock.sleep(2_000)
        PhoneSettings.enter(PIN)
        waitFor("unlocked") { !keyguard.isDeviceLocked && users.isUserUnlocked }
    }

    /** As a new process has them. */
    private fun process() = SealedSecrets("plain.restart-tests", keys, KeyLosses { folder }) { folder.resolve("Keys") }
    private fun said(name: String, kind: SecretClass, isExpected: Boolean = true): Any =
        runBlocking { process().read(name, kind, isExpected) }.let { if (it is SecretRead.Present) it.value.first().toInt() else it }

    private fun nothingCounts() = assertFalse(folder.resolve("key-loss").exists())
    private fun lockedAfterAnUnlock() {
        assertEquals("a push opens", 1, said("device-key", SecretClass.Device))
        assertEquals(SecretRead.Unavailable, said("account-key.a", SecretClass.Account))
        assertEquals(SecretRead.Unavailable, said("account-key.none", SecretClass.Account))
        assertEquals(SecretRead.Absent, said("account-key.none", SecretClass.Account, isExpected = false))
        runBlocking { process().write("session", SecretClass.Device, ByteArray(32) { 3 }, replacesUnread = true) }
        assertEquals("a push can store too", 3, said("session", SecretClass.Device))
        assertTrue(runCatching { runBlocking { process().write("account-key.b", SecretClass.Account, ByteArray(32)) } }.exceptionOrNull() is SecretsUnavailable)
        nothingCounts()
    }

    @Test fun store() {
        assumeTrue(part == "store" && !keyguard.isDeviceSecure)
        runBlocking {
            process().write("device-key", SecretClass.Device, ByteArray(32) { 1 })
            process().write("account-key.a", SecretClass.Account, ByteArray(32) { 2 })
        }
        PhoneSettings.setPin(PIN)
        waitFor("a screen lock") { keyguard.isDeviceSecure }
        lock()
        lockedAfterAnUnlock()
    }

    @Test fun restarted() {
        assumeTrue(part == "restarted")
        assertFalse("nobody has unlocked it", users.isUserUnlocked)
        for (isExpected in listOf(true, false)) for (start in 1..2) {
            assertEquals(SecretRead.Unavailable, said("device-key", SecretClass.Device, isExpected))
            assertEquals(SecretRead.Unavailable, said("account-key.a", SecretClass.Account, isExpected))
        }
        assertTrue(runCatching { runBlocking { process().names() } }.exceptionOrNull() is SecretsUnavailable)
        assertTrue(runCatching { runBlocking { process().write("device-key", SecretClass.Device, ByteArray(32)) } }.exceptionOrNull() is SecretsUnavailable)
        // Why nothing may be concluded from a file that is not there.
        assertFalse("the system hides the file", folder.resolve("Keys/device-key").exists())
    }

    @Test fun unlocked() {
        assumeTrue(part == "unlocked")
        try {
            unlock()
            nothingCounts()
            assertEquals(1, said("device-key", SecretClass.Device))
            assertEquals(2, said("account-key.a", SecretClass.Account))
            lock()
            lockedAfterAnUnlock()
            unlock()
            assertEquals(2, said("account-key.a", SecretClass.Account))
            PhoneSettings.clearPin(PIN)
            waitFor("no screen lock") { !keyguard.isDeviceSecure }
            assertEquals("the lock was removed", listOf<Any>(1, 2), listOf(said("device-key", SecretClass.Device), said("account-key.a", SecretClass.Account)))
        } finally {
            PhoneSettings.clearPin(PIN)
        }
        runBlocking { process().run { delete(names().toList()) } }
        assertEquals(emptyList<String>(), keys.names().filter { it.startsWith("plain.") })
    }

    private companion object {
        const val PIN = "1111"
    }
}
