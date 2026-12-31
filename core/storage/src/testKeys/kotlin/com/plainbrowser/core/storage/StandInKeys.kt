package com.plainbrowser.core.storage

import com.plainbrowser.core.storage.KeyRefusal.Reason
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.jupiter.api.Assertions.assertTrue

/** A Keystore for the JVM. It outlives the processes of a test, and can be locked, down, slow, or without one of its keys. */
internal class StandInKeys : WrappingKeys {
    val there: MutableMap<String, ByteArray> = Collections.synchronizedMap(LinkedHashMap())

    /** What these keys answer from now on. */
    val refusals = HashMap<String, Reason>()
    var isDown = false

    /** False too when it was never unlocked. */
    override var isPhoneUnlocked = true
        get() = field && wasPhoneUnlocked
    override var wasPhoneUnlocked = true

    /** Those that work on a locked phone. */
    val whileLocked = HashSet<String>()
    val calls = AtomicInteger()
    val made = ArrayList<String>()

    /** Every secret that was opened, as it was handed out: who is done with it clears it. The word that only tries a key is none. */
    val opened: MutableList<ByteArray> = Collections.synchronizedList(ArrayList())

    /** Runs when a locked phone has said no. */
    var afterLocked: () -> Unit = {}

    /** Runs at each call. */
    var before: () -> Unit = {}

    private fun asked(name: String) {
        calls.incrementAndGet()
        before()
        if (!wasPhoneUnlocked || !isPhoneUnlocked && name !in whileLocked) {
            afterLocked()
            throw KeyRefusal(Reason.NotNow)
        }
        if (isDown) throw KeyRefusal(Reason.NotNow)
        refusals[name]?.let { throw KeyRefusal(it) }
    }

    override fun names(): Set<String> {
        calls.incrementAndGet()
        if (isDown) throw KeyRefusal(Reason.NotNow)
        return there.keys.toSet()
    }

    /** As Android's: also while the phone is locked. */
    override fun make(name: String, worksWhileLocked: Boolean) {
        calls.incrementAndGet()
        if (isDown) throw KeyRefusal(Reason.NotNow)
        assertTrue(name !in there, "a key takes the place of $name")
        there[name] = ByteArray(32).also(SecureRandom()::nextBytes)
        made += name
        if (worksWhileLocked) whileLocked += name
    }

    override fun seal(name: String, plain: ByteArray, bound: ByteArray): ByteArray {
        asked(name)
        val nonce = ByteArray(12).also(SecureRandom()::nextBytes)
        return nonce + cipher(Cipher.ENCRYPT_MODE, name, nonce, bound).doFinal(plain)
    }

    override fun open(name: String, sealed: ByteArray, bound: ByteArray): ByteArray {
        asked(name)
        if (sealed.size <= 12) throw KeyRefusal(Reason.WrongSeal)
        return try {
            cipher(Cipher.DECRYPT_MODE, name, sealed.copyOf(12), bound).doFinal(sealed, 12, sealed.size - 12).also { if (!name.endsWith("check")) opened += it }
        } catch (_: GeneralSecurityException) {
            throw KeyRefusal(Reason.WrongSeal)
        }
    }

    override fun delete(name: String) {
        calls.incrementAndGet()
        if (isDown) throw KeyRefusal(Reason.NotNow)
        there -= name
    }

    private fun cipher(mode: Int, name: String, nonce: ByteArray, bound: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(there[name] ?: throw KeyRefusal(Reason.Gone), "AES"), GCMParameterSpec(128, nonce))
        updateAAD(bound)
    }
}
