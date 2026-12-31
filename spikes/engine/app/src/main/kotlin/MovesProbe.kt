package com.plainbrowser.spike.engine

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

/**
 * Probe 3 (docs/research/engine-bars-2026-12-28.md, section 24): the engine's live view, scaled, moved, cut round and put into another pane. Under it lies a frame of our own,
 * drawn by the same formula in the same frame of the display, so the eye sees a page that is not where the app put it.
 */
class MovesProbe : Probe {
    override fun run(stage: Stage) {
        val job = stage.job.bars
        val container = stage.container
        container.setBackgroundColor(Color.parseColor(job.optString("behind").ifEmpty { "#FF00FF" }))
        stage.activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        stage.activity.window.attributes = stage.activity.window.attributes.apply { preferredRefreshRate = stage.activity.display.supportedModes.maxOf { it.refreshRate } }
        stage.record.add("room", "height" to container.height - container.paddingTop - container.paddingBottom, "width" to container.width, "hertz" to stage.activity.display.refreshRate.toDouble())
        fun begin(page: View, end: () -> Unit) {
            // Only once the page is laid out: right after `addView` it has no size (run 1).
            fun look(frames: Int) {
                val plan = MovePlan.of(page.width, page.height, page.resources.displayMetrics.density)
                when {
                    plan != null -> Rig(stage, page, plan).let { rig -> stage.main.postDelayed({ rig.play(0, end) }, job.optLong("settle", 1_000)) }
                    frames == 0 -> stage.record.add("stuck", "for" to "a size", "after" to 5_000L)
                    else -> Choreographer.getInstance().postFrameCallback { look(frames - 1) }
                }
            }
            look(600)
        }
        if (job.optBoolean("plain")) {
            val page = Stripes(stage.activity, stage.activity.resources.displayMetrics.density)
            container.addView(page, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            return begin(page) { container.removeView(page); stage.end() }
        }
        lateinit var tab: Tab
        val page = Awaited("painted", "finished") { begin(tab.view) { stage.close(tab); stage.end() } }
        tab = stage.open { events ->
            object : EngineEvents by events {
                override fun painted(by: String) { events.painted(by); page.came("painted") }
                override fun finished(isOk: Boolean) { events.finished(isOk); page.came("finished") }
            }
        }
        tab.engine.load(stage.job.base + stage.job.requests.single())
        stage.main.postDelayed({ if (page.missing.isNotEmpty()) stage.record.add("stuck", "for" to page.missing.joinToString(" and "), "after" to 5_000L) }, 5_000)
    }

    private class Rig(private val stage: Stage, private val page: View, private val plan: MovePlan) {
        private val container = stage.container
        private val density = page.resources.displayMetrics.density
        private val motions = stage.job.bars.getJSONArray("motions").let { list -> List(list.length()) { list.getJSONObject(it) } }
        /** Two half panes. `parents`: each is a parent of its own, and the page goes from one to the other. `shared`: the page keeps its one parent and gets another place in it. */
        private val hasPanes = motions.any { it.getString("kind") == "parents" }
        private val isShared = motions.any { it.getString("kind") == "shared" }
        private val backing = Backing(stage.activity, 8 * density).also { it.color = Color.parseColor(stage.job.bars.optString("frame").ifEmpty { "#E8C8FF" }) }
        private val sheet = View(stage.activity).apply { setBackgroundColor(Color.BLACK); visibility = View.INVISIBLE }
        private val panes = List(2) { FrameLayout(stage.activity) }
        private var now = plan.of(plan.whole)
        private var isInSecond = false
        private val times = FrameTimes(stage.activity.window)

        init {
            val fill = FrameLayout.LayoutParams.MATCH_PARENT
            if (hasPanes) {
                panes.forEachIndexed { i, pane -> container.addView(pane, FrameLayout.LayoutParams(fill, page.height / 2, if (i == 0) Gravity.TOP else Gravity.BOTTOM)) }
                container.removeView(page)
                panes[0].addView(page, FrameLayout.LayoutParams(fill, fill))
            } else if (isShared) {
                page.layoutParams = FrameLayout.LayoutParams(fill, page.height / 2, Gravity.TOP)
            } else {
                container.addView(backing, 0, FrameLayout.LayoutParams(fill, fill))
                container.addView(sheet, FrameLayout.LayoutParams(fill, fill))
                page.pivotX = 0f
                page.pivotY = 0f
                page.outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, now.height.roundToInt(), now.radius)
                }
                page.clipToOutline = true
            }
        }

        private fun show(to: PanePlace, behind: PanePlace = to, isSquare: Boolean = false) {
            now = plan.of(to).let { if (isSquare) it.copy(radius = 0f) else it }
            page.translationX = now.left
            page.translationY = now.top
            page.scaleX = now.scale
            page.scaleY = now.scale
            page.invalidateOutline()
            backing.show(behind)
        }

        fun play(index: Int, end: () -> Unit) {
            if (index == motions.size) {
                times.end()
                if (hasPanes) {
                    (page.parent as ViewGroup).removeView(page)
                    panes.forEach(container::removeView)
                    container.addView(page)
                } else if (!isShared) {
                    container.removeView(backing)
                    container.removeView(sheet)
                }
                return end()
            }
            val motion = motions[index]
            stage.main.postDelayed({
                times.begin()
                stage.record.add("motion", "name" to motion.getString("name"))
                val over = {
                    // The last frames' times come a little after them.
                    stage.main.postDelayed({
                        times.note(stage.record, motion.getString("name"))
                        stage.record.add("motion over", "name" to motion.getString("name"))
                        play(index + 1, end)
                    }, 100)
                    Unit
                }
                if (hasPanes || isShared) change(motion, over) else go(motion, over)
            }, motion.optLong("rest", 200))
        }

        private fun go(motion: JSONObject, over: () -> Unit) {
            val isBack = motion.optBoolean("back")
            val kind = motion.getString("kind")
            val seconds = motion.optDouble("seconds", 0.3).toFloat()
            val control = motion.optString("control")
            var moves = JSONArray()
            fun note() {
                stage.record.add("moves", "of" to motion.getString("name"), "at" to moves)
                moves = JSONArray()
            }
            var start = 0L
            var frame = 0
            var last = plan.at(kind, isBack, 0f, seconds).shown
            fun step(nanos: Long) {
                val at = nanos / 1_000_000.0
                if (start == 0L) start = nanos
                val moved = plan.at(kind, isBack, (nanos - start) / 1e9f, seconds)
                val (shown, isOver) = moved.shown to moved.isOver
                if (!(control == "skip" && frame == ODD)) show(if (control == "apart" && !isOver) last else shown, shown, control == "square")
                last = shown
                if (control == "black") sheet.visibility = if (frame in ODD..ODD + 1) View.VISIBLE else View.INVISIBLE
                moves.put(JSONArray(listOf(((at - stage.record.from) * 10).roundToInt() / 10.0, *listOf(shown.left, shown.top, shown.width, shown.height, shown.radius).map { (it * 10).roundToInt() }.toTypedArray())))
                if (moves.length() == PART) note()
                frame++
                if (!isOver || frame <= ODD + 2) return Choreographer.getInstance().postFrameCallback(::step)
                note()
                over()
            }
            Choreographer.getInstance().postFrameCallback(::step)
        }

        private fun change(motion: JSONObject, over: () -> Unit) {
            Choreographer.getInstance().postFrameCallback { nanos ->
                isInSecond = !isInSecond
                val isBlank = motion.optString("control") == "blank"
                if (isShared) {
                    // The page is attached all the time: only its place in the layout is another one.
                    page.layoutParams = (page.layoutParams as FrameLayout.LayoutParams).apply { topMargin = if (isInSecond) page.height else 0 }
                    if (isBlank) {
                        page.visibility = View.INVISIBLE
                        inFrames(3) { page.visibility = View.VISIBLE }
                    }
                } else {
                    (page.parent as ViewGroup).removeView(page)
                    val fill = FrameLayout.LayoutParams.MATCH_PARENT
                    fun add() = panes[if (isInSecond) 1 else 0].addView(page, FrameLayout.LayoutParams(fill, fill))
                    if (isBlank) inFrames(3) { add() } else add()
                }
                stage.record.add("changed", "of" to motion.getString("name"), "at" to nanos / 1_000_000 - stage.record.from, "to" to if (isInSecond) "second" else "first")
                stage.main.postDelayed(over, 500)
            }
        }

        private fun inFrames(count: Int, then: () -> Unit) {
            Choreographer.getInstance().postFrameCallback { if (count == 1) then() else inFrames(count - 1, then) }
        }
    }

    @SuppressLint("ViewConstructor")
    private class Backing(context: Context, private val edge: Float) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var place = PanePlace(0f, 0f, 0f, 0f, 0f)
        var color by paint::color

        fun show(page: PanePlace) {
            place = page
            invalidate()
        }

        override fun onDraw(canvas: Canvas) = with(place) {
            canvas.drawRoundRect(left - edge, top - edge, left + width + edge, top + height + edge, radius + edge, radius + edge, paint)
        }
    }

    private companion object {
        const val PART = 60             // frames in one line of the record: the log cuts a line at some 4,000 bytes
        const val ODD = 8               // the frame in which a control does its wrong
    }
}

/** The place of an engine's page in the runs without one: it draws the ruler's colours and does nothing else. */
@SuppressLint("ViewConstructor")
internal class Stripes(context: Context, density: Float) : View(context) {
    private val step = 40 * density
    private val paint = Paint()
    override fun onDraw(canvas: Canvas) {
        for (i in 0..(height / step).toInt()) {
            paint.color = RULER[i % RULER.size]
            canvas.drawRect(0f, i * step, width.toFloat(), (i + 1) * step, paint)
        }
    }

    private companion object {
        val RULER = listOf("#C82828", "#C87828", "#C8C828", "#28A028", "#28A0C8", "#283CC8").map(Color::parseColor)
    }
}
