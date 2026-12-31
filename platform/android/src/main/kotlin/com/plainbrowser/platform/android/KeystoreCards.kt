package com.plainbrowser.platform.android

import android.app.KeyguardManager
import android.content.Context
import android.security.KeyStoreException
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import com.plainbrowser.core.storage.CardStore
import com.plainbrowser.core.storage.CardVault
import com.plainbrowser.core.storage.KeyRefusal
import com.plainbrowser.core.storage.KeyRefusal.Reason
import com.plainbrowser.platform.android.KeystoreKeys.Companion.PROVIDER
import com.plainbrowser.platform.android.KeystoreKeys.Companion.asking
import com.plainbrowser.platform.android.KeystoreKeys.Companion.store
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher

/**
 * The pair of the cards in Android's Keystore (docs/plan/04, D13). A strong biometric or the screen lock opens it for one use. A new fingerprint leaves it as
 * it is, as on the iPhone; the end of the screen lock ends it for good.
 *
 * [isSoftwareEnough]: an emulator has no safe hardware to keep a key in. On a phone a key outside of it is not good enough.
 */
class KeystoreCards(context: Context, private val name: String = "$keyNames.autofill.card", private val isSoftwareEnough: Boolean = false) : CardVault {
    /** Of the phone itself: a context on a virtual device always hears "no lock". */
    private val keyguard = context.createDeviceContext(Context.DEVICE_ID_DEFAULT).getSystemService(KeyguardManager::class.java)

    /** The pair is as it should be, seen by this process. */
    @Volatile private var isChecked = false

    override val isDeviceSecure: Boolean get() = keyguard.isDeviceSecure

    override fun publicKey(): PublicKey {
        // Its end is wanted at once: a decryption that nobody ends takes one of the few places that the Keystore has.
        val refusal = try {
            asking { val _ = cipher().doFinal(ByteArray(KEY_BITS / 8) { 1 }) }
            null
        } catch (refusal: KeyRefusal) {
            refusal
        }
        // Without a person nothing else than this is an answer of a pair that is as it should be.
        if (refusal?.code != KeyStoreException.ERROR_USER_AUTHENTICATION_REQUIRED) throw refusal ?: KeyRefusal(Reason.NotNow)
        return asking { usable(store().getCertificate(name)?.publicKey ?: throw KeyRefusal(Reason.NotNow)) }
    }

    override fun make(): PublicKey = asking {
        delete()
        val spec = KeyGenParameterSpec.Builder(name, KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(KEY_BITS)
            .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
            .setUserAuthenticationRequired(true)
            .setUserAuthenticationParameters(0, OWNERS)
            .setInvalidatedByBiometricEnrollment(false)
            .build()
        val pair = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, PROVIDER).apply { initialize(spec) }.generateKeyPair()
        if (!isAsWanted(pair.private)) {
            delete()
            throw KeyRefusal(Reason.NotNow)
        }
        isChecked = true
        usable(pair.public)
    }

    override fun cipher(): Cipher = asking {
        Cipher.getInstance(CardStore.PADDING_NAME).apply { init(Cipher.DECRYPT_MODE, key(), CardStore.PADDING) }
    }

    /** `containsAlias` says no when the service fails too. This throws then, and does nothing when there is no pair. */
    override fun delete() = asking {
        isChecked = false
        store().deleteEntry(name)
    }

    private fun key(): PrivateKey {
        // Null is the service's own "key not found", here and nowhere else in this class: when it fails, `getKey` throws.
        val key = store().getKey(name, null) ?: throw KeyRefusal(Reason.Gone)
        if (key !is PrivateKey) throw KeyRefusal(Reason.NotNow)
        // The process that made it may have died before its check.
        if (!isChecked && !isAsWanted(key)) {
            delete()
            throw KeyRefusal(Reason.Gone)
        }
        isChecked = true
        return key
    }

    private fun isAsWanted(key: PrivateKey): Boolean {
        val info = KeyFactory.getInstance(key.algorithm, PROVIDER).getKeySpec(key, KeyInfo::class.java)
        return info.isUserAuthenticationRequired && info.userAuthenticationValidityDurationSeconds == 0 && info.userAuthenticationType == OWNERS &&
            (isSoftwareEnough || info.securityLevel != KeyProperties.SECURITY_LEVEL_SOFTWARE)
    }

    /** For the ordinary provider: the Keystore's own key object would lead the seal through the Keystore. */
    private fun usable(key: PublicKey): PublicKey = KeyFactory.getInstance(KeyProperties.KEY_ALGORITHM_RSA).generatePublic(X509EncodedKeySpec(key.encoded))

    private companion object {
        const val KEY_BITS = 2048
        const val OWNERS = KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL
    }
}
