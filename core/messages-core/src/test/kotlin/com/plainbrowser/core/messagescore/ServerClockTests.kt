package com.plainbrowser.core.messagescore

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random
import kotlin.random.nextLong
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** The server's time on this phone (MS-618): `server-time.json` and `CountdownClockTests.swift`. */
class ServerClockTests {
    private fun sample(ms: ULong, ns: ULong, boot: ULong = 1u) = ServerClock.Sample(ms, ns, boot)

    @Test fun `each recorded clock and header`() = vectors("server-time.json") { file ->
        fun Row.sample() = sample(number("server_ms"), number("continuous_ns"), number("boot")).also { done() }
        file.each("scripts") { script ->
            val name = script.text("name")
            // The iPhone's clock goes through several boots. Here each boot has a clock of its own, which is given what the one before had kept.
            val samples = script.rows("samples").map { it.sample() }
            val clock = samples.fold(ServerClock(samples.firstOrNull()?.boot ?: 1u)) { clock, it ->
                (if (it.boot == clock.boot) clock else ServerClock(it.boot, clock.sample)).observing(it)
            }
            assertEquals(script.rowOrNull("kept")?.sample(), clock.sample, name)
            script.each("asks") { ask ->
                val ns = ask.number("continuous_ns")
                val then = ServerClock(ask.number("boot"), clock.sample)
                val wall = ask.number("wall_ms")
                assertEquals(ask.number("now_ms"), then.now(ns, wall), "$name $ask")
                assertEquals(ask.number("on_the_wall_ms"), then.wallTime(ask.number("server_ms"), ns, wall), "$name $ask")
            }
        }
        file.each("headers") { assertEquals(it.numberOrNull("ms"), ServerClock.parseDateHeader(it.text("header")), "$it") }
    }

    /** A higher number is no newer boot: a phone set up from another one's backup can have a stored sample with any number. */
    @Test fun `a sample of another boot is never taken, stored or new`() {
        val own = sample(5_000_000u, 1_000_000_000u, boot = 2u)
        for (boot in listOf(0uL, 1uL, 3uL, ULong.MAX_VALUE)) for (ns in listOf(0uL, 1_000_000_000uL, 20_000_000_000uL, ULong.MAX_VALUE)) {
            val other = sample(2_000_000u, ns, boot)
            assertEquals(4_242uL, ServerClock(2u, other).now(ULong.MAX_VALUE, 4_242u), "stored $boot $ns")
            assertEquals(null, ServerClock(2u).observing(other).sample, "the first $boot $ns")
            assertEquals(own, ServerClock(2u, own).observing(other).sample, "after one of its own $boot $ns")
            assertEquals(own, ServerClock(2u, other).observing(own).sample, "before one of its own $boot $ns")
            assertEquals(5_001_000uL, ServerClock(2u, other).observing(own).observing(other).now(2_000_000_000u, 4_242u), "$boot $ns")
        }
    }

    /** One that is stored counts as if it had just come, so a slow answer does not take its place either. */
    @Test fun `a stored sample of this boot counts`() {
        val stored = sample(2_000_000u, 20_000_000_000u)
        val clock = ServerClock(1u, stored)
        assertEquals(2_001_000uL, clock.now(21_000_000_000u, 7u))
        assertEquals(stored, clock.observing(sample(1u, 19_000_000_000u)).sample)
        assertEquals(1uL, clock.observing(sample(1u, 20_000_000_001u)).sample?.serverMs)
        assertEquals(listOf(true, false, false), listOf(ServerClock(1u, stored), ServerClock(1u), ServerClock(2u)).map { it == clock })
    }

    @Test fun `every second from 1970 to 2200 reads back`() {
        val form = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).withZone(ZoneOffset.UTC)
        val random = Random(20261229)
        repeat(2_000) {
            val second = random.nextLong(1..7_289_654_399)
            val header = form.format(Instant.ofEpochSecond(second))
            assertEquals(second.toULong() * 1_000u, ServerClock.parseDateHeader(header), header)
        }
    }

    @Test fun `what is no Date header`() {
        val good = "Wed, 09 Dec 2026 21:43:37 GMT"
        assertEquals(1_796_852_617_000u, ServerClock.parseDateHeader(good))
        for (bad in listOf(
            " $good", "$good ", "$good\n", good.replace("GMT", "UTC"), good.replace("GMT", "gmt"), good.replace("Wed", "Wen"), good.replace("Dec", "Dez"),
            good.replace("09", "00"), good.replace("09", "32"), good.replace("09", "+9"), good.replace("21", "24"), good.replace("43", "60"),
            good.replace("37", "60"), good.replace("2026", "0000"), good.replace("2026", "-026"), good.replace("09", "\u0660\u0669"), good.replace("2026", "1026"),
            good.repeat(100_000),
        )) assertNull(ServerClock.parseDateHeader(bad), bad.take(60))
        assertEquals(253_402_300_799_000u, ServerClock.parseDateHeader("Fri, 31 Dec 9999 23:59:59 GMT"))
    }

    @Test fun `numbers at their ends stay times`() {
        val last = ULong.MAX_VALUE
        val clock = ServerClock(1u, sample(last - 1u, 0u))
        assertEquals(last, clock.now(last, 0u))
        assertEquals(last, ServerClock(1u, sample(0u, 0u)).wallTime(last, 0u, 5u))
        assertEquals(0uL, clock.wallTime(0u, 0u, 7u))
        // A running clock that went back is of no use, however little.
        assertEquals(9uL, ServerClock(1u, sample(50u, 1u)).now(0u, 9u))
    }
}
