package com.plainbrowser.spike.engine

import android.graphics.Color
import android.view.Choreographer
import android.view.View
import android.widget.FrameLayout
import org.json.JSONArray

/**
 * What the blocker's questions cost while the shell is busy: opens each page and leaves it for `hold_ms`, while a view above it moves in every frame.
 * The times are in the "asked" lines. `wait`: every match takes so many ms longer, for the control. The rules as for [HideProbe].
 */
class CostProbe : Probe {
    override fun run(stage: Stage) = gateOf(stage) { gate ->
        gate.wait = stage.job.blocker.optLong("wait")
        val mover = View(stage.activity).apply { setBackgroundColor(Color.DKGRAY) }
        val times = ArrayList<Long>()
        var isOver = false
        val frames = object : Choreographer.FrameCallback {
            override fun doFrame(at: Long) {
                if (isOver) return
                times += at
                mover.translationY = (times.size % 60) * 8f
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
        fun next(rest: List<String>) {
            val address = rest.firstOrNull()
            if (address == null) {
                isOver = true
                val steps = times.zipWithNext { one, other -> (other - one) / 1_000 }.sorted()
                stage.record.add("frames", "count" to times.size, "us" to JSONArray(listOf(50, 95, 99, 100).map { steps[(steps.size - 1) * it / 100] }))
                return stage.end()
            }
            val tab = stage.open()
            // Above the page, whichever tab is open.
            stage.container.removeView(mover)
            stage.container.addView(mover, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 160))
            tab.engine.load(address)
            stage.main.postDelayed({
                if (rest.size == 1) stage.container.removeView(mover)
                stage.close(tab)
                next(rest.drop(1))
            }, stage.job.holdMillis)
        }
        engine.guard(gate) {
            stage.main.post {
                Choreographer.getInstance().postFrameCallback(frames)
                next(stage.job.requests)
            }
        }
    }
}
