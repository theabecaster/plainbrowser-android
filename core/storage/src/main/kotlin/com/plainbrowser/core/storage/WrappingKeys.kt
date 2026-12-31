package com.plainbrowser.core.storage

import com.plainbrowser.core.signposts.CodedError
import com.plainbrowser.core.signposts.ErrorDomain

/**
 * The phone's Keystore, as far as sealed files need it (docs/plan/04, D3). Its keys never leave it, and they work only while the phone is unlocked, but for
 * those that were made to work on a locked phone too. All of it may take long, and belongs off the main thread. What it cannot do now it says with a
 * [KeyRefusal], and nothing else.
 */
interface WrappingKeys {
    /** Locked, the keys give no answer, and none of what they say counts against a file. */
    val isPhoneUnlocked: Boolean

    /** The person has unlocked the phone since it started. Before that nothing of Plain's folders can be read, and what is there looks as if it were not. */
    val wasPhoneUnlocked: Boolean

    /** The names of Plain's keys. */
    fun names(): Set<String>

    /**
     * Makes a key with a name that no key has. One with that name stays as it is, and this fails. [worksWhileLocked]: it answers from the first unlock on, also
     * while the phone is locked.
     */
    fun make(name: String, worksWhileLocked: Boolean = false)

    /** [bound] is not in the answer, and [open] needs the same. */
    fun seal(name: String, plain: ByteArray, bound: ByteArray): ByteArray

    fun open(name: String, sealed: ByteArray, bound: ByteArray): ByteArray

    /** Also when there is none. */
    fun delete(name: String)
}

/** Whether the Keystore works at all: [name] is a key that is there for this question alone. */
internal fun WrappingKeys.canMakeAndUse(name: String, worksWhileLocked: Boolean = false): Boolean = try {
    val probe = byteArrayOf(1)
    delete(name)
    make(name, worksWhileLocked)
    val works = open(name, seal(name, probe, probe), probe).contentEquals(probe)
    delete(name)
    works
} catch (_: KeyRefusal) {
    false
}

/** The Keystore did not do what it was asked. [code]: the system's own number, for the log. It carries no text, so none can hold what is secret. */
class KeyRefusal(val reason: Reason, override val code: Int = 0) : Exception(null, null), CodedError {
    enum class Reason {
        /** The phone is locked, the system failed, or it does not say why. */
        NotNow,

        /** There is no key with that name. */
        Gone,

        /** The system says that this key works no more. */
        Broken,

        /** The key works, and what it was to open is not what it sealed. */
        WrongSeal,
    }

    override val domain get() = ErrorDomain.keystore
}
