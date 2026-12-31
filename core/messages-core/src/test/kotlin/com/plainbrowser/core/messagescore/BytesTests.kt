package com.plainbrowser.core.messagescore

import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows

/** The primitives of `KeysAndBytesTests.swift`, and what the Swift types cannot get wrong but the JVM's can. */
class BytesTests {
    @Test fun primitivesAreBigEndianAndStrict() {
        val w = ByteWriter()
        w.u8(1)
        w.u16(0x0203)
        w.u32(0x0405_0607u)
        w.u64(0x0809_0A0B_0C0D_0E0FuL)
        w.label("ab")
        assertEquals("0102030405060708090a0b0c0d0e0f026162", hexOf(w.data))
        fun read() = ByteReader(w.data).also { r ->
            assertEquals(1, r.u8())
            assertEquals(0x0203, r.u16())
            assertEquals(0x0405_0607u, r.u32())
            assertEquals(0x0809_0A0B_0C0D_0E0FuL, r.u64())
        }
        refuses(CanonicalError.BadLabel) { read().label("ac") }
        val r = read()
        r.label("ab")
        r.finish()
        refuses(CanonicalError.Truncated) { r.u8() }
        refuses(CanonicalError.TrailingBytes) { ByteReader(byteArrayOf(1)).finish() }
    }

    @Test fun numbersWithTheHighBitSetStayUnsigned() {
        val w = ByteWriter()
        w.u8(255)
        w.u16(0xFFFE)
        w.u32(0xFFFF_FFFDu)
        w.u64(0xFFFF_FFFF_FFFF_FFFCuL)
        assertEquals("fffffefffffffdfffffffffffffffc", hexOf(w.data))
        val r = ByteReader(w.data)
        assertEquals(255, r.u8())
        assertEquals(0xFFFE, r.u16())
        assertEquals(0xFFFF_FFFDu, r.u32())
        assertEquals(0xFFFF_FFFF_FFFF_FFFCuL, r.u64())
        r.finish()
        for (wrong in listOf(-1, 256)) assertThrows<IllegalArgumentException> { ByteWriter().u8(wrong) }
        for (wrong in listOf(-1, 65536)) assertThrows<IllegalArgumentException> { ByteWriter().u16(wrong) }
    }

    @Test fun aReadPastTheEndIsTruncatedAndTakesNothing() {
        val r = ByteReader(ByteArray(7))
        refuses(CanonicalError.Truncated) { r.u64() }
        refuses(CanonicalError.Truncated) { r.bytes(8) }
        refuses(CanonicalError.Truncated) { r.bytes(-1) }
        refuses(CanonicalError.Truncated) { r.bytes(Int.MAX_VALUE) }
        refuses(CanonicalError.Truncated) { r.id() }
        refuses(CanonicalError.Truncated) { r.b32() }
        assertEquals(7, r.remaining)
        // A label that says it is longer than what is left.
        refuses(CanonicalError.Truncated) { ByteReader(byteArrayOf(5, 0x61)).label("a") }
        // One that is a beginning of the wanted one, and one that goes on after it.
        refuses(CanonicalError.BadLabel) { ByteReader(byteArrayOf(1, 0x61, 0x62)).label("ab") }
        refuses(CanonicalError.BadLabel) { ByteReader(byteArrayOf(2, 0x61, 0x62)).label("a") }
    }

    @Test fun labelsAreShortAscii() {
        assertThrows<IllegalArgumentException> { ByteWriter().label("é") }
        assertThrows<IllegalArgumentException> { ByteWriter().label("a".repeat(256)) }
        assertEquals("ff" + "61".repeat(255), hexOf(ByteWriter().apply { label("a".repeat(255)) }.data))
    }

    @Test fun idsAreLowercaseUUIDsOrderedBytewise() {
        val a = uuid("01a23e59-d788-77ed-85e7-19a7d552df44")
        assertEquals("01a23e59-d788-77ed-85e7-19a7d552df44", a.uuidString)
        assertEquals("01a23e59d78877ed85e719a7d552df44", a.hex)
        assertEquals(a, ID16.of(a.bytes))
        assertNull(ID16.parse("01A23E59-D788-77ED-85E7-19A7D552DF44"))
        assertNull(ID16.parse("01a23e59d78877ed85e719a7d552df44"))
        assertNull(ID16.parse("01a23e59-d788-77ed-85e7-19a7d552df4"))
        assertNull(ID16.of(ByteArray(15)))
        assertNull(ID16.of(ByteArray(17)))
        expect(ID16(1u, 0u) > ID16(0u, ULong.MAX_VALUE))
        expect(ID16(1u, 1u) < ID16(1u, 2u))
        // Above 2^63, where the JVM's own numbers turn negative.
        expect(ID16(0x8000_0000_0000_0000uL, 0u) > ID16(0x7FFF_FFFF_FFFF_FFFFuL, 0u))
        expect(ID16(0u, 0x8000_0000_0000_0000uL) > ID16(0u, 0x7FFF_FFFF_FFFF_FFFFuL))
    }

    @Test fun theOrderOfIdsIsTheOrderOfTheirHex() {
        val random = Random(16)
        val ids = List(500) { need(ID16.of(random.nextBytes(16))) }
        assertEquals(ids.map { hexOf(it.bytes) }.sorted(), ids.sorted().map { hexOf(it.bytes) })
        for (id in ids) {
            assertEquals(hexOf(id.bytes), id.hex)
            assertEquals(java.util.UUID(id.hi.toLong(), id.lo.toLong()).toString(), id.uuidString)
            assertEquals(id, ID16.parse(id.uuidString))
        }
    }

    @Test fun base64URLHasOneSpellingPerValue() {
        assertEquals("-_8", Base64URL.encode(byteArrayOf(0xFB.toByte(), 0xFF.toByte())))
        assertArrayEquals(byteArrayOf(0xFB.toByte(), 0xFF.toByte()), Base64URL.decode("-_8"))
        assertNull(Base64URL.decode("-_8="))
        assertNull(Base64URL.decode("+/8"))
        assertNull(Base64URL.decode("-_9"))
        assertNull(Base64URL.decode("a"))
        assertArrayEquals(ByteArray(0), Base64URL.decode(""))
    }

    /** The label is compared as UTF-8, as on the iPhone: "?" is what ASCII makes of any other letter. */
    @Test fun aLabelThatIsNotASCIIIsNotAQuestionMark() {
        refuses(CanonicalError.BadLabel) { ByteReader(byteArrayOf(1, 0x3F)).label("é") }
        ByteReader(byteArrayOf(2, 0xC3.toByte(), 0xA9.toByte())).label("é")
    }

    /** All texts of up to three characters: as many are taken as there are byte strings of up to two bytes, each once. */
    @Test fun noByteStringHasTwoTexts() {
        val signs = ('A'..'Z') + ('a'..'z') + ('0'..'9') + listOf('-', '_', '=', '+', '/', ' ', '\n', '.', 'é', 'Ａ')
        val seen = HashSet<String>()
        val texts = signs.asSequence().map { "$it" } + signs.flatMap { a -> signs.map { "$a$it" } } +
            signs.asSequence().flatMap { a -> signs.asSequence().flatMap { b -> signs.asSequence().map { "$a$b$it" } } }
        for (text in texts) {
            assertNull(assertDoesNotThrow<ByteArray?>(text) { Base64Padded.decode(text) }, "with padding a text has four characters, or eight")
            val bytes = Base64URL.decode(text) ?: continue
            expect(seen.add(hexOf(bytes)), text)
            assertEquals(text, Base64URL.encode(bytes))
        }
        assertEquals(256 + 65536, seen.size)
    }

    @Test fun hexTakesBothCasesAndWritesSmallLetters() {
        assertEquals("00ff1a", Hex.encode(byteArrayOf(0, -1, 0x1A)))
        assertArrayEquals(byteArrayOf(-1, 0x1A), Hex.decode("fF1a"))
        assertArrayEquals(ByteArray(0), Hex.decode(""))
        for (bad in listOf("f", "fff", "0g", " f", "-1", "+1", "０１", "é")) assertNull(Hex.decode(bad), bad)
    }

    @Test fun aKeyIsAValueOf32BytesThatNobodyCanChange() {
        val raw = ByteArray(32) { it.toByte() }
        val key = need(Bytes32.of(raw))
        raw[0] = 9
        key.raw[1] = 9
        assertEquals("000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f", key.hex)
        assertEquals(key, Bytes32.of(ByteArray(32) { it.toByte() }))
        assertEquals(key.hashCode(), need(Bytes32.of(ByteArray(32) { it.toByte() })).hashCode())
        assertNotEquals(key, Bytes32.zero)
        expect(Bytes32.zero.isZero && !key.isZero)
        assertNull(Bytes32.of(ByteArray(31)))
        assertNull(Bytes32.of(ByteArray(33)))
    }
}
