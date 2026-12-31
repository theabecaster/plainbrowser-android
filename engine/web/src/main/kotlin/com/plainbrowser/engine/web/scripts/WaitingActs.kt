package com.plainbrowser.engine.web.scripts

/** What waits until a document, or one world of it, can be spoken to. Each act runs once, but for a call that nobody waits for any more: that one is let go. */
class WaitingActs<Place : Any> {
    private class Act(val run: () -> Unit) {
        var isOver = false
    }

    private val acts = HashMap<Place, MutableList<Act>>()
    private val byCall = HashMap<Long, Pair<Place, Act>>()

    /** [call] is the number of the open call it belongs to. Whether it is the first here. */
    fun add(place: Place, call: Long? = null, run: () -> Unit): Boolean {
        val here = acts.getOrPut(place) { mutableListOf() }
        val act = Act(run)
        here += act
        if (call != null) byCall[call] = place to act
        return here.size == 1
    }

    /** The place is there. */
    fun run(place: Place) = acts.remove(place).orEmpty().forEach { if (!it.isOver) it.run() }

    /** The place went before it was ever there. */
    fun end(place: Place) { acts -= place }

    /** Its caller gave up or has his answer. */
    fun over(call: Long) {
        val (place, act) = byCall.remove(call) ?: return
        act.isOver = true
        val here = acts[place] ?: return
        here -= act
        if (here.isEmpty()) acts -= place
    }

    val size get() = acts.values.sumOf { it.size }
}
