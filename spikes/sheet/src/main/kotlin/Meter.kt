package com.plainbrowser.spike.sheet

import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.FrameMetrics
import android.view.View
import android.view.ViewTreeObserver
import android.view.Window
import java.util.concurrent.atomic.AtomicBoolean

/** Everything that is measured goes to the log as `SP11 <word> <key>=<number> ...`, for driver/judge.py. Times are milliseconds after the tap. */
object Meter {
    private val thread by lazy { HandlerThread("meter").apply { start() } }
    private val handler by lazy { Handler(thread.looper) }

    /** Of this start: the driver reads its own lines by it and no older ones. */
    var id = "0"

    fun say(text: String) { Log.i("SP11", "$id $text") }

    // --- Frames of any window, from one mark to the next ---

    private class Frame(val vsync: Long, val total: Long, val deadline: Long, val main: Long, val parts: String)

    private val frames = mutableListOf<Frame>()

    fun follow(window: Window) = window.addOnFrameMetricsAvailableListener({ _, all, _ ->
        val main = listOf(FrameMetrics.INPUT_HANDLING_DURATION, FrameMetrics.ANIMATION_DURATION, FrameMetrics.LAYOUT_MEASURE_DURATION, FrameMetrics.DRAW_DURATION).sumOf(all::getMetric)
        synchronized(frames) {
            frames += Frame(all.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP), all.getMetric(FrameMetrics.TOTAL_DURATION), all.getMetric(FrameMetrics.DEADLINE), main, parts(all))
        }
    }, handler)

    private fun parts(all: FrameMetrics) = listOf(
        "delay" to FrameMetrics.UNKNOWN_DELAY_DURATION, "input" to FrameMetrics.INPUT_HANDLING_DURATION, "animation" to FrameMetrics.ANIMATION_DURATION,
        "layout" to FrameMetrics.LAYOUT_MEASURE_DURATION, "draw" to FrameMetrics.DRAW_DURATION, "sync" to FrameMetrics.SYNC_DURATION,
        "commands" to FrameMetrics.COMMAND_ISSUE_DURATION, "swap" to FrameMetrics.SWAP_BUFFERS_DURATION, "gpu" to FrameMetrics.GPU_DURATION,
    ).joinToString(" ") { (name, part) -> "$name=%.1f".format(java.util.Locale.ROOT, all.getMetric(part) / 1e6) } + " first=${all.getMetric(FrameMetrics.FIRST_DRAW_FRAME)}"

    fun mark(name: String) {
        val all = synchronized(frames) { frames.sortedBy { it.vsync }.also { frames.clear() } }
        // Before the finger left it is the activity's own start.
        if (name == "opening") for (frame in all) if (frame.total > frame.deadline) {
            say("late at=%.1f total=%.1f ".format(java.util.Locale.ROOT, (frame.vsync - openedBy) / 1e6, frame.total / 1e6) + frame.parts)
        }
        if (all.isEmpty()) return say("frames name=$name count=0")
        fun List<Double>.at(share: Double) = sorted().let { it[((it.size - 1) * share).toInt()] }
        fun Double.short() = "%.1f".format(java.util.Locale.ROOT, this)
        val totals = all.map { it.total / 1e6 }
        // A pause of more than a tenth of a second is no missed frame: nothing moved.
        val gaps = all.zipWithNext { a, b -> (b.vsync - a.vsync) / 1e6 }.filter { it in 1.0..100.0 }
        val beat = if (gaps.isEmpty()) 0.0 else gaps.at(0.5)
        val missed = gaps.sumOf { maxOf(0, Math.round(it / beat).toInt() - 1) }
        say("frames name=$name count=${all.size} late=${all.count { it.total > it.deadline }} missed=$missed beat=${beat.short()} p50=${totals.at(0.5).short()} p90=${totals.at(0.9).short()} p99=${totals.at(0.99).short()} most=${totals.max().short()} main50=${all.map { it.main / 1e6 }.at(0.5).short()} main99=${all.map { it.main / 1e6 }.at(0.99).short()}")
    }

    // --- One opening ---

    private var tap = 0L
    /** The tap that opened the sheet; the later ones are others. */
    private var openedBy = 0L
    private val steps = mutableListOf<Pair<String, Long>>()

    /** A moment on the main thread between the finger and the first frame that moves. */
    fun step(name: String) { if (steps.none { it.first == name }) steps += name to System.nanoTime() }
    @Volatile private var moved = 0L
    @Volatile private var filled = 0L
    private val contentDrawn = AtomicBoolean()
    private var where: () -> Float? = { null }
    private var before: Float? = null
    private var rests = 0
    private var restAt = 0L
    private var isOpening = false
    private var count = 0
    private val shown = LongArray(4)

    fun tapped(at: Long) { tap = at; if (!isOpening) { steps.clear(); step("touch") } }

    /** [where] says where the sheet stands, in pixels from the top; null before it has a place. [from] is the place it comes from, null for the first that it says. */
    fun opens(from: Float?, where: () -> Float?) {
        this.where = where
        openedBy = tap
        before = from
        moved = 0
        filled = 0
        rests = 0
        count = 0
        contentDrawn.set(false)
        isOpening = true
    }

    fun drewContent() { if (isOpening) contentDrawn.set(true) }

    /** Looks at each frame of the window that [view] is in, after its layout and before it is drawn. */
    fun watch(view: View) {
        val tree = view.viewTreeObserver
        tree.addOnPreDrawListener(ViewTreeObserver.OnPreDrawListener {
            if (isOpening) look(view)
            true
        })
    }

    private fun look(view: View) {
        val place = where() ?: return
        count++
        val old = before
        if (old == null) before = place
        val moves = old != null && kotlin.math.abs(old - place) >= 1f
        if (moves) before = place
        val isFirstMove = moves && moved == 0L
        if (isFirstMove) moved = -1
        val frame = count
        if (frame <= 4) step("frame$frame")
        view.viewTreeObserver.registerFrameCommitCallback {
            val now = System.nanoTime()
            if (frame <= 4) shown[frame - 1] = now
            if (isFirstMove) moved = now
            if (filled == 0L && contentDrawn.get()) filled = now
        }
        if (moves || moved == 0L) { rests = 0; restAt = System.nanoTime() } else rests++
        // Both ask for no frame at rest, so the end is looked for a little later too.
        view.removeCallbacks(ended)
        view.postDelayed(ended, 400)
    }

    private val ended = Runnable {
        if (!isOpening) return@Runnable
        isOpening = false
        fun ms(at: Long) = if (at <= 0) "-1" else "%.1f".format(java.util.Locale.ROOT, (at - openedBy) / 1e6)
        say("steps " + steps.joinToString(" ") { (name, at) -> "$name=${ms(at)}" } + shown.withIndex().joinToString("") { (at, time) -> " shown${at + 1}=${ms(time)}" })
        say("open moved=${ms(moved)} content=${ms(filled)} rest=${ms(restAt)} traversals=$count")
    }
}
