package com.plainbrowser.spike.engine

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.view.Choreographer
import android.view.PixelCopy
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import org.json.JSONObject

/**
 * The tab switch (docs/research/engine-bars-2026-12-28.md, section 27): the page of one tab leaves the screen and another tab's comes. Each motion names its way, which says what becomes
 * of the tabs that are not on screen.
 *
 * `attach`: they have no parent. `beneath`: the same, but the new page goes under the old one first, and the old one leaves 6 frames later. `hidden`: attached and `INVISIBLE`. `aside`: attached
 * and visible, beside the screen. `drawn`: as `hidden`, with the engine's own word that such a page stays drawn.
 */
class TabsProbe : Probe {
    override fun run(stage: Stage) {
        val job = stage.job.bars
        val container = stage.container
        container.setBackgroundColor(Color.MAGENTA)
        stage.activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        stage.activity.window.attributes = stage.activity.window.attributes.apply { preferredRefreshRate = stage.activity.display.supportedModes.maxOf { it.refreshRate } }
        stage.record.add("room", "height" to container.height - container.paddingTop - container.paddingBottom, "width" to container.width, "hertz" to stage.activity.display.refreshRate.toDouble())
        val tabs = mutableListOf<Tab>()
        fun open() {
            if (tabs.size == stage.job.requests.size) return stage.main.postDelayed({ Switches(stage, tabs).play(0) { tabs.forEach(stage::close); stage.end() } }, 500).let { }
            val page = Awaited("painted", "finished") { open() }
            val number = tabs.size
            val tab = stage.open { events ->
                object : EngineEvents by events {
                    override fun painted(by: String) { events.painted(by); page.came("painted") }
                    override fun finished(isOk: Boolean) { events.finished(isOk); page.came("finished") }
                }
            }
            tabs += tab
            tab.engine.load(stage.job.base + stage.job.requests[number])
            stage.main.postDelayed({ if (page.missing.isNotEmpty()) stage.record.add("stuck", "for" to "tab $number: " + page.missing.joinToString(" and "), "after" to 5_000L) }, 5_000)
        }
        open()
    }

    private class Switches(private val stage: Stage, private val tabs: List<Tab>) {
        private val container = stage.container
        private val motions = stage.job.bars.getJSONArray("motions").let { list -> List(list.length()) { list.getJSONObject(it) } }
        private val times = FrameTimes(stage.activity.window)
        private var shown = 0
        private var way = ""

        /** Every tab as this way leaves it, with the shown one on screen. */
        private fun arrange(next: String) {
            way = next
            val isKept = way in KEPT
            tabs.forEachIndexed { i, tab ->
                val isShown = i == shown
                if (tab.view.parent != null && !isShown && !isKept) container.removeView(tab.view)
                if (tab.view.parent == null && (isShown || isKept)) container.addView(tab.view, fill())
                tab.view.visibility = if (way in UNSEEN && !isShown) View.INVISIBLE else View.VISIBLE
                tab.view.translationX = if (way == "aside" && !isShown) aside() else 0f
                tab.engine.rest(!isShown)
                check(tab.engine.keepDrawn(way == "drawn") || way != "drawn") { "this engine has no word for a page that stays drawn" }
            }
            if (isKept) tabs[shown].view.bringToFront()
        }

        private fun fill() = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        private fun aside() = 2f * container.width

        fun play(index: Int, end: () -> Unit) {
            if (index == motions.size) {
                times.end()
                return end()
            }
            val motion = motions[index]
            val name = motion.getString("name")
            val isNew = way != motion.getString("way")
            if (isNew) {
                arrange(motion.getString("way"))
                stage.record.add("arranged", "way" to way, "tabs" to tabs.size)
            }
            stage.main.postDelayed({
                times.begin()
                stage.record.add("motion", "name" to name)
                Choreographer.getInstance().postFrameCallback { nanos ->
                    change(motion)
                    stage.record.add("changed", "of" to name, "at" to nanos / 1_000_000 - stage.record.from, "to" to "$shown")
                    fun over() {
                        times.note(stage.record, name)
                        stage.record.add("motion over", "name" to name)
                        play(index + 1, end)
                    }
                    if (motion.optBoolean("watched")) watch(name) { over() } else stage.main.postDelayed({ over() }, 400)
                }
            }, motion.optLong("rest", 200) + if (isNew) 500 else 0)
        }

        /** Stays until the page is there. One that is missing for 2 s is a miss, and then what could bring it is tried, one thing after the other. */
        private fun watch(name: String, over: () -> Unit) {
            val tab = tabs[shown]
            val begun = SystemClock.uptimeMillis()
            fun gone() = SystemClock.uptimeMillis() - begun
            val hasWord = tab.engine.whenDrawn { stage.record.add("word", "of" to name, "after" to gone()) }
            check(hasWord) { "this engine has no word for a page that is drawn" }
            fun look(after: Long, then: (Boolean) -> Unit) = stage.main.postDelayed({ seesNothing(then) }, after)
            look(350) { isEmpty ->
                if (!isEmpty) return@look over()
                look(maxOf(0, 2_000 - gone())) { isStillEmpty ->
                    stage.record.add(if (isStillEmpty) "miss" else "late", "of" to name, "after" to gone())
                    if (!isStillEmpty) return@look over()
                    tab.view.invalidate()
                    look(500) { isEmptyDrawnAgain ->
                        if (!isEmptyDrawnAgain) return@look over().also { stage.record.add("brought", "of" to name, "by" to "invalidate") }
                        container.removeView(tab.view)
                        container.addView(tab.view, fill())
                        look(500) { isLost ->
                            stage.record.add("brought", "of" to name, "by" to if (isLost) "nothing" else "attach")
                            over()
                        }
                    }
                }
            }
        }

        /** Whether what lies behind the page is all there is in the middle of the window. */
        private fun seesNothing(then: (Boolean) -> Unit) {
            val seen = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            val x = container.width / 3
            val y = container.height / 2
            PixelCopy.request(stage.activity.window, Rect(x, y, x + 8, y + 8), seen, { result ->
                check(result == PixelCopy.SUCCESS) { "the window's picture failed: $result" }
                then((0 until 64).all { seen.getPixel(it % 8, it / 8) == Color.MAGENTA })
            }, stage.main)
        }

        private fun change(motion: JSONObject) {
            val old = tabs[shown]
            shown = (shown + 1) % tabs.size
            val new = tabs[shown]
            val isResumedLast = motion.optBoolean("resumed_last")
            if (!isResumedLast) new.engine.rest(false)
            when (way) {
                "attach" -> {
                    container.removeView(old.view)
                    val held = motion.optInt("held", 3)
                    if (motion.optString("control") == "blank") inFrames(held) { container.addView(new.view, fill()) } else container.addView(new.view, fill())
                    old.engine.rest(true)
                }
                "beneath" -> {
                    container.addView(new.view, 0, fill())
                    inFrames(6) { container.removeView(old.view); old.engine.rest(true) }
                }
                "hidden", "drawn" -> {
                    new.view.visibility = View.VISIBLE
                    old.view.visibility = View.INVISIBLE
                    old.engine.rest(true)
                }
                "aside" -> {
                    new.view.translationX = 0f
                    old.view.translationX = aside()
                    old.engine.rest(true)
                }
            }
            if (isResumedLast) new.engine.rest(false)
        }

        private fun inFrames(count: Int, then: () -> Unit) {
            Choreographer.getInstance().postFrameCallback { if (count == 1) then() else inFrames(count - 1, then) }
        }
    }

    private companion object {
        val UNSEEN = setOf("hidden", "drawn")
        val KEPT = UNSEEN + "aside"
    }
}
