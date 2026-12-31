package com.plainbrowser.core.messagescore

import java.time.LocalDate

/**
 * The server's time on this phone: one [sample] of its clock, out of the `Date` of an answer, and the time since then on a clock that runs
 * through sleep and that nobody can set (`SystemClock.elapsedRealtimeNanos`). That clock starts again with every boot, so the clock knows the
 * [boot] it runs in (`Settings.Global.BOOT_COUNT`), and a sample of any other boot is never taken, stored or new, also not one with a higher
 * number: that can come from another phone, with a backup. Without a sample the phone's own clock counts.
 */
class ServerClock(val boot: ULong, stored: Sample? = null) {
    val sample: Sample? = stored?.takeIf { it.boot == boot }

    /** The server's time in ms, the running clock at that moment in ns, and the boot. */
    data class Sample(val serverMs: ULong, val continuousNs: ULong, val boot: ULong) { override fun toString() = "Sample" }

    override fun toString() = "ServerClock"
    override fun equals(other: Any?) = other is ServerClock && boot == other.boot && sample == other.sample
    override fun hashCode() = 31 * boot.hashCode() + sample.hashCode()

    /** With [new] when that is of this boot, and the first or taken later. An answer that was slow never takes the place of a fresher one. */
    fun observing(new: Sample): ServerClock =
        if (new.boot == boot && (sample == null || new.continuousNs > sample.continuousNs)) ServerClock(boot, new) else this

    /** The server's time now, in ms. */
    fun now(continuousNs: ULong, wallMs: ULong): ULong {
        if (sample == null || continuousNs < sample.continuousNs) return wallMs
        return sample.serverMs.plusAtMost((continuousNs - sample.continuousNs) / 1_000_000u)
    }

    /** The server's instant [serverMs] on the phone's own clock, by which the system rings alarms and counts down. */
    fun wallTime(serverMs: ULong, continuousNs: ULong, wallMs: ULong): ULong {
        val server = now(continuousNs, wallMs)
        return if (serverMs >= server) wallMs.plusAtMost(serverMs - server) else wallMs - minOf(wallMs, server - serverMs)
    }

    companion object {
        // [0-9] and not \d, which also takes the digits of other scripts on a phone.
        private val DATE = Regex("(?:Mon|Tue|Wed|Thu|Fri|Sat|Sun), ([0-9]{2}) ([A-Z][a-z]{2}) ([0-9]{4}) ([0-9]{2}):([0-9]{2}):([0-9]{2}) GMT")
        private const val MONTHS = "JanFebMarAprMayJunJulAugSepOctNovDec"
        private const val LONGEST = 29

        /**
         * A `Date` header in the one form that servers send (RFC 9110, 5.6.7), "Wed, 09 Dec 2026 21:43:37 GMT", in ms. Null for any other text and
         * for what is not after 1970 began. A day that its month does not have counts on into the next month, as on the iPhone.
         */
        fun parseDateHeader(value: String): ULong? {
            if (value.length != LONGEST) return null
            val (day, name, year, hour, minute, second) = (DATE.matchEntire(value) ?: return null).destructured
            // The name begins with a capital, so it is found only where a month begins.
            val month = MONTHS.indexOf(name).takeIf { it >= 0 }?.let { it / 3 + 1 } ?: return null
            if (day.toInt() !in 1..31 || hour.toInt() > 23 || minute.toInt() > 59 || second.toInt() > 59) return null
            val days = LocalDate.of(year.toInt(), month, 1).toEpochDay() + day.toInt() - 1
            val seconds = days * 86_400 + hour.toInt() * 3_600 + minute.toInt() * 60 + second.toInt()
            return if (seconds > 0) seconds.toULong() * 1_000u else null
        }
    }
}

/** The sum, or the largest number there is: a time that is too large is far away, never long ago. */
internal fun ULong.plusAtMost(other: ULong): ULong = if (other > ULong.MAX_VALUE - this) ULong.MAX_VALUE else this + other
