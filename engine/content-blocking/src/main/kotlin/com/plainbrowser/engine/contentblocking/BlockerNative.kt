package com.plainbrowser.engine.contentblocking

import java.nio.ByteBuffer

/**
 * The calls into `libplainblocker.so` (rust/jni/src/lib.rs, which has the same numbers). Texts go over as UTF-8 bytes. No call throws, but for
 * the JVM's own OutOfMemoryError where one answers with an array. None keeps a reference to an array or a buffer. The set of engines is the
 * library's own; nothing here can outlive it.
 */
internal interface BlockerCalls {
    /** [build] is the word of the index. The engines go over as direct buffers, whole, wherever their positions are. */
    fun load(build: ByteArray, network: ByteBuffer, pages: ByteBuffer, cookies: ByteBuffer): Int
    fun build(lists: Array<ByteArray>, cookieBanners: Int): Int
    fun unload(): Int
    fun freeOld(): Int

    /** Lets more matches run at once in the set in use. Takes tens of milliseconds the first time; the set answers meanwhile. */
    fun widen(): Int
    fun decide(url: ByteArray, source: ByteArray, kind: Int, switches: Int): Int
    fun hideRules(page: ByteArray, switches: Int): ByteArray?
    fun hideByName(cookieBanners: Boolean, names: ByteArray, exceptions: ByteArray): ByteArray?
}

internal object BlockerNative : BlockerCalls {
    init { System.loadLibrary("plainblocker") }

    external override fun load(build: ByteArray, network: ByteBuffer, pages: ByteBuffer, cookies: ByteBuffer): Int
    external override fun build(lists: Array<ByteArray>, cookieBanners: Int): Int
    external override fun unload(): Int
    external override fun freeOld(): Int
    external override fun widen(): Int
    external override fun decide(url: ByteArray, source: ByteArray, kind: Int, switches: Int): Int
    external override fun hideRules(page: ByteArray, switches: Int): ByteArray?
    external override fun hideByName(cookieBanners: Boolean, names: ByteArray, exceptions: ByteArray): ByteArray?
}

/** What a call answers in its low byte: a [BlockDecision], or why there is none. */
internal object Answer {
    const val LOW = 0xff

    /** The rules in use are of no use any more. Every other number is about the one question, or about files that were refused. */
    const val BROKEN = 19

    /** Beside it: an old set waits for [BlockerCalls.freeOld]. */
    const val OLD_WAITS = 0x100

    /** The same in the first byte of an answer of bytes. */
    const val OLD_IN_BYTES = 0x80
}
