package com.plainbrowser.bench.sqlite

import java.net.URI
import java.util.Locale

/** A row of the History screen, with the five columns and the decoding of iOS's `HistoryVisit+Stored.swift` at the pin. */
class HistoryVisit(val id: Long, val url: URI, val title: String?, val visitedAt: Double, val kind: Kind) {
    enum class Kind { LINK, TYPED }

    companion object {
        const val COLUMNS = "id, url, title, visitedAt, kind"

        val read = { row: Columns ->
            HistoryVisit(row.long(0), URI(row.text(1)!!), row.text(2), StoredDate.parse(row.text(3)!!), Kind.entries[row.long(4).toInt()])
        }
    }
}

/** Dates as the shared schema stores them: `yyyy-MM-dd HH:mm:ss.SSS` in UTC. */
object StoredDate {
    private const val DAY = 86_400_000L

    fun text(seconds: Double): String {
        val time = Math.round(seconds * 1000)
        val days = Math.floorDiv(time, DAY)
        val rest = Math.floorMod(time, DAY)
        val date = java.time.LocalDate.ofEpochDay(days)
        return "$date %02d:%02d:%02d.%03d".format(Locale.ROOT, rest / 3_600_000, rest / 60_000 % 60, rest / 1000 % 60, rest % 1000)
    }

    fun parse(text: String): Double {
        fun number(start: Int, end: Int): Int {
            var value = 0
            for (index in start until end) value = value * 10 + (text[index] - '0')
            return value
        }
        val days = java.time.LocalDate.of(number(0, 4), number(5, 7), number(8, 10)).toEpochDay()
        return days * 86_400.0 + number(11, 13) * 3_600 + number(14, 16) * 60 + number(17, 19) + number(20, 23) / 1000.0
    }
}
