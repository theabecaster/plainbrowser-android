package com.plainbrowser.core.messagescore

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.security.MessageDigest

enum class AttachmentError {
    /** No object has this length, or another was named, or the file changed while it was read. */
    BadLength,
    BadHash,

    /** A part did not open: it is not of this key, this place or this end, or a bit of it changed. */
    BadChunk,
}

class AttachmentException(val error: AttachmentError) : MessagesRefusal(error.name)

/** How an object is named to those who may open it: the key it was sealed with, and only it, its length and its SHA-256. */
data class SealedAttachment(val key: Bytes32, val size: ULong, val sha256: Bytes32) {
    override fun toString() = "SealedAttachment"
}

/**
 * Photos, videos and files (protocol 9): parts of 65,536 bytes, each sealed with ChaCha20-Poly1305. The nonce is the part's index; the index
 * and whether it is the last are authenticated, so an object that was cut or put in another order does not open.
 *
 * One buffer of a part is all that the calls with files hold. They read, write and wait for the disk: never on the main thread. An
 * [IOException] is a fault of the phone, a full disk say, and an [AttachmentException] one of the object.
 */
object AttachmentCipher {
    private const val CHUNK = MessagesRules.attachmentChunkBytes
    private const val TAG = MessagesRules.attachmentTagBytes
    private const val SEALED_CHUNK = CHUNK + TAG

    internal fun nonce(index: Long): ByteArray = ByteWriter(12).apply { u32(0u); u64(index.toULong()) }.data
    internal fun aad(index: Long, isLast: Boolean): ByteArray =
        ByteWriter(32).apply { label("plain.attachment.v1"); u64(index.toULong()); u8(if (isLast) 1 else 0) }.data

    /** At least 1: an empty file is one empty part. No file has a length below 0. */
    fun chunkCount(plaintextLength: Long): Long {
        require(plaintextLength >= 0) { "a length is not below 0" }
        return maxOf(1L, plaintextLength / CHUNK + if (plaintextLength % CHUNK == 0L) 0 else 1)
    }

    /** Refuses a length whose object no number can count, so that it never comes out small. */
    fun sealedLength(plaintextLength: Long): Long = Math.addExact(plaintextLength, chunkCount(plaintextLength) * TAG)

    internal data class Framing(val chunks: Long, val lastLength: Int) {
        /** The whole object. */
        val length: Long get() = (chunks - 1) * SEALED_CHUNK + lastLength
    }

    /** Null when nothing seals to an object of this length. */
    internal fun framing(objectLength: Long): Framing? {
        if (objectLength < TAG) return null
        val chunks = objectLength / SEALED_CHUNK + if (objectLength % SEALED_CHUNK == 0L) 0 else 1
        val last = (objectLength - (chunks - 1) * SEALED_CHUNK).toInt()
        return if (last < TAG) null else Framing(chunks, last)
    }

    fun plaintextLength(objectLength: Long): Long? = framing(objectLength)?.let { objectLength - it.chunks * TAG }

    // Files

    /**
     * Seals [source] into [destination] with a new key: the nonces begin at 0 each time, so no key may seal twice, and none can be given.
     * [progress] gets the share that is done after each part; what it throws stops the work. Whatever stops it, [destination] is gone. The two
     * must be two files: the same one, by whatever name, is refused untouched.
     */
    fun sealFile(source: File, destination: File, progress: (Double) -> Unit = {}): SealedAttachment = sealFile(source, destination, newKey(), progress)

    /** Lets the recorded objects be made again. */
    internal fun sealFile(source: File, destination: File, key: Bytes32, progress: (Double) -> Unit): SealedAttachment =
        FileInputStream(source).use { input ->
            val length = input.channel.size()
            written(source, destination) { seal(input, length, it, key, progress) }
        }

    /**
     * Opens [source] into [destination]. First its length and its SHA-256 over the whole object have to be those that were named; until then
     * [destination] is not touched. When a part does not open, [destination] is gone. The same file twice is refused, as in [sealFile].
     */
    fun openFile(source: File, destination: File, key: Bytes32, expectedSize: ULong, expectedSHA256: Bytes32) {
        FileInputStream(source).use { input ->
            val frame = framingOf(input.channel.size(), expectedSize)
            if (hashOf(input, frame.length) != expectedSHA256) throw AttachmentException(AttachmentError.BadHash)
            input.channel.position(0)
            written(source, destination) { open(input, frame, it, key) }
        }
    }

    private inline fun <T> written(source: File, destination: File, write: (OutputStream) -> T): T {
        // Opening it for writing would empty what is to be read. Links are followed.
        if (destination.exists() && Files.isSameFile(source.toPath(), destination.toPath())) throw IOException("the source is the destination")
        // Outside of what is cleaned up: what we could not open for writing is not ours to delete.
        val output = FileOutputStream(destination)
        var isWhole = false
        try {
            return output.use { out -> write(out).also { out.fd.sync() } }.also { isWhole = true }
        } finally {
            if (!isWhole) destination.delete()
        }
    }

    // In memory, for what is small: a profile photo

    fun seal(plaintext: ByteArray): Pair<SealedAttachment, ByteArray> {
        val key = newKey()
        val content = seal(plaintext, key)
        return SealedAttachment(key, content.size.toULong(), Crypto.sha256(content)) to content
    }

    internal fun seal(plaintext: ByteArray, key: Bytes32): ByteArray = ByteArrayOutputStream(sealedLength(plaintext.size.toLong()).toInt()).also {
        seal(ByteArrayInputStream(plaintext), plaintext.size.toLong(), it, key) {}
    }.toByteArray()

    fun open(content: ByteArray, key: Bytes32, expectedSize: ULong, expectedSHA256: Bytes32): ByteArray {
        val frame = framingOf(content.size.toLong(), expectedSize)
        if (Crypto.sha256(content) != expectedSHA256) throw AttachmentException(AttachmentError.BadHash)
        return ByteArrayOutputStream(content.size).also { open(ByteArrayInputStream(content), frame, it, key) }.toByteArray()
    }

    // Both

    private fun newKey(): Bytes32 = checkNotNull(Bytes32.of(ByteArray(Bytes32.SIZE).also(secureRandom::nextBytes)))

    private fun framingOf(length: Long, expectedSize: ULong): Framing =
        framing(length)?.takeIf { length.toULong() == expectedSize } ?: throw AttachmentException(AttachmentError.BadLength)

    private fun seal(input: InputStream, length: Long, output: OutputStream, key: Bytes32, progress: (Double) -> Unit): SealedAttachment {
        val chunks = chunkCount(length)
        val hash = MessageDigest.getInstance("SHA-256")
        val plain = ByteArray(CHUNK)
        val sealed = ByteArray(SEALED_CHUNK)
        var size = 0uL
        try {
            for (index in 0 until chunks) {
                val isLast = index == chunks - 1
                val count = input.fill(plain, CHUNK)
                if (count.toLong() != if (isLast) length - index * CHUNK else CHUNK.toLong()) throw AttachmentException(AttachmentError.BadLength)
                val made = Crypto.sealChunk(key, nonce(index), aad(index, isLast), plain, count, sealed)
                hash.update(sealed, 0, made)
                output.write(sealed, 0, made)
                size += made.toUInt()
                progress((index + 1).toDouble() / chunks)
            }
            // It may have grown where its last part was full.
            input.requireEnd()
        } finally {
            plain.fill(0)
        }
        return SealedAttachment(key, size, checkNotNull(Bytes32.of(hash.digest())))
    }

    /** Nothing of a part goes out before its tag was right. */
    internal fun open(input: InputStream, frame: Framing, output: OutputStream, key: Bytes32) {
        val sealed = ByteArray(SEALED_CHUNK)
        val plain = ByteArray(SEALED_CHUNK)
        try {
            for (index in 0 until frame.chunks) {
                val isLast = index == frame.chunks - 1
                val length = if (isLast) frame.lastLength else SEALED_CHUNK
                if (input.fill(sealed, length) != length) throw AttachmentException(AttachmentError.BadLength)
                val opened = Crypto.openChunk(key, nonce(index), aad(index, isLast), sealed, length, plain) ?: throw AttachmentException(AttachmentError.BadChunk)
                output.write(plain, 0, opened)
            }
            input.requireEnd()
        } finally {
            plain.fill(0)
        }
    }

    /** Of [length] bytes and no more, however long the file has become. */
    internal fun hashOf(input: InputStream, length: Long): Bytes32 {
        val hash = MessageDigest.getInstance("SHA-256")
        val part = ByteArray(SEALED_CHUNK)
        var left = length
        while (left > 0) {
            val count = input.read(part, 0, minOf(left, part.size.toLong()).toInt())
            if (count < 0) throw AttachmentException(AttachmentError.BadLength)
            hash.update(part, 0, count)
            left -= count
        }
        input.requireEnd()
        return checkNotNull(Bytes32.of(hash.digest()))
    }

    private fun InputStream.requireEnd() {
        if (read() >= 0) throw AttachmentException(AttachmentError.BadLength)
    }

    /** Reads until [count] bytes are there or the end has come, and says how many came. A single read may give fewer. */
    private fun InputStream.fill(buffer: ByteArray, count: Int): Int {
        var at = 0
        while (at < count) {
            val read = read(buffer, at, count - at)
            if (read < 0) break
            at += read
        }
        return at
    }
}
