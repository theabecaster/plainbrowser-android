package com.plainbrowser.spike.engine

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.Choreographer
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

/**
 * One motion of the bars (docs/research/engine-bars-2026-12-28.md). Lengths in dp, times in ms.
 *
 * [touch]: `view`, the engine gets the finger in its view as Android gives it; `screen`, as if the view had stayed where it was.
 */
private class Motion(json: JSONObject, density: Float) {
    val name: String = json.getString("name")
    val isBack = json.optBoolean("back")

    /** The rests it goes between: `shown`, `pill`, `gone`. */
    val from: String = json.optString("from", if (isBack) "gone" else "shown")
    val to: String = json.optString("to", if (isBack) "shown" else "gone")
    val finger = FingerPath(json.getDouble("way").toFloat() * density * if (isBack) -1 else 1, json.getLong("ms"), json.optLong("rest"))
    val moves = json.optBoolean("moves", true)
    val touch: String = json.optString("touch", "view")
    val seconds = if (to == "gone") 0.35f else 0.25f          // iOS: Motion.toolbarHide, toolbarSnap
    val coast = json.getLong("coast")

    /** For an engine that loses the finger's speed in a view that goes along: the shell tells it, right after the finger's `up`, or after a `cancel` in its place. */
    val cure: String = json.optString("cure")

    /** The bars go with the finger, or only once it has left. */
    val isAfter = json.optBoolean("after")

    /** So many ms after the finger left, a second one comes down, goes its own way and leaves. */
    val stop = json.optLong("stop", -1)
    val second = FingerPath(json.optDouble("second_way", 0.0).toFloat() * density * if (isBack) -1 else 1, json.optLong("second_ms", 50), json.optLong("second_rest"))

    /** Bars that are on their way stand still while the second finger is down, and go on from there. */
    val waits = json.optBoolean("waits")

    /** The bar that is gone does not go with the finger: its snap starts under the finger, as on the iPhone. */
    val isReveal = json.optBoolean("reveal")

    /**
     * When the page gets its new size in a motion that makes it shorter: an expand, and a collapse that ends at the pill. `near`: the bar is within a pixel of its end. `exact`: at it, as in runs 1 to 4. `start`: as the snap starts. `kept`: the same, once the
     * rows that the page loses are copied, and they stay under the bar's way. `arrive`: so early that the engine's two pictures end as the bar arrives.
     */
    val moment: String = json.optString("moment").ifEmpty { "arrive" }

    /** An expand's snap turns round so many frames after the page was told its new size, and the bar goes back where it came from. */
    val turn = json.optInt("turn", -1)

    /** No motion at all for so many ms: the page is left alone. */
    val idle = json.optLong("idle")

    /** The page goes back to its start before the motion. */
    val isFromStart = json.optBoolean("from_start")

    /** One thing done wrong on purpose. */
    val control: String = json.optString("control")
}

/**
 * Bars of flat colour over a page, moved by a written finger and the spring after it, in the frames of the display. What becomes of it is the eye's word;
 * the record says where everything was put in each frame.
 */
class BarsProbe : Probe {
    override fun run(stage: Stage) {
        val job = stage.job.bars
        val density = stage.activity.resources.displayMetrics.density
        fun dp(name: String) = (job.getDouble(name) * density).roundToInt()
        val container = stage.container
        // Behind the page: a colour that the eye tells from every page, or for a person's eye the page's own ground.
        val ground = job.optString("behind").ifEmpty { null }?.let(Color::parseColor) ?: MAGENTA
        container.setBackgroundColor(ground)
        // This window alone asks for the display's fastest rate and keeps it on: no setting of the phone changes.
        stage.activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        stage.activity.window.attributes = stage.activity.window.attributes.apply { preferredRefreshRate = stage.activity.display.supportedModes.maxOf { it.refreshRate } }
        if (job.has("steps")) return Steps(stage).play(job.getJSONArray("steps"))
        val motions = job.getJSONArray("motions").let { list -> List(list.length()) { Motion(list.getJSONObject(it), density) } }
        val room = BarRoom(container.height - container.paddingTop - container.paddingBottom, dp("top_shown"), dp("top_gone"), dp("bottom_shown"), dp("bottom_gone"),
            dp(if (job.has("bottom_pill")) "bottom_pill" else "bottom_gone"))
        val growth = if (job.optString("growth") == "whole") Growth.Whole else Growth.NextRest
        stage.record.add("room", "height" to room.height, "top" to JSONArray(listOf(room.topShown, room.topGone)), "bottom" to JSONArray(listOf(room.bottomShown, room.bottomGone)),
            "slop" to slop(stage), "hertz" to stage.activity.display.refreshRate.toDouble())

        fun begin(page: View, way: PageRoom, put: (PagePlace) -> Unit, goOn: (Int) -> Boolean, toStart: () -> Unit = {}, end: () -> Unit) {
            val rig = Rig(stage, room, page, way, put, goOn, toStart)
            stage.main.postDelayed({ rig.play(motions, end) }, 1_000)
        }
        if (job.optBoolean("plain")) {
            val page = Stripes(stage.activity, density)
            container.addView(page, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            return begin(page, SizedOnce(room, growth), { to ->
                if (page.layoutParams.height != to.height) page.layoutParams = page.layoutParams.apply { height = to.height }
                page.translationY = to.top.toFloat()
            }, { false }) { container.removeView(page); stage.end() }
        }
        lateinit var tab: Tab
        val page = Awaited("painted", "finished") {
            begin(tab.view, tab.engine.pageRoom(room, growth), tab.view::place, tab.engine::goOn, { tab.engine.scrollPlace?.let { tab.engine.scrollBy(-it) } }) { stage.close(tab); stage.end() }
        }
        tab = stage.open { events ->
            object : EngineEvents by events {
                override fun painted(by: String) { events.painted(by); page.came("painted") }
                override fun finished(isOk: Boolean) { events.finished(isOk); page.came("finished") }
            }
        }
        tab.engine.behind(ground)
        tab.engine.load(stage.job.base + stage.job.requests.single())
        stage.main.postDelayed({ if (page.missing.isNotEmpty()) stage.record.add("stuck", "for" to page.missing.joinToString(" and "), "after" to PATIENCE) }, PATIENCE)
    }

    private class Rig(
        private val stage: Stage, private val room: BarRoom, private val page: View, private val way: PageRoom, private val put: (PagePlace) -> Unit,
        private val goOn: (Int) -> Boolean, private val toStart: () -> Unit,
    ) {
        private val container = stage.container
        private val band = View(stage.activity).apply { setBackgroundColor(BAND) }
        private val bar = if (stage.job.bars.optBoolean("floats")) FloatingBar(stage.activity, room) else
            View(stage.activity).apply { setBackgroundColor(stage.job.bars.optString("bar_color").ifEmpty { null }?.let(Color::parseColor) ?: BAR) }
        private val late = ToldLate(way, TOLD_LATE)
        private val kept = KeptRows(stage.activity)
        private val travel = maxOf(room.topShown - room.topGone, room.bottomShown - room.bottomGone).toFloat()
        private var last = PagePlace(0, 0)

        /** How much of [travel] is gone at a rest. */
        private fun rest(name: String) = when (name) {
            "shown" -> 0f
            "pill" -> (room.bottomShown - room.bottomPill).toFloat()
            else -> travel
        }

        init {
            container.addView(kept, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, maxOf(1, room.bottomShown), Gravity.BOTTOM))
            container.addView(band, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, room.topShown, Gravity.TOP))
            container.addView(bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, room.bottomShown, Gravity.BOTTOM))
            if (bar is FloatingBar) container.clipToPadding = false
            show(0f, isResting = true)
        }

        /** [gone]: of [travel]. Both bars go together. */
        private fun now(gone: Float, isResting: Boolean) = (gone / travel).let {
            BarsNow((room.topShown - (room.topShown - room.topGone) * it).roundToInt(), (room.bottomShown - (room.bottomShown - room.bottomGone) * it).roundToInt(), isResting)
        }

        /** [goal]: the rest that the bars are at, or within a pixel of. */
        private fun show(gone: Float, isResting: Boolean, control: String = "", frame: Int = 0, goal: Float = gone): BarsNow {
            val end = now(goal, true)
            val bars = now(gone, isResting).let { if (isResting) it.copy(restTop = end.top, restBottom = end.bottom) else it }
            val wanted = if (control == "late-told") late.place(bars) else way.place(bars)
            val place = when (control) {
                "relayout" -> PagePlace(wanted.top, room.height - bars.top - bars.bottom)
                "late-page" -> if (isResting) wanted else PagePlace(wanted.top, last.height)
                "late-band" -> last
                else -> wanted
            }
            last = if (control == "late-page" && !isResting) place else wanted
            put(place)
            if (control == "late-bar" && frame == LATE) return bars
            band.translationY = (bars.top - room.topShown).toFloat()
            bar.translationY = (room.bottomShown - bars.bottom).toFloat()
            (bar as? FloatingBar)?.reaches(bars.bottom)
            return bars
        }

        fun play(motions: List<Motion>, end: () -> Unit) {
            val motion = motions.firstOrNull() ?: return stage.main.post { container.removeView(kept); container.removeView(band); container.removeView(bar); end() }.let { }
            show(if (motion.moves) rest(motion.from) else 0f, isResting = true)
            if (motion.isFromStart) toStart()
            // The page has laid out for that rest, and the last motion's scrolling is over.
            stage.main.postDelayed({ play(motion) { play(motions.drop(1), end) } }, stage.job.bars.optLong("pause", PAUSE))
        }

        private fun play(motion: Motion, over: () -> Unit) {
            stage.record.add("motion", "name" to motion.name)
            if (motion.idle > 0) {
                stage.main.postDelayed({ stage.record.add("motion over", "name" to motion.name); over() }, motion.idle)
                return
            }
            late.forget()
            val from = if (motion.moves) rest(motion.from) else 0f
            // With a pill the finger takes the bar between shown and the pill alone, and a spring does the rest (iOS: ChromeCollapse).
            val most = if (room.bottomPill > room.bottomGone) maxOf(from, rest("pill")) else travel
            val drag = BarDrag(slop(stage).toFloat(), most, from)
            val x = page.width / 2f
            val y = container.paddingTop + room.height * if (motion.isBack) 0.35f else 0.8f
            var moves = JSONArray()
            var start = 0L
            var frame = 0
            var settle: Settle? = null
            var hasRested = false
            var hasMoved = false
            var told = -1                                               // the frame in which the page was told
            var goal = motion.to
            var hasLifted = false
            var second = 0
            var secondStart = 0L
            var settleStart = motion.finger.length
            val lead = 2 / stage.activity.display.refreshRate
            var held: Float? = null                                     // where the bars wait for the second finger
            // The finger as the screen has it: the window stays where it is while the page's view goes.
            val tracker = VelocityTracker.obtain()
            fun note() {
                if (moves.length() > 0) stage.record.add("moves", "of" to motion.name, "at" to moves)
                moves = JSONArray()
            }
            fun step(nanos: Long) {
                val now = nanos / 1_000_000
                if (start == 0L) start = now
                val at = now - start
                val up = motion.finger.up(at)
                val isDown = at < motion.finger.length
                if (motion.isReveal && settle == null) {
                    val density = page.resources.displayMetrics.density
                    if (reveals((-up - slop(stage)) / density, -motion.finger.pace / density)) {
                        settle = Settle(from, rest(motion.to), 0f, motion.seconds)
                        settleStart = at
                    }
                }
                if (motion.moment == "kept" && settle != null && !hasRested && !kept.isAsked) kept.ask(stage, page, room)
                if (!isDown && settle == null) {
                    // The finger leaves in this frame, and the bar goes on to the rest that the motion names.
                    val gone = if (motion.moves && !motion.isAfter && !motion.isReveal) drag.gone(up) else from
                    val speed = if (motion.isAfter || motion.isReveal) 0f else motion.finger.speed
                    settle = Settle(gone, if (motion.moves) rest(motion.to) else from, speed, motion.seconds)
                }
                val running = settle
                if (motion.turn >= 0 && goal == motion.to && told >= 0 && frame >= told + motion.turn && running != null) {
                    settle = Settle(running.at(maxOf(0f, (at - settleStart) / 1000f)), rest(motion.from), 0f, 0.35f)
                    settleStart = at
                    goal = motion.from
                    stage.record.add("turned", "of" to motion.name, "at" to now - stage.record.from)
                }
                val after = (at - motion.finger.length) / 1000f
                val settled = maxOf(0f, (at - settleStart) / 1000f)
                val gone = held ?: settle?.at(settled) ?: if (motion.moves && !motion.isAfter && !motion.isReveal) drag.gone(up) else from
                val isOver = held == null && settle?.isOver(settled) == true
                // The page hears of the rest a pixel before the bar's exact end; the motion goes on until that.
                val isFree = held == null && motion.moment != "exact"
                val rests = isOver || isFree && motion.moment != "arrive" && settle?.isNear(settled, 1f) == true || isFree && goal == motion.to && (motion.isBack || goal == "pill") && when (motion.moment) {
                    "start" -> settle != null
                    "kept" -> kept.isThere
                    "arrive" -> settle?.isNear(settled + lead, ARRIVED) == true
                    else -> false
                }
                if (rests && told < 0) told = frame
                // The bars first: the engine then gets the finger in a view that is where this frame shows it.
                if (!hasRested) {
                    val bars = show(gone, rests, motion.control, frame, if (rests) (if (motion.moves) rest(goal) else from) else gone)
                    // In the record's order: a word of the page that stands before this one was with the app when the bar first moved.
                    if (!hasMoved && motion.moves && gone != from) {
                        hasMoved = true
                        stage.record.add("bar moves", "of" to motion.name)
                    }
                    moves.put(JSONArray(listOf(now - stage.record.from, up.roundToInt(), bars.top, bars.bottom, last.height, if (rests) 1 else 0)))
                    hasRested = isOver
                    if (isOver) kept.leave()
                } else if (motion.control == "late-told") {
                    late.next()?.let(put)
                }
                val moved = if (motion.touch == "screen") page.translationY - now(from, true).top else 0f
                when {
                    at == 0L -> {
                        stage.record.add("down", "of" to motion.name)
                        touch(MotionEvent.ACTION_DOWN, start, now, x, y, tracker)
                    }
                    isDown -> touch(MotionEvent.ACTION_MOVE, start, now, x, y - up + moved, tracker)
                    !hasLifted -> {
                        hasLifted = true
                        touch(if (motion.cure == "cancel") MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, start, now, x, y - up + moved, tracker)
                        var pace = 0
                        if (motion.cure.isNotEmpty()) {
                            tracker.computeCurrentVelocity(1_000, ViewConfiguration.get(stage.activity).scaledMaximumFlingVelocity.toFloat())
                            pace = -tracker.yVelocity.roundToInt()
                            check(goOn(pace)) { "this engine takes no speed" }
                        }
                        stage.record.add("lifted", "of" to motion.name, "at" to now - stage.record.from, "told" to pace, "was" to motion.finger.speed.toDouble())
                    }
                    motion.stop >= 0 && second == 0 && after * 1000 >= motion.stop -> {
                        second = 1
                        secondStart = now
                        if (motion.waits && !hasRested) held = gone
                        touch(MotionEvent.ACTION_DOWN, now, now, x, y)
                        stage.record.add("second", "of" to motion.name, "at" to now - stage.record.from)
                    }
                    second == 1 && now - secondStart < motion.second.length -> touch(MotionEvent.ACTION_MOVE, secondStart, now, x, y - motion.second.up(now - secondStart))
                    second == 1 -> {
                        second = 2
                        touch(MotionEvent.ACTION_UP, secondStart, now, x, y - motion.second.up(now - secondStart))
                        stage.record.add("second over", "of" to motion.name, "at" to now - stage.record.from)
                        held?.let { settle = Settle(it, rest(motion.to), 0f, motion.seconds); settleStart = at }
                        held = null
                    }
                }
                if (moves.length() == 60) note()
                frame++
                if (isDown || after * 1000 < motion.coast || !hasRested) return Choreographer.getInstance().postFrameCallback(::step)
                note()
                tracker.recycle()
                stage.record.add("motion over", "name" to motion.name)
                over()
            }
            Choreographer.getInstance().postFrameCallback(::step)
        }

        /** Into the window, as Android would: every view on the way sees it. */
        private fun touch(action: Int, start: Long, now: Long, x: Float, y: Float, tracker: VelocityTracker? = null) {
            val event = MotionEvent.obtain(start, now, action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            tracker?.addMovement(event)
            stage.activity.window.decorView.dispatchTouchEvent(event)
            event.recycle()
        }
    }

    /** For the eye's own exactness: an edge put at known places, each for a known number of frames. */
    private class Steps(private val stage: Stage) {
        private val band = View(stage.activity).apply { setBackgroundColor(BAND) }

        /** [steps]: of `[pixels, frames]`. */
        fun play(steps: JSONArray) {
            stage.container.addView(band, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 600, Gravity.TOP))
            stage.main.postDelayed({ next(steps, 0) }, 1_000)
        }

        private fun next(steps: JSONArray, index: Int) {
            if (index == steps.length()) { stage.container.removeView(band); return stage.end() }
            val step = steps.getJSONArray(index)
            Choreographer.getInstance().postFrameCallback { nanos ->
                band.translationY = step.getInt(0).toFloat()
                stage.record.add("step", "at" to nanos / 1_000_000 - stage.record.from, "pixels" to step.getInt(0), "frames" to step.getInt(1))
                wait(step.getInt(1) - 1) { next(steps, index + 1) }
            }
        }

        private fun wait(frames: Int, then: () -> Unit) {
            if (frames == 0) then() else Choreographer.getInstance().postFrameCallback { wait(frames - 1, then) }
        }
    }

    /** For a person's eye, not for the measurement: the pill over the button bar, and the small pill alone, by the iPhone's sizes (`ChromeGeometry`). */
    @SuppressLint("ViewConstructor")
    private class FloatingBar(context: Context, private val room: BarRoom) : FrameLayout(context) {
        private val density = resources.displayMetrics.density
        private val pill = piece(top = 0)
        private val buttons = piece(top = 54)

        init { clipChildren = false }

        private fun piece(top: Int) = View(context).also {
            it.background = GradientDrawable().apply { cornerRadius = 24 * density; setColor(Color.rgb(0xE4, 0xE4, 0xEA)); setStroke(density.roundToInt(), Color.rgb(0xA0, 0xA0, 0xA8)) }
            it.pivotY = 0f
            addView(it, LayoutParams(LayoutParams.MATCH_PARENT, (48 * density).roundToInt()).apply { setMargins((16 * density).roundToInt(), (top * density).roundToInt(), (16 * density).roundToInt(), 0) })
        }

        /** [bottom]: how far the bar reaches into the pane now. */
        fun reaches(bottom: Int) {
            val small = ((room.bottomShown - bottom).toFloat() / (room.bottomShown - room.bottomPill)).coerceIn(0f, 1f)
            pill.pivotX = pill.width / 2f
            pill.scaleX = 1 - 0.25f * small
            pill.scaleY = pill.scaleX
            pill.alpha = if (room.bottomPill > 0) (bottom.toFloat() / room.bottomPill).coerceIn(0f, 1f) else 1f
            buttons.alpha = maxOf(0f, 1 - small / 0.6f)
        }
    }

    /** The page's last rows as they were when its size changed, under the bar that comes over them. A copy that the system makes on its own thread, of these rows alone. */
    @SuppressLint("ViewConstructor")
    private class KeptRows(context: Context) : View(context) {
        private var rows: Bitmap? = null
        var isAsked = false
            private set
        val isThere get() = rows != null

        init { visibility = INVISIBLE }

        fun ask(stage: Stage, page: View, room: BarRoom) {
            isAsked = true
            val begun = System.nanoTime()
            val corner = IntArray(2).also(stage.container::getLocationInWindow)
            val end = corner[1] + stage.container.paddingTop + room.height
            val copy = Bitmap.createBitmap(page.width, room.bottomShown, Bitmap.Config.ARGB_8888)
            PixelCopy.request(stage.activity.window, Rect(corner[0], end - room.bottomShown, corner[0] + page.width, end), copy, { result ->
                val came = System.nanoTime()
                if (isAsked && result == PixelCopy.SUCCESS) {
                    rows = copy
                    visibility = VISIBLE
                    invalidate()
                }
                stage.record.add("kept", "result" to result, "waited" to (came - begun) / 1e6, "asking" to asked / 1e6, "showing" to (System.nanoTime() - came) / 1e6)
            }, stage.main)
            asked = System.nanoTime() - begun
        }

        private var asked = 0L

        fun leave() {
            isAsked = false
            rows = null
            visibility = INVISIBLE
        }

        override fun onDraw(canvas: Canvas) {
            rows?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        }
    }

    private companion object {
        const val MAGENTA = Color.MAGENTA
        val BAND = Color.rgb(0x20, 0x20, 0x20)
        val BAR = Color.rgb(0xF0, 0xF0, 0xF0)
        const val PAUSE = 300L
        const val ARRIVED = 3f          // pixels: from there on the eye takes a bar as standing (run 4)
        const val TOLD_LATE = 12        // frames: 100 ms, as long as the page `foot-slow` blocks
        const val PATIENCE = 5_000L
        const val LATE = 9              // the frame that the control `late-bar` leaves out

        /** One pixel more than the engines wait for: the page's scroll has begun when the bar takes over the finger's way. */
        fun slop(stage: Stage) = ViewConfiguration.get(stage.activity).scaledTouchSlop + 1
    }
}
