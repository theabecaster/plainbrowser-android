package com.plainbrowser.platform.android

import android.content.Context
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.storage.KeyLosses
import com.plainbrowser.core.storage.SealedSecrets
import com.plainbrowser.core.storage.SecretClass
import com.plainbrowser.core.storage.SecretRead
import java.io.File
import java.security.KeyStore
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import kotlin.system.measureNanoTime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The secrets of Messages under the phone's own Keystore (docs/plan/05, 2.3). The keys are those of the test app, and go with it. The phone is unlocked and stays so. */
@RunWith(AndroidJUnit4::class)
class SecretsOnThePhoneTests {
    private val context: Context = InstrumentationRegistry.getInstrumentation().context
    private val keys = KeystoreKeys(context)
    private val folder: File = context.noBackupFilesDir.resolve("secrets-tests")
    private val names = "plain.secrets-tests"

    @Before @After fun clean() {
        for (name in keys.names()) if (name.startsWith("plain.")) keys.delete(name)
        folder.deleteRecursively()
    }

    private fun process() = SealedSecrets(names, keys, KeyLosses { folder }) { folder.resolve("Keys") }
    private fun secret(value: Int) = ByteArray(32) { value.toByte() }
    private fun said(name: String, kind: SecretClass, isExpected: Boolean = true): Any =
        runBlocking { process().read(name, kind, isExpected) }.let { if (it is SecretRead.Present) it.value.first().toInt() else it }

    private fun wrapping() = keys.names().filter { it.startsWith("plain.") }.toSet()

    /** As plain values: 256 bits, GCM alone, no question to the person, inside the Keystore's own hardware where there is one, and not in StrongBox. */
    @Test fun bothClassesHaveAKeyOfTheirOwn() = runBlocking {
        process().write("device-key", SecretClass.Device, secret(1))
        process().write("account-key.a", SecretClass.Account, secret(2))
        assertEquals(setOf("$names.device.1", "$names.account.1"), wrapping())
        for (name in wrapping()) {
            val key = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(name, null) as SecretKey
            val info = SecretKeyFactory.getInstance(key.algorithm, "AndroidKeyStore").getKeySpec(key, KeyInfo::class.java) as KeyInfo
            assertEquals(256, info.keySize)
            assertEquals(listOf(KeyProperties.BLOCK_MODE_GCM), info.blockModes.toList())
            assertEquals(KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT, info.purposes)
            assertFalse(info.isUserAuthenticationRequired)
            assertTrue(info.securityLevel != KeyProperties.SECURITY_LEVEL_STRONGBOX)
            assertEquals("it never leaves the Keystore", null, key.encoded)
        }
        assertEquals(1, said("device-key", SecretClass.Device))
        assertEquals(2, said("account-key.a", SecretClass.Account))
    }

    /** What a system update may do: a key goes behind our back. */
    @Test fun aKeyThatIsDeletedBehindOurBackIsLostAtTheSecondStart() = runBlocking {
        for (kind in SecretClass.entries) {
            val alias = "$names.${if (kind == SecretClass.Device) "device" else "account"}"
            process().write("one", kind, secret(1))
            keys.delete("$alias.1")
            assertEquals(SecretRead.Unavailable, said("one", kind))
            assertEquals(SecretRead.Lost, said("one", kind))
            assertEquals(setOf("one.lost1"), folder.resolve("Keys").list()!!.toSet())
            assertEquals(emptySet<String>(), wrapping())
            process().write("one", kind, secret(2))
            assertEquals(setOf("$alias.2"), wrapping())
            assertEquals(2, said("one", kind))
            process().delete(listOf("one"))
            assertEquals(emptySet<String>(), wrapping())
            clean()
        }
    }

    /** Every place of the file: none opens, and the phone's Keystore says why. */
    @Test fun aChangedByteIsSaidToBeOne() = runBlocking {
        process().write("device-key", SecretClass.Device, secret(1))
        val file = folder.resolve("Keys/device-key")
        val whole = file.readBytes()
        for (at in listOf(0, 5, 9, 12, 21, 33, 40, whole.size - 1)) {
            file.writeBytes(whole.clone().also { it[at] = (it[at].toInt() xor 1).toByte() })
            assertEquals("byte $at", SecretRead.Unavailable, said("device-key", SecretClass.Device))
            assertEquals("byte $at", SecretRead.Lost, said("device-key", SecretClass.Device))
            folder.deleteRecursively()
            assertTrue(file.parentFile!!.mkdirs())
        }
        for (size in listOf(0, 12, 21, 22, 34, 49, 50, whole.size - 1)) {
            file.writeBytes(whole.copyOf(size))
            assertEquals("$size bytes", SecretRead.Unavailable, said("device-key", SecretClass.Device))
            assertEquals("$size bytes", SecretRead.Lost, said("device-key", SecretClass.Device))
            folder.deleteRecursively()
            assertTrue(file.parentFile!!.mkdirs())
        }
    }

    /** For the log: what a push pays for one secret. */
    @Test fun whatASecretCosts() = runBlocking {
        val process = process()
        process.write("device-key", SecretClass.Device, secret(1))
        fun median(work: suspend () -> Unit) = List(20) { measureNanoTime { runBlocking { work() } } }.sorted()[10] / 1000
        val read = median { val _ = process.read("device-key", SecretClass.Device, true) }
        var value = 1
        val write = median { process.write("session", SecretClass.Device, secret(++value), replacesUnread = true) }
        Log.i("PlainSecrets", "read $read us, write $write us")
        Unit
    }
}
