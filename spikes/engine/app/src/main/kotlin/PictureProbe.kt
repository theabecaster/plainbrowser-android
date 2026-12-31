package com.plainbrowser.spike.engine

import android.graphics.Bitmap
import android.graphics.Rect
import android.view.PixelCopy
import android.view.WindowManager
import kotlin.math.roundToInt

/** The picture of a tab (docs/research/engine-bars-2026-12-28.md, section 30, probe 8): each way takes it again and again, a third of the pane wide, and tells what one column of it shows. */
class PictureProbe : Probe {
    override fun run(stage: Stage) {
        stage.activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        lateinit var tab: Tab
        val page = Awaited("painted", "finished") { stage.main.postDelayed({ Pictures(stage, tab).play { stage.close(tab); stage.end() } }, 1_000) }
        tab = stage.open { events ->
            object : EngineEvents by events {
                override fun painted(by: String) { events.painted(by); page.came("painted") }
                override fun finished(isOk: Boolean) { events.finished(isOk); page.came("finished") }
            }
        }
        tab.engine.load(stage.job.base + stage.job.requests.single())
        stage.main.postDelayed({ if (page.missing.isNotEmpty()) stage.record.add("stuck", "for" to page.missing.joinToString(" and "), "after" to 5_000L) }, 5_000)
    }

    private class Pictures(private val stage: Stage, private val tab: Tab) {
        private val times = FrameTimes(stage.activity.window)
        private val count = stage.job.bars.getInt("count")
        private val ways = tab.engine.pictures + if (tab.engine.isInWindow) mapOf("window" to ::fromWindow) else emptyMap()
        private val work = java.util.concurrent.Executors.newSingleThreadExecutor()

        fun play(end: () -> Unit) {
            val rounds = listOf("none") + ways.keys
            fun way(index: Int) {
                val name = rounds.getOrNull(index)
                if (name == null) {
                    times.end()
                    work.shutdown()
                    return end()
                }
                stage.record.add("motion", "name" to name)
                times.begin()
                take(name, 0) {
                    times.note(stage.record, name)
                    stage.record.add("motion over", "name" to name)
                    way(index + 1)
                }
            }
            way(0)
        }

        /** One picture every 100 ms. `none` takes nothing: the frames beside which the others are held. */
        private fun take(name: String, number: Int, over: () -> Unit) {
            if (number == count) return over()
            fun next() = stage.main.postDelayed({ take(name, number + 1, over) }, 100)
            val way = ways[name] ?: return next().let { }
            val begun = System.nanoTime()
            var asked = 0L
            way(SCALE) { picture ->
                val came = System.nanoTime()
                work.execute {
                    // A way that gives the whole pane: the smaller one is made here, beside the main thread.
                    val small = picture?.let { if (it.width > tab.view.width / 2) Bitmap.createScaledBitmap(it, (it.width * SCALE).roundToInt(), (it.height * SCALE).roundToInt(), true) else it }
                    val whole = System.nanoTime() - begun
                    stage.main.post {
                        stage.record.add("picture", "of" to name, "main" to asked / 1_000, "came" to (came - begun) / 1_000, "whole" to whole / 1_000,
                            "width" to (small?.width ?: 0), "height" to (small?.height ?: 0), "column" to (small?.let(::column) ?: ""))
                        next()
                    }
                }
            }
            asked = System.nanoTime() - begun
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

        private fun fromWindow(scale: Float, done: (Bitmap?) -> Unit) {
            val view = tab.view
            val corner = IntArray(2).also(view::getLocationInWindow)
            val small = Bitmap.createBitmap((view.width * scale).roundToInt(), (view.height * scale).roundToInt(), Bitmap.Config.ARGB_8888)
            PixelCopy.request(stage.activity.window, Rect(corner[0], corner[1], corner[0] + view.width, corner[1] + view.height), small, { done(small.takeIf { _ -> it == PixelCopy.SUCCESS }) }, stage.main)
        }
    }

    private companion object {
        const val SCALE = 0.33f
    }
}
