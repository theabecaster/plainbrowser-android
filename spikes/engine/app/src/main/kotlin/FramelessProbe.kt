package com.plainbrowser.spike.engine

import android.graphics.Color
import android.graphics.Insets
import android.os.SystemClock
import android.view.Choreographer
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

/**
 * Frameless mode (docs/research/engine-bars-2026-12-28.md, section 30): the page gets its one change, then Plain's bar and the system's bars leave over it; on the way back they come over a still page, and the change follows their rest.
 *
 * The way of the upper edge: `together`, the view's edge and the page's scroll place in one frame of ours; `held`, the view's edge waits until the engine tells of the new scroll place;
 * `never`, the view has lain under the clock from the beginning.
 */
class FramelessProbe : Probe {
    override fun run(stage: Stage) {
        val window = stage.activity.window
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply { preferredRefreshRate = stage.activity.display.supportedModes.maxOf { it.refreshRate } }
        val container = stage.container
        val clock = container.paddingTop
        val swipe = container.paddingBottom
        // From here on the probe alone says where things lie: the padding would move the page by itself as the system's bars go.
        // The keyboard alone goes on to the engine, by what it covers of the engine's view.
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        var rig: Rig? = null
        container.setOnApplyWindowInsetsListener { _, insets -> rig?.told(insets) ?: WindowInsets.CONSUMED }
        container.setPadding(0, 0, 0, 0)
        container.setBackgroundColor(Color.MAGENTA)
        lateinit var tab: Tab
        var speak: OwnWorld? = null
        // A page that is still loading says no `finished` for as long as the motions last.
        val signs = if (stage.job.bars.optBoolean("loading")) arrayOf("painted") else arrayOf("painted", "finished")
        val page = Awaited(*signs) {
            // The page goes to its place in its own `load`.
            stage.main.postDelayed({ rig = Rig(stage, tab, clock, swipe, speak).also { it.begin { stage.close(tab); stage.end() } } }, 1_000)
        }
        tab = stage.open { events ->
            object : EngineEvents by events {
                override fun painted(by: String) { events.painted(by); page.came("painted") }
                override fun finished(isOk: Boolean) { events.finished(isOk); if ("finished" in signs) page.came("finished") }
            }
        }
        tab.view.layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        tab.engine.behind(Color.MAGENTA)
        stage.job.bars.optString("lift_script").ifEmpty { null }?.let { script ->
            speak = checkNotNull(tab.engine.inOwnWorld(script) { stage.record.add("lift", "said" to it) }) { "this engine's host has no world of our own" }
        }
        tab.engine.load(stage.job.base + stage.job.requests.single())
        stage.main.postDelayed({ if (page.missing.isNotEmpty()) stage.record.add("stuck", "for" to page.missing.joinToString(" and "), "after" to 5_000L) }, 5_000)
    }

    private class Rig(private val stage: Stage, private val tab: Tab, private val clock: Int, swipe: Int, private val speak: OwnWorld?) {
        private val job = stage.job.bars
        private val container = stage.container
        private val density = stage.activity.resources.displayMetrics.density
        private val whole = container.height
        private val bar = swipe + (job.getDouble("bottom") * density).roundToInt()
        private val edge = (44 * density).roundToInt()              // framelessEdgeHeight
        private val way: String = job.getString("way")
        private val hasBand = job.optBoolean("band")                // the view stops above the strip, and nothing of the page is lifted
        private val motions = job.getJSONArray("motions").let { list -> List(list.length()) { list.getJSONObject(it) } }
        private val system = checkNotNull(stage.activity.window.insetsController)
        private val ground = View(stage.activity).apply { setBackgroundColor(Color.rgb(0x20, 0x20, 0x20)) }     // above the page, where it does not reach up
        private val shownBar = View(stage.activity).apply { setBackgroundColor(Color.rgb(0xF0, 0xF0, 0xF0)) }
        private val rest = if (way == "never") 0 else clock         // the view's upper edge with the bars shown
        private var place = PagePlace(rest, 0)
        private var keys = 0
        private var onKeys: (() -> Unit)? = null
        private val now get() = SystemClock.uptimeMillis() - stage.record.from

        fun begin(end: () -> Unit) {
            system.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            container.addView(ground, 0, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, rest, Gravity.TOP))
            container.addView(shownBar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, bar, Gravity.BOTTOM))
            put(PagePlace(rest, height(rest, bar)))
            stage.record.add("room", "whole" to whole, "clock" to clock, "bar" to bar, "edge" to edge, "place" to (tab.engine.scrollPlace ?: -1))
            stage.main.postDelayed({
                play(0) {
                    container.removeView(ground)
                    container.removeView(shownBar)
                    system.show(WindowInsets.Type.systemBars())
                    end()
                }
            }, 500)
        }

        /** The window's insets changed. What the engine's view is told: the keyboard, less what lies between the view's lower edge and the glass's. */
        fun told(insets: WindowInsets): WindowInsets {
            val covered = insets.getInsets(WindowInsets.Type.ime()).bottom
            if (covered != keys) {
                keys = covered
                stage.record.add("keys", "at" to now, "height" to covered)
                onKeys?.invoke()
            }
            val below = whole - place.top - place.height
            return WindowInsets.Builder().setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, maxOf(0, covered - below))).build()
        }

        private fun height(top: Int, covered: Int) = whole - top - covered

        private fun put(next: PagePlace) {
            place = next
            tab.view.place(next)
            if (ground.layoutParams.height != next.top) ground.layoutParams = ground.layoutParams.apply { height = next.top }
        }

        private var tapPlace: Int? = null
        private var isBroughtBack = false

        private fun play(index: Int, end: () -> Unit) {
            val motion = motions.getOrNull(index) ?: return end()
            // An engine leaves the page where the keyboard made it scroll (WebView 186 px further, run 1, w9): the next tap would land beside the field.
            if (motion.has("tap")) {
                val now = tab.engine.scrollPlace
                val first = tapPlace ?: now.also { tapPlace = it }
                if (now != null && first != null && now != first && !isBroughtBack) {
                    isBroughtBack = true
                    check(tab.engine.scrollBy(first - now)) { "this engine cannot scroll" }
                    stage.main.postDelayed({ play(index, end) }, 400)
                    return
                }
                isBroughtBack = false
            }
            val name = motion.getString("name")
            stage.record.add("motion", "name" to name, "place" to (tab.engine.scrollPlace ?: -1))
            fun over() {
                stage.record.add("motion over", "name" to name, "place" to (tab.engine.scrollPlace ?: -1), "top" to place.top)
                play(index + 1, end)
            }
            // Pictures of the page at rest before anything moves.
            stage.main.postDelayed({
                if (motion.has("pinch")) pinch(motion.getDouble("pinch").toFloat()) { stage.main.postDelayed({ over() }, 900) }
                else if (motion.has("idle")) stage.main.postDelayed({ over() }, motion.getLong("idle"))
                else if (motion.has("tap")) field(motion.getDouble("tap")) { over() }
                else move(motion.getBoolean("back"), motion.optString("control")) { stage.main.postDelayed({ over() }, 500) }
            }, 300)
        }

        /** The bars go or come, with the page's one change before they go or after they have come. */
        private fun move(isBack: Boolean, control: String, over: () -> Unit) {
            val spring = if (isBack) Settle(bar.toFloat(), 0f, 0f, 0.35f) else Settle(0f, bar.toFloat(), 0f, 0.35f)
            val isLate = control == "late" && !isBack
            val moves = JSONArray()
            var begun = 0L
            var hasChanged = false
            fun change() {
                hasChanged = true
                change(isBack, control)
            }
            fun step(nanos: Long) {
                val at = nanos / 1_000_000
                if (begun == 0L) {
                    // One frame for the page alone; the first in which a bar moves is the next.
                    begun = at
                    if (isBack) system.show(WindowInsets.Type.systemBars()) else system.hide(WindowInsets.Type.systemBars())
                    if (isLate) ground.visibility = View.INVISIBLE
                    if (!isBack && !isLate && control != "during") change()
                    return Choreographer.getInstance().postFrameCallback(::step)
                }
                val gone = spring.at((at - begun) / 1000f)
                val isOver = spring.isOver((at - begun) / 1000f)
                shownBar.translationY = gone
                moves.put(JSONArray(listOf(at - stage.record.from, gone.toDouble())))
                if (control == "during" && !hasChanged && at - begun > 120) change()
                if (!isOver) return Choreographer.getInstance().postFrameCallback(::step)
                stage.record.add("rests", "at" to at - stage.record.from)
                if (!hasChanged) change()
                ground.visibility = View.VISIBLE
                stage.record.add("moves", "at" to moves)
                over()
            }
            Choreographer.getInstance().postFrameCallback(::step)
        }

        /** The person taps a field: the keyboard comes and with its first sign the bars; it leaves, and after a quiet moment they go. The app's sign is the script's report of the focus, which this spike does not have. */
        private fun field(down: Double, over: () -> Unit) {
            val x = container.width * 0.4f
            val y = (rest + down * density).toFloat()
            fun leaves() {
                onKeys = {
                    if (keys == 0) {
                        onKeys = null
                        stage.main.postDelayed({ move(isBack = false, control = "") { stage.main.postDelayed(over, 700) } }, 400)     // framelessReturnWait
                    }
                }
                stage.record.add("keys leave", "at" to now)
                system.hide(WindowInsets.Type.ime())
            }
            onKeys = {
                if (keys > 0) {
                    onKeys = null
                    move(isBack = true, control = "") { stage.main.postDelayed({ leaves() }, 1_500) }
                }
            }
            stage.record.add("tap", "at" to now, "y" to y.toDouble())
            val start = SystemClock.uptimeMillis()
            touch(MotionEvent.ACTION_DOWN, start, x, y)
            stage.main.postDelayed({ touch(MotionEvent.ACTION_UP, start, x, y) }, 60)
        }

        /** Two fingers go apart by [by] low on the page, and then one pulls the page up, so that the glass shows the page's lower edge again. */
        private fun pinch(by: Float, over: () -> Unit) {
            val x = container.width / 2f
            val y = whole * 0.8f
            val near = 60 * density
            var start = 0L
            var frame = 0
            fun fingers(action: Int, half: Float) {
                val ids = Array(2) { MotionEvent.PointerProperties().apply { id = it; toolType = MotionEvent.TOOL_TYPE_FINGER } }
                val places = Array(2) { MotionEvent.PointerCoords().apply { this.x = x + if (it == 0) -half else half; this.y = y; pressure = 1f; size = 1f } }
                val count = if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP) 1 else 2
                val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, count, ids, places, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
                stage.activity.window.decorView.dispatchTouchEvent(event)
                event.recycle()
            }
            fun pull(nanos: Long) {
                if (start == 0L) { start = SystemClock.uptimeMillis(); touch(MotionEvent.ACTION_DOWN, start, x, y) }
                frame++
                touch(if (frame <= 60) MotionEvent.ACTION_MOVE else MotionEvent.ACTION_UP, start, x, y - minOf(frame, 60) * whole * 0.6f / 60)
                if (frame <= 60) Choreographer.getInstance().postFrameCallback(::pull) else over()
            }
            fun step(nanos: Long) {
                if (start == 0L) {
                    start = SystemClock.uptimeMillis()
                    fingers(MotionEvent.ACTION_DOWN, near)
                    fingers(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), near)
                }
                frame++
                fingers(MotionEvent.ACTION_MOVE, near * (1 + (by - 1) * minOf(frame, 48) / 48))
                if (frame <= 52) return Choreographer.getInstance().postFrameCallback(::step)
                fingers(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), near * by)
                fingers(MotionEvent.ACTION_UP, near * by)
                start = 0
                frame = 0
                stage.main.postDelayed({ Choreographer.getInstance().postFrameCallback(::pull) }, 300)
            }
            Choreographer.getInstance().postFrameCallback(::step)
        }

        private fun touch(action: Int, start: Long, x: Float, y: Float) {
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            stage.activity.window.decorView.dispatchTouchEvent(event)
            event.recycle()
        }

        private fun change(isBack: Boolean, control: String) {
            val to = when {
                way == "never" -> TopChange.entering(0, 0)
                isBack -> TopChange.leaving(clock, place.top)
                else -> TopChange.entering(clock, tab.engine.scrollPlace ?: 0)
            }
            val height = height(to.top, if (isBack) bar else if (hasBand) edge else 0)
            stage.record.add("change", "at" to now, "top" to to.top, "height" to height, "scroll" to to.scroll, "place" to (tab.engine.scrollPlace ?: -1))
            if (control == "twice") {
                put(PagePlace(to.top, (place.height + height) / 2))
                stage.main.postDelayed({ put(PagePlace(to.top, height)) }, 100)
            } else {
                // Held: the lower edge at once, the upper with the engine's word.
                put(PagePlace(if (way == "held" && to.scroll != 0) place.top else to.top, height))
            }
            // Told with the new size: the page draws both together, if it is quick enough.
            speak?.say(JSONObject().put("on", !isBack).put("strip", edge).put("width", container.width).toString())
            if (to.scroll == 0 || control == "unscrolled") return
            if (way == "held") {
                var hasCome = false
                fun came(why: String) {
                    if (hasCome) return
                    hasCome = true
                    tab.engine.onScrolled = null
                    stage.record.add("edge follows", "at" to now, "why" to why)
                    put(PagePlace(to.top, height))
                }
                tab.engine.onScrolled = { came("told") }
                stage.main.postDelayed({ came("waited") }, 250)
            }
            check(tab.engine.scrollBy(to.scroll)) { "this engine cannot scroll" }
        }
    }
}
