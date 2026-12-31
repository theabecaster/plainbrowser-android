package com.plainbrowser.spike.engine

import android.annotation.SuppressLint
import android.app.PictureInPictureParams
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Insets
import android.graphics.Rect
import android.os.SystemClock
import android.view.Choreographer
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import kotlin.math.hypot
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

/**
 * What happens while the page is alone on the glass (docs/research/engine-bars-2026-12-28.md, section 36): the safe area, a turn of the phone, taps at the lower edge, fullscreen, the load line, and
 * other pages and tabs. The mode belongs to the window: every tab that comes into it gets the same place before its first frame. The ways in and out are `FramelessProbe`'s.
 */
class AloneProbe : Probe {
    override fun run(stage: Stage) {
        stage.activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        stage.activity.window.attributes = stage.activity.window.attributes.apply { preferredRefreshRate = stage.activity.display.supportedModes.maxOf { it.refreshRate } }
        Alone(stage).begin()
    }

    /** A tab with its script, and the words that wait for it. */
    private class Page(val path: String) {
        lateinit var tab: Tab
        var speak: OwnWorld? = null
    }

    private companion object {
        const val TAP_REACH = 10f
        const val TAP_TIME = 350L
    }

    private class Alone(private val stage: Stage) {
        private val job = stage.job.bars
        private val activity = stage.activity
        private val container = stage.container
        private val density = activity.resources.displayMetrics.density
        private val clock = container.paddingTop
        private val bar = container.paddingBottom + (52 * density).roundToInt()
        private val edge = (44 * density).roundToInt()              // framelessEdgeHeight
        private val steps = job.getJSONArray("motions").let { list -> List(list.length()) { list.getJSONObject(it) } }
        private val system = checkNotNull(activity.window.insetsController)
        /** Over the page, so that no page can take the tap that brings the bars back. */
        private val strip = View(activity)
        private val shownBar = View(activity).apply { setBackgroundColor(Color.rgb(0xF0, 0xF0, 0xF0)) }
        private val line = View(activity).apply { setBackgroundColor(Color.rgb(0x70, 0x20, 0xC0)); pivotX = 0f; visibility = View.GONE }
        private var isFrameless = false
        private var camera = Insets.NONE
        private var from = 0f to 0f
        private var page = open(job.getString("page"))
        private var other: Page? = null
        private var full: View? = null
        private var leaveFull: (() -> Unit)? = null
        private val now get() = SystemClock.uptimeMillis() - stage.record.from

        @SuppressLint("ClickableViewAccessibility")
        fun begin() {
            container.setPadding(0, 0, 0, 0)
            container.setBackgroundColor(Color.MAGENTA)
            container.setOnApplyWindowInsetsListener { _, insets -> told(insets) }
            system.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            container.addView(line, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, (3 * density).roundToInt(), Gravity.TOP))
            container.addView(shownBar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, bar, Gravity.BOTTOM))
            container.addView(strip, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, edge, Gravity.BOTTOM))
            strip.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) from = event.rawX to event.rawY
                if (event.actionMasked != MotionEvent.ACTION_MOVE) {
                    // A finger that went on its way is no tap (iOS: framelessEdgeTapReach, framelessEdgeTapTime).
                    val isTap = event.actionMasked == MotionEvent.ACTION_UP && hypot(event.rawX - from.first, event.rawY - from.second) <= TAP_REACH * density && event.eventTime - event.downTime <= TAP_TIME
                    stage.record.add("strip", "at" to now, "action" to event.actionMasked, "tap" to isTap, "y" to event.rawY.toDouble())
                    if (isTap) frameless(false)
                }
                true
            }
            stage.record.add("room", "whole" to container.height, "clock" to clock, "bar" to bar, "edge" to edge)
            frameless(job.optBoolean("frameless", true))
            stage.main.postDelayed({ play(0) }, 2_000)
        }

        /** The camera and our strip as the page is told of them, by the kinds that the job names: `cutout` or `bars`, for the upper and the lower edge. */
        private fun told(insets: WindowInsets): WindowInsets {
            camera = insets.getInsets(WindowInsets.Type.displayCutout())
            val kinds = job.optString("safe").split(" ")
            if (kinds.size != 2) return WindowInsets.CONSUMED
            // Said in numbers: insets that are only consumed never reach the page's view, and it keeps the last ones (rehearsal of 2026-12-29).
            if (!isFrameless) return WindowInsets.Builder().setInsets(WindowInsets.Type.displayCutout(), Insets.NONE).setInsets(WindowInsets.Type.systemBars(), Insets.NONE).build()
            fun kind(name: String) = if (name == "cutout") WindowInsets.Type.displayCutout() else WindowInsets.Type.systemBars()
            val upper = Insets.of(camera.left, camera.top, camera.right, 0)
            val lower = Insets.of(0, 0, 0, if (kinds[1] == "none") 0 else edge)
            val builder = WindowInsets.Builder()
            if (kinds[0] == kinds[1]) builder.setInsets(kind(kinds[0]), Insets.max(upper, lower)) else builder.setInsets(kind(kinds[0]), upper).setInsets(kind(kinds[1]), lower)
            return builder.build()
        }

        private fun open(path: String): Page {
            val made = Page(path)
            made.tab = stage.open { events ->
                object : EngineEvents by events {
                    override fun fullscreen(view: View?, leave: () -> Unit) { stage.record.add("full", "at" to now, "is" to (view != null)); show(view, leave) }
                    override fun gone(reason: String) { events.gone(reason); replace(made) }
                }
            }
            val script = job.optString("lift_script")
            if (script.isNotEmpty()) made.speak = made.tab.engine.inOwnWorld(script) {
                stage.record.add("lift", "said" to it)
                // It says so itself if it does not know the mode: a page back from the cache, or one that began before the last change.
                if (it.contains("\"hello\"")) made.speak?.say(mode)
            }
            made.speak?.startsWith(mode)
            made.tab.engine.behind(Color.MAGENTA)
            put(made)
            made.tab.engine.load(stage.job.base + path)
            return made
        }

        /** The renderer is gone, and with it the view: a new one in its place, with the window's form from its first frame. */
        private fun replace(dead: Page) {
            val next = open(dead.path)
            if (dead === page) {
                order(next)
                page = next
            } else {
                next.tab.view.visibility = View.INVISIBLE
                other = next
            }
            stage.close(dead.tab)
            stage.record.add("replaced", "at" to now, "path" to dead.path)
        }

        /** The page below what lies over it. */
        private fun order(made: Page) {
            container.removeView(made.tab.view)
            container.addView(made.tab.view, 0)
            put(made)
        }

        private fun put(made: Page) = made.tab.view.place(if (isFrameless) PagePlace(0, FrameLayout.LayoutParams.MATCH_PARENT) else PagePlace(clock, container.height - clock - bar))
        private val mode get() = JSONObject().put("on", isFrameless).put("strip", edge).put("width", container.width).toString()
        private fun tell(made: Page) {
            made.speak?.say(mode)
            made.speak?.startsWith(mode)
        }

        private fun frameless(isOn: Boolean) {
            isFrameless = isOn
            if (isOn) system.hide(WindowInsets.Type.systemBars()) else system.show(WindowInsets.Type.systemBars())
            strip.visibility = if (isOn) View.VISIBLE else View.GONE
            shownBar.visibility = if (isOn) View.GONE else View.VISIBLE
            put(page)
            tell(page)
            container.requestApplyInsets()
        }

        private fun show(view: View?, leave: () -> Unit) {
            full?.let(container::removeView)
            full = view
            leaveFull = if (view == null) null else leave
            if (view != null) placeBefore = page.tab.engine.scrollPlace else keepPlace()
            if (view != null) container.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }

        private var placeBefore: Int? = null

        /** WebView comes back from an element's fullscreen at the page's start. With `keeps` the page is put back where it was, at once and at each word of another place in the next half second. */
        private fun keepPlace() {
            val engine = page.tab.engine
            val wanted = placeBefore ?: return
            fun put(why: String) {
                val place = engine.scrollPlace ?: return
                stage.record.add("place", "at" to now, "why" to why, "is" to place)
                if (job.optBoolean("keeps") && place != wanted) engine.scrollBy(wanted - place)
            }
            engine.onScrolled = { put("told") }
            put("left")
            stage.main.postDelayed({ engine.onScrolled = null }, 500)
        }

        private fun play(index: Int) {
            val step = steps.getOrNull(index) ?: return end()
            val name = step.getString("name")
            stage.record.add("motion", "name" to name)
            fun over() {
                stage.record.add("motion over", "name" to name, "place" to (page.tab.engine.scrollPlace ?: -1), "top" to page.tab.view.translationY.roundToInt(), "size" to JSONArray(listOf(page.tab.view.width, page.tab.view.height)),
                    "pane" to JSONArray(listOf(container.width, container.height)), "frameless" to isFrameless, "camera" to JSONArray(listOf(camera.left, camera.top, camera.right, camera.bottom)))
                play(index + 1)
            }
            when (step.optString("do")) {
                "load" -> page.tab.engine.load(stage.job.base + step.getString("path"))
                "back" -> page.tab.engine.goBack()
                "open" -> other = open(step.getString("path")).also { it.tab.view.visibility = View.INVISIBLE }
                "switch" -> {
                    val next = checkNotNull(other)
                    next.tab.view.visibility = View.VISIBLE
                    // The way `beneath` of section 27: the new page goes under the old one, which leaves 6 frames later.
                    val old = page
                    order(next)
                    other = page
                    page = next
                    inFrames(6) { container.removeView(old.tab.view) }
                }
                "crash" -> page.tab.engine.load("chrome://crash")
                "frameless" -> frameless(step.getBoolean("on"))
                "turn" -> {
                    stage.record.add("turns", "at" to now)
                    activity.requestedOrientation = if (step.getBoolean("wide")) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    container.requestApplyInsets()
                }
                "say" -> page.speak?.say(step.getJSONObject("word").toString())
                "tap" -> tap(step.getDouble("x").toFloat() * density, step.getDouble("y").toFloat() * density)
                "leave" -> checkNotNull(leaveFull) { "nothing is fullscreen" }()
                "pip" -> activity.enterPictureInPictureMode(PictureInPictureParams.Builder().build())
                "fling" -> return fling(name, step.getBoolean("line"), step.getBoolean("back"), step.getLong("ms"), ::over)
                "pictures" -> return pictures(name, ::over)
                "wait" -> stage.record.add("awaits", "name" to name)
            }
            stage.main.postDelayed(::over, step.getLong("ms"))
        }

        private fun end() {
            show(null) {}
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            for (view in listOf(strip, shownBar, line)) container.removeView(view)
            other?.let { stage.close(it.tab) }
            stage.close(page.tab)
            system.show(WindowInsets.Type.systemBars())
            stage.end()
        }

        private fun inFrames(count: Int, then: () -> Unit) {
            Choreographer.getInstance().postFrameCallback { if (count == 1) then() else inFrames(count - 1, then) }
        }

        private fun touch(action: Int, start: Long, x: Float, y: Float) {
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            activity.window.decorView.dispatchTouchEvent(event)
            event.recycle()
        }

        private fun tap(x: Float, y: Float) {
            val start = SystemClock.uptimeMillis()
            touch(MotionEvent.ACTION_DOWN, start, x, y)
            stage.main.postDelayed({ touch(MotionEvent.ACTION_UP, start, x, y) }, 60)
        }

        /** The page scrolls by a finger, with the load line growing over it or without it; the system's word on every frame of the app goes into the record. */
        private fun fling(name: String, hasLine: Boolean, isBack: Boolean, millis: Long, over: () -> Unit) {
            val times = FrameTimes(activity.window)
            val finger = FingerPath(200 * density * if (isBack) -1 else 1, 110)
            val x = container.width / 2f
            val y = container.height * if (isBack) 0.35f else 0.75f
            var begun = 0L
            var start = 0L
            var isUp = false
            line.visibility = if (hasLine) View.VISIBLE else View.GONE
            fun step(nanos: Long) {
                val at = nanos / 1_000_000
                if (begun == 0L) {
                    begun = at
                    start = SystemClock.uptimeMillis()
                    touch(MotionEvent.ACTION_DOWN, start, x, y)
                } else if (at - begun < finger.length) {
                    touch(MotionEvent.ACTION_MOVE, start, x, y - finger.up(at - begun))
                } else if (!isUp) {
                    isUp = true
                    touch(MotionEvent.ACTION_UP, start, x, y - finger.up(at - begun))
                }
                if (hasLine) line.scaleX = (at - begun) / millis.toFloat()
                // Without a line the app itself still has a frame each time: the two are to differ by the line alone.
                else strip.invalidate()
                if (at - begun < millis) return Choreographer.getInstance().postFrameCallback(::step)
                line.visibility = View.GONE
                times.note(stage.record, name)
                times.end()
                over()
            }
            times.begin()
            Choreographer.getInstance().postFrameCallback(::step)
        }

        /** The picture of the tab as the tab view would take it now, in both ways that the app has. */
        private fun pictures(name: String, over: () -> Unit) {
            val view = page.tab.view
            fun note(way: String, picture: Bitmap?) = stage.record.add("picture", "of" to "$name $way", "width" to (picture?.width ?: 0), "height" to (picture?.height ?: 0), "column" to (picture?.let(::column) ?: ""))
            page.tab.engine.pictures.getValue("software")(0.33f) { drawn ->
                note("drawn", drawn)
                val corner = IntArray(2).also(view::getLocationInWindow)
                val small = Bitmap.createBitmap((view.width * 0.33f).roundToInt(), (view.height * 0.33f).roundToInt(), Bitmap.Config.ARGB_8888)
                PixelCopy.request(activity.window, Rect(corner[0], corner[1], corner[0] + view.width, corner[1] + view.height), small, {
                    note("window", small.takeIf { _ -> it == PixelCopy.SUCCESS })
                    stage.main.postDelayed(over, 200)
                }, stage.main)
            }
        }

        private fun column(picture: Bitmap): String {
            val x = picture.width / 5
            var last = 0
            return buildList {
                for (y in 0 until picture.height) {
                    val color = picture.getPixel(x, y) and 0xFFFFFF
                    if (y == 0 || color != last) add("%d=%06x".format(y, color))
                    last = color
                }
            }.take(200).joinToString(",")
        }
    }
}
