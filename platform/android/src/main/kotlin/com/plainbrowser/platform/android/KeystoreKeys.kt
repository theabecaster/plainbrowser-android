package com.plainbrowser.platform.android

import android.app.KeyguardManager
import android.content.Context
import android.os.UserManager
import android.security.KeyStoreException
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.signposts.MainThreadGuard
import com.plainbrowser.core.storage.KeyRefusal
import com.plainbrowser.core.storage.KeyRefusal.Reason
import com.plainbrowser.core.storage.WrappingKeys
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Before the names of Plain's keys. An isolated run has its own, so it never sees or deletes one of the person's. */
val keyNames: String get() = if (TestIsolation.isActive) TestIsolation.storeName else "plain"

/**
 * Android's Keystore (docs/plan/04, D3): AES-256-GCM keys that never leave it. They work only while the phone is unlocked, but for those of what a push needs. They do not ask for the person, for
 * the lock of the private tabs does that. They are not in StrongBox, which is slow and not in every phone, and nothing here needs it.
 *
 * Makers differ in what they throw. So only what clearly says that a key is gone or broken is taken for that; everything else is "not now".
 */
class KeystoreKeys(context: Context) : WrappingKeys {
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val users = context.getSystemService(UserManager::class.java)

    override val wasPhoneUnlocked: Boolean get() = users.isUserUnlocked
    override val isPhoneUnlocked: Boolean get() = wasPhoneUnlocked && !keyguard.isDeviceLocked

    override fun names(): Set<String> = asking { store().aliases().toList().toSet() }

    override fun make(name: String, worksWhileLocked: Boolean) = asking {
        // The Keystore would put the new one in its place.
        if (store().containsAlias(name)) throw KeyRefusal(Reason.NotNow)
        val spec = KeyGenParameterSpec.Builder(name, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(KEY_BITS)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUnlockedDeviceRequired(!worksWhileLocked)
            .build()
        val _ = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).apply { init(spec) }.generateKey()
    }

    override fun seal(name: String, plain: ByteArray, bound: ByteArray): ByteArray = asking {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key(name)) }
        cipher.updateAAD(bound)
        val sealed = cipher.doFinal(plain)
        check(cipher.iv.size == NONCE)
        cipher.iv + sealed
    }

    override fun open(name: String, sealed: ByteArray, bound: ByteArray): ByteArray = asking {
        if (sealed.size <= NONCE) throw KeyRefusal(Reason.WrongSeal)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key(name), GCMParameterSpec(TAG_BITS, sealed, 0, NONCE)) }
        cipher.updateAAD(bound)
        cipher.doFinal(sealed, NONCE, sealed.size - NONCE)
    }

    override fun delete(name: String) = asking { store().run { if (containsAlias(name)) deleteEntry(name) } }

    private fun key(name: String): SecretKey = store().getKey(name, null) as? SecretKey ?: throw KeyRefusal(Reason.Gone)

    internal companion object {
        const val PROVIDER = "AndroidKeyStore"
        fun store(): KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_BITS = 256
        private const val NONCE = 12
        private const val TAG_BITS = 128

        fun <T> asking(work: () -> T): T {
            MainThreadGuard.check()
            return try {
                work()
            } catch (refusal: KeyRefusal) {
                throw refusal
            } catch (error: Exception) {
                throw refusal(error)
            }
        }

        /**
         * What [error] says of the key. Evidence is: no key of that name, the system's "corrupted", its "permanently invalidated", and a seal that does not
         * match. An `UnrecoverableKeyException` alone, a `ProviderException` and all others give no reason, and nothing is lost for them. Neither its text nor itself goes on: it may name the key.
         */
        fun refusal(error: Exception): KeyRefusal {
            val causes = generateSequence<Throwable>(error) { it.cause }.take(8).toList()
            val system = causes.firstNotNullOfOrNull { it as? KeyStoreException }
            val code = system?.numericErrorCode ?: 0
            return KeyRefusal(
                when {
                    causes.any { it is KeyPermanentlyInvalidatedException } -> Reason.Broken
                    // The system's own error under it names no reason.
                    causes.any { it is AEADBadTagException } -> Reason.WrongSeal
                    causes.any { it is UserNotAuthenticatedException } -> Reason.NotNow
                    system != null -> reason(system)
                    else -> Reason.NotNow
                },
                code,
            )
        }

        private fun reason(error: KeyStoreException) = when {
            error.numericErrorCode == KeyStoreException.ERROR_KEY_DOES_NOT_EXIST -> Reason.Gone
            error.numericErrorCode == KeyStoreException.ERROR_KEY_CORRUPTED -> Reason.Broken
            else -> Reason.NotNow
        }
    }
}
