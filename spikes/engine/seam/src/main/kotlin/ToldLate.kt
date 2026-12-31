package com.plainbrowser.spike.engine

/** A fault on purpose, and one that every engine obeys: [room] hears of the bars [frames] frames late, whatever it does with them. */
class ToldLate(private val room: PageRoom, private val frames: Int) : PageRoom {
    private val waiting = ArrayDeque<BarsNow>()
    private var last: PagePlace? = null

    /** The bars are at a rest, and nothing is on its way any more. */
    fun forget() {
        waiting.clear()
        last = null
    }

    override fun place(bars: BarsNow): PagePlace {
        waiting.addLast(bars)
        val now = if (waiting.size > frames) room.place(waiting.removeFirst()) else last ?: room.place(bars)
        return now.also { last = it }
    }

    /** One more frame after the bars rested. Null when all has been told. */
    fun next(): PagePlace? = waiting.removeFirstOrNull()?.let(room::place)?.also { last = it }
}
