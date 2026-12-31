package com.plainbrowser.core.messagescore

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir

/** `attachment-more.json`: the objects of the pinned iPhone, from memory and from file to file, and what it refuses. */
class AttachmentVectorTests {
    @TempDir lateinit var folder: Path
    private val chunk = MessagesRules.attachmentChunkBytes
    private val sealed = chunk + MessagesRules.attachmentTagBytes

    /** Byte i is i mod 251, so that no two chunks are the same. */
    private fun plain(length: Int) = ByteArray(length) { (it % 251).toByte() }
    private fun file(name: String, bytes: ByteArray? = null): File = folder.resolve(name).toFile().also { if (bytes != null) it.writeBytes(bytes) }
    private fun tail(object_: ByteArray, count: Int) = object_.copyOfRange(object_.size - count, object_.size)

    /** Both ways refuse for the same reason, and the file way leaves nothing behind. */
    private fun refusal(content: ByteArray, key: Bytes32, size: ULong = content.size.toULong(), hash: Bytes32 = Crypto.sha256(content)): AttachmentError {
        val inMemory = assertThrows<AttachmentException> { AttachmentCipher.open(content, key, size, hash) }.error
        val out = file("out")
        assertEquals(inMemory, assertThrows<AttachmentException> { AttachmentCipher.openFile(file("in", content), out, key, size, hash) }.error)
        expect(!out.exists(), "a refused object left a file")
        return inMemory
    }

    private fun named(name: String) = AttachmentError.entries.first { it.name.equals(name, ignoreCase = true) }

    @Test fun `each recorded object and refusal`() = vectors("attachment-more.json") { file ->
        val key = need(Bytes32.of(file.hex("key")))
        assertEquals(listOf(9, 9, 4, 9, 6), listOf("made", "refused", "refused_otherwise", "plaintext_lengths", "chunks").map { file.rows(it).size })
        file.each("made") {
            val length = it.int("plaintext_length")
            val made = AttachmentCipher.seal(plain(length), key)
            val hash = need(Bytes32.of(it.hex("object_sha256")))
            assertEquals(it.int("object_length"), made.size)
            assertEquals(it.int("object_length").toLong(), AttachmentCipher.sealedLength(length.toLong()))
            assertEquals(it.number("chunks").toLong(), AttachmentCipher.chunkCount(length.toLong()))
            assertEquals(hash, Crypto.sha256(made))
            assertArrayEquals(it.hex("first_bytes"), made.copyOf(minOf(32, made.size)))
            assertArrayEquals(it.hex("last_bytes"), tail(made, minOf(32, made.size)))
            assertArrayEquals(plain(length), AttachmentCipher.open(made, key, made.size.toULong(), hash))
            val out = file("sealed")
            assertEquals(made.size.toULong() to hash, AttachmentCipher.sealFile(file("plain", plain(length)), out, key) {}.let { sent -> sent.size to sent.sha256 })
            expect(out.exists())
            assertArrayEquals(made, out.readBytes())
            AttachmentCipher.openFile(out, file("opened"), key, made.size.toULong(), hash)
            assertArrayEquals(plain(length), file("opened").readBytes())
            file("opened").delete()
        }
        val two = AttachmentCipher.seal(plain(2 * chunk), key)
        val one = AttachmentCipher.seal(plain(chunk), key)
        val small = AttachmentCipher.seal(plain(100), key)
        val changed = mapOf(
            "cut at the end of the first chunk" to two.copyOf(sealed), "the two chunks swapped" to tail(two, sealed) + two.copyOf(sealed),
            "the last flag on the first of two chunks" to one + tail(two, sealed), "a chunk more than there were" to one + AttachmentCipher.seal(ByteArray(0), key),
            "15 bytes" to small.copyOf(15), "nothing" to ByteArray(0), "a last chunk of 15 bytes" to one + small.copyOf(15),
            "one bit changed" to flipped(small, 3), "the last byte cut off" to small.copyOf(small.size - 1),
        )
        file.each("refused") {
            val content = changed.getValue(it.text("name"))
            assertEquals(it.int("object_length") to it.text("object_sha256"), content.size to Crypto.sha256(content).hex, "$it")
            assertEquals(named(it.text("error")), refusal(content, key), "$it")
        }
        val said = file.rows("refused_otherwise").associate { it.text("name") to it.text("error").also { _ -> it.done() } }
        assertEquals(named(said.getValue("another size than expected")), refusal(small, key, size = small.size.toULong() + 1u))
        assertEquals(named(said.getValue("another hash than expected")), refusal(small, key, hash = Bytes32.zero))
        assertEquals(named(said.getValue("another key")), refusal(small, Bytes32.zero))
        // The iPhone looks when it opens; here a key of another length cannot be made.
        assertEquals("badKey", said.getValue("a key of 31 bytes"))
        assertEquals(null, Bytes32.of(ByteArray(31)))
        file.each("plaintext_lengths") {
            assertEquals(it.numberOrNull("plaintext_length")?.toLong(), AttachmentCipher.plaintextLength(it.number("object_length").toLong()), "$it")
        }
        file.each("chunks") {
            val index = it.number("index").toLong()
            assertArrayEquals(it.hex("nonce"), AttachmentCipher.nonce(index), "$it")
            assertArrayEquals(it.hex("aad"), AttachmentCipher.aad(index, it.on("final")), "$it")
        }
    }

    @Test fun attachmentVector() {
        val a = fixture("protocol-vectors.json").row("attachment")
        val key = need(Bytes32.of(a.hex("key")))
        val plain = plain(a.int("plaintext_length"))
        val made = AttachmentCipher.seal(plain, key)
        assertEquals(a.int("object_length") to a.text("object_sha256"), made.size to Crypto.sha256(made).hex)
        assertEquals(a.number("chunks").toLong(), AttachmentCipher.chunkCount(plain.size.toLong()))
        assertEquals(a.text("chunk0_nonce") to a.text("chunk0_aad"), hexOf(AttachmentCipher.nonce(0)) to hexOf(AttachmentCipher.aad(0, false)))
    }

    /** The lengths of the protocol's state test, and the largest a number can say: no sum passes its end. */
    @Test fun attachmentFramingAndTruncation() {
        for (length in listOf(Long.MIN_VALUE, -1, 0, 15, 65_553, 65_567)) assertEquals(null, AttachmentCipher.framing(length), "$length")
        assertEquals(AttachmentCipher.Framing(1, 16), AttachmentCipher.framing(16))
        assertEquals(AttachmentCipher.Framing(1, 65_552), AttachmentCipher.framing(65_552))
        assertEquals(AttachmentCipher.Framing(2, 16), AttachmentCipher.framing(65_568))
        need(AttachmentCipher.framing(Long.MAX_VALUE)).let { assertEquals(Long.MAX_VALUE, (it.chunks - 1) * sealed + it.lastLength) }
        expect(AttachmentCipher.chunkCount(Long.MAX_VALUE) > 0)
    }

    @Test fun fileCipherStreamsAndRefusesTampering() {
        // Three full chunks and a bit: the framing's edges.
        val source = file("big.bin", plain(chunk * 3 + 17))
        val shares = mutableListOf<Double>()
        val made = AttachmentCipher.sealFile(source, file("sealed")) { shares += it }
        assertEquals(listOf(0.25, 0.5, 0.75, 1.0), shares)
        assertEquals(AttachmentCipher.sealedLength(source.length()).toULong(), made.size)
        assertArrayEquals(AttachmentCipher.seal(source.readBytes(), made.key), file("sealed").readBytes())
        AttachmentCipher.openFile(file("sealed"), file("opened"), made.key, made.size, made.sha256)
        assertArrayEquals(source.readBytes(), file("opened").readBytes())
        assertEquals(AttachmentError.BadChunk, refusal(file("sealed").readBytes().copyOf(sealed * 3), made.key))
        // A last chunk that is wrong takes the chunks before it along.
        val end = file("sealed").readBytes()
        assertEquals(AttachmentError.BadChunk, refusal(flipped(end, end.size - 1), made.key))
    }

    /** One key seals one object: the nonces begin at 0 each time. */
    @Test fun `every object has a key of its own`() {
        val source = file("plain", plain(10))
        val made = listOf(AttachmentCipher.sealFile(source, file("a")), AttachmentCipher.sealFile(source, file("b")))
        val inMemory = List(2) { AttachmentCipher.seal(plain(10)) }
        assertEquals(4, (made.map { it.key } + inMemory.map { it.first.key }).toSet().size)
        expect(made.none { it.key.isZero })
        val (sealed, content) = inMemory[0]
        assertArrayEquals(plain(10), AttachmentCipher.open(content, sealed.key, sealed.size, sealed.sha256))
        assertEquals("SealedAttachment", sealed.toString())
    }

    /** Bouncy Castle writes a part before it has looked at the tag. */
    @Test fun `nothing of a wrong part stays in the buffer`() {
        val (nonce, aad) = AttachmentCipher.nonce(0) to AttachmentCipher.aad(0, true)
        val part = ByteArray(116)
        assertEquals(116, Crypto.sealChunk(Bytes32.zero, nonce, aad, plain(100), 100, part))
        val out = ByteArray(116) { 1 }
        assertEquals(100, Crypto.openChunk(Bytes32.zero, nonce, aad, part, 116, out))
        assertArrayEquals(plain(100), out.copyOf(100))
        assertEquals(null, Crypto.openChunk(Bytes32.zero, nonce, aad, flipped(part, 115), 116, out))
        assertArrayEquals(ByteArray(116), out)
    }

    /** A file that is there already is touched only when the object is the one that was named, and goes when a chunk fails. */
    @Test fun `what is refused leaves no file of ours and takes no other`() {
        val key = Bytes32.zero
        val content = AttachmentCipher.seal(plain(100), key)
        val hash = Crypto.sha256(content)
        val out = file("out", byteArrayOf(7))
        val source = file("in", content)
        assertThrows<AttachmentException> { AttachmentCipher.openFile(source, out, key, 1u, hash) }
        assertThrows<AttachmentException> { AttachmentCipher.openFile(source, out, key, content.size.toULong(), Bytes32.zero) }
        assertArrayEquals(byteArrayOf(7), out.readBytes())
        val other = need(Bytes32.of(ByteArray(32) { 1 }))
        assertThrows<AttachmentException> { AttachmentCipher.openFile(source, out, other, content.size.toULong(), hash) }
        expect(!out.exists())
        // No place to write is an error of the phone, not of the object.
        assertThrows<IOException> { AttachmentCipher.openFile(source, File(folder.toFile(), "none/out"), key, content.size.toULong(), hash) }
        assertThrows<IOException> { AttachmentCipher.openFile(source, folder.toFile(), key, content.size.toULong(), hash) }
        expect(folder.toFile().isDirectory)
        assertThrows<IOException> { AttachmentCipher.sealFile(file("not there"), out) }
        expect(!out.exists())
        // Stopped by its caller in the middle.
        assertThrows<InterruptedException> { AttachmentCipher.sealFile(source, out) { throw InterruptedException() } }
        expect(!out.exists())
        // A size no file has.
        assertEquals(AttachmentError.BadLength, assertThrows<AttachmentException> { AttachmentCipher.openFile(source, out, key, ULong.MAX_VALUE, hash) }.error)
    }

    /** The file grows or shrinks while it is read. */
    @Test fun `a file that changes meanwhile is refused`() {
        val source = file("plain", plain(chunk * 3 + 17))
        fun sealing(change: () -> Unit) = assertThrows<AttachmentException> { AttachmentCipher.sealFile(source, file("out")) { if (it < 0.3) change() } }.error
        assertEquals(AttachmentError.BadLength, sealing { source.appendBytes(plain(5)) })
        source.writeBytes(plain(chunk * 3 + 17))
        assertEquals(AttachmentError.BadLength, sealing { java.io.RandomAccessFile(source, "rw").use { it.setLength(chunk + 5L) } })
        expect(!file("out").exists())
        // Also when all parts were full, and whenever it grows.
        for (at in listOf(0.5, 1.0)) {
            source.writeBytes(plain(chunk * 2))
            val error = assertThrows<AttachmentException> { AttachmentCipher.sealFile(source, file("out")) { if (it == at) source.appendBytes(byteArrayOf(1)) } }.error
            assertEquals(AttachmentError.BadLength, error)
            expect(!file("out").exists())
        }
    }

    /** Between the two passes over it, or while one runs. */
    @Test fun `an object is read to its length and no further`() {
        val content = AttachmentCipher.seal(plain(100), Bytes32.zero)
        val length = content.size.toLong()
        fun refused(read: () -> Unit) = assertEquals(AttachmentError.BadLength, assertThrows<AttachmentException> { read() }.error)
        assertEquals(Crypto.sha256(content), AttachmentCipher.hashOf(content.inputStream(), length))
        refused { AttachmentCipher.hashOf(content.inputStream(), length - 1) }
        refused { AttachmentCipher.hashOf(content.inputStream(), length + 1) }
        // One that never ends.
        var given = 0L
        val endless = object : java.io.InputStream() {
            override fun read(): Int = 0.also { given++ }
            override fun read(b: ByteArray, off: Int, len: Int): Int = len.also { given += len }
        }
        refused { AttachmentCipher.hashOf(endless, 200_000) }
        assertEquals(200_001, given)
        val frame = need(AttachmentCipher.framing(length))
        fun open(bytes: ByteArray) = java.io.ByteArrayOutputStream().also { AttachmentCipher.open(bytes.inputStream(), frame, it, Bytes32.zero) }.toByteArray()
        assertArrayEquals(plain(100), open(content))
        refused { open(content + 0) }
        refused { open(content.copyOf(content.size - 1)) }
        // One read may give less than it was asked for.
        val slow = object : java.io.FilterInputStream(content.inputStream()) {
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, minOf(len, 7))
        }
        val whole = java.io.ByteArrayOutputStream()
        assertDoesNotThrow { AttachmentCipher.open(slow, frame, whole, Bytes32.zero) }
        assertArrayEquals(plain(100), whole.toByteArray())
    }

    @Test fun `a length that cannot be is refused`() {
        for (length in listOf(-1, -100, Long.MIN_VALUE)) {
            assertThrows<IllegalArgumentException> { AttachmentCipher.chunkCount(length) }
            assertThrows<IllegalArgumentException> { AttachmentCipher.sealedLength(length) }
        }
        val most = need(AttachmentCipher.plaintextLength(Long.MAX_VALUE))
        assertEquals(Long.MAX_VALUE, AttachmentCipher.sealedLength(most))
        for (length in listOf(most + 1, Long.MAX_VALUE)) assertThrows<ArithmeticException> { AttachmentCipher.sealedLength(length) }
    }

    /** By whatever name: opening it for writing would empty it before the first byte is read. */
    @Test fun `a file is never written over itself`() {
        val content = AttachmentCipher.seal(plain(100), Bytes32.zero)
        val source = file("whole", content)
        val linked = Files.createLink(folder.resolve("hard"), source.toPath()).toFile()
        val symbolic = Files.createSymbolicLink(folder.resolve("soft"), source.toPath()).toFile()
        for (other in listOf(source, File(folder.toFile(), "./whole"), linked, symbolic)) for ((from, to) in listOf(source to other, other to source)) {
            assertThrows<IOException> { AttachmentCipher.sealFile(from, to) }
            assertThrows<IOException> { AttachmentCipher.openFile(from, to, Bytes32.zero, content.size.toULong(), Crypto.sha256(content)) }
            for (name in listOf(source, linked, symbolic)) assertArrayEquals(content, name.readBytes())
        }
    }
}
