package com.plainbrowser.testing.webcontract

import android.view.View
import java.util.Locale
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** One way to load a page. [tab] is called for each turn, and gives the same one. */
class CostVariant(val name: String, val hasScripts: Boolean, val tab: suspend () -> ContractTab)

/**
 * What the scripts add to a page. Every round loads each page in every variant, in one window, and the next round goes the other way around. Only
 * differences within a round count. The first two variants are the same, without scripts: how far they are apart is what this test cannot see.
 */
class ContractCosts(private val variants: List<CostVariant>, read: (String) -> String, private val note: (String) -> Unit) : AutoCloseable {
    private class Load(val first: Double, val load: Double)

    private val server = FramesServer { read("frames/$it") }
    private var turn = 0

    fun run(activity: ContractActivity) = runBlocking {
        withContext(Dispatchers.Main) {
            withTimeout(LONGEST + 60.seconds) { compare(activity) }
        }
    }

    private suspend fun compare(activity: ContractActivity) {
        wait("a window") { activity.ground.width > 0 && activity.hasWindowFocus() }
        // By page and variant, one entry for each round.
        val found = FRAMES.associateWith { variants.map { mutableListOf<Load>() } }
        val start = TimeSource.Monotonic.markNow()
        var rounds = 0
        while (rounds < WARM_UPS + LEAST || (rounds < WARM_UPS + MOST && !isQuiet(found) && start.elapsedNow() < LONGEST)) {
            val order = if (rounds % 2 == 0) variants.indices else variants.indices.reversed()
            for (at in order) for ((frames, load) in turn(activity, variants[at])) if (rounds >= WARM_UPS) found.getValue(frames)[at] += load
            rounds++
            if (start.elapsedNow() > LONGEST) break
        }
        note("$rounds rounds in ${start.elapsedNow().inWholeSeconds} s, the first $WARM_UPS thrown away")
        for (frames in FRAMES) {
            val loads = found.getValue(frames)
            val none = loads[0]
            note("$frames frames, ${variants[0].name}: first script ${spread(none.map { it.first })} ms, load ${spread(none.map { it.load })} ms")
            for (at in 1 until variants.size) {
                note("$frames frames, ${variants[at].name}: first script ${spread(more(loads, at) { it.first })} ms more, load ${spread(more(loads, at) { it.load })} ms more")
            }
        }
        note(if (isQuiet(found)) "the control is within $NOISE ms" else "THE CONTROL IS NOT WITHIN $NOISE MS: smaller differences than its own say nothing")
    }

    /** One page that is thrown away, then each page once. */
    private suspend fun turn(activity: ContractActivity, variant: CostVariant): List<Pair<Int, Load>> {
        val tab = variant.tab()
        for (at in 0 until activity.ground.childCount) activity.ground.getChildAt(at).let { it.visibility = if (it === tab.view) View.VISIBLE else View.GONE }
        load(tab, variant, 0)
        return FRAMES.map { it to load(tab, variant, it) }
    }

    private suspend fun load(tab: ContractTab, variant: CostVariant, frames: Int): Load {
        val query = "?$frames&${++turn}"
        tab.load("${server.origin}/cost.html$query")
        wait("$query in ${variant.name}, whose title is ${tab.title}") { tab.title.startsWith("cost$query ") }
        // It tells its numbers only after two frames, with its size and whether scripts were there.
        val said = tab.title.split(' ').drop(1)
        holds(said[3] == "visible" && said[4].toInt() > 0 && said[5].toInt() > 0) { "the page was not drawn: ${tab.title}" }
        same("${variant.hasScripts}", said[6], "scripts in ${variant.name}")
        return Load(said[0].toDouble(), said[1].toDouble())
    }

    private fun more(loads: List<List<Load>>, at: Int, read: (Load) -> Double) = loads[at].zip(loads[0]) { some, none -> read(some) - read(none) }

    private fun isQuiet(found: Map<Int, List<List<Load>>>) =
        found.values.all { loads -> listOf<(Load) -> Double>({ it.first }, { it.load }).all { read -> abs(part(more(loads, 1, read), 0.5)) <= NOISE } }

    private suspend fun wait(what: String, holds: () -> Boolean) {
        // The interval of a bounded wait. The page has its numbers by then, so this adds nothing to them.
        withTimeoutOrNull(10.seconds) { while (!holds()) delay(10.milliseconds) } ?: throw AssertionError("not within 10 s: $what")
    }

    override fun close() = server.close()

    private companion object {
        const val WARM_UPS = 3
        const val LEAST = 30
        const val MOST = 60
        const val NOISE = 1.0
        val LONGEST = 130.seconds
        val FRAMES = listOf(0, 10)

        fun part(list: List<Double>, share: Double) = list.sorted().let { it[((it.size - 1) * share).toInt()] }

        /** The median and the middle half. */
        fun spread(list: List<Double>) = "%.1f (%.1f to %.1f)".format(Locale.ROOT, part(list, 0.5), part(list, 0.25), part(list, 0.75))
    }
}
