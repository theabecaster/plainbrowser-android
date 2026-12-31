package com.plainbrowser.app

import android.app.Activity
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import android.view.ViewTreeObserver
import android.widget.Button
import android.widget.LinearLayout
import com.plainbrowser.core.browsercore.LaunchArguments
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import kotlin.concurrent.thread

/**
 * What the readers of the speed runs are proved on (F5.2): work that takes a known time, on the window of [PerfReferenceActivity], and only when a start asks
 * for it. Each extra is a text of its own beside `plain.args`. `ReaderProofs` in `:benchmark` asks, and `perf_rules.py` knows how long each has to be.
 */
internal class MadeUpWork(private val activity: Activity) {
    /** Every section is made up then, the two of a launch as well, so the window must not end those itself. */
    val hasSections = told(SECTIONS) != null

    fun begin(rows: LinearLayout) {
        told(DRAW_AFTER)?.let { delayFirstDrawing(rows, it.toLong()) }
        told(MOTION)?.let {
            rows.addView(Button(activity).apply {
                id = R.id.referenceMove
                setOnClickListener { move(rows, told(HOLD)?.toLong() ?: 0) }
            })
            // This window has no store to wait for.
            IsolationMarker.storeIsReady()
        }
        if (hasSections) thread { sections() }
    }

    /** One for each signpost that a metric reads, one after the other, each with a length of its own. */
    private fun sections() {
        measured.forEachIndexed { place, name -> Signposter.interval(name) { SystemClock.sleep(20 + 10L * place) } }
        activity.runOnUiThread {
            Probes.set("referenceArguments", LaunchArguments.write(TestLaunch.options.arguments))
            Probes.set("referenceSections", "${measured.size}")
        }
    }

    private fun delayFirstDrawing(rows: View, delay: Long) = rows.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
        override fun onPreDraw(): Boolean {
            rows.viewTreeObserver.removeOnPreDrawListener(this)
            SystemClock.sleep(delay)
            return true
        }
    })

    /** One motion, a step for each frame. The main thread stands still for [hold], once, in the middle of it. */
    private fun move(rows: View, hold: Long) {
        val frames = Choreographer.getInstance()
        var began = 0L
        frames.postFrameCallback(object : Choreographer.FrameCallback {
            override fun doFrame(now: Long) {
                if (began == 0L) began = now
                val part = (now - began) / 1_000_000f / MOTION_MS
                rows.translationY = part.coerceAtMost(1f) * rows.height / 2
                if (part < 1) frames.postFrameCallback(this) else Probes.set("referenceRested", "yes")
            }
        })
        if (hold > 0) rows.postDelayed({ SystemClock.sleep(hold) }, MOTION_MS / 2L)
    }

    private fun told(extra: String) = TestLaunch.extra(activity.intent, extra)

    private companion object {
        const val SECTIONS = "reference.sections"
        const val DRAW_AFTER = "reference.drawAfterMs"
        const val MOTION = "reference.motion"
        const val HOLD = "reference.holdMs"
        const val MOTION_MS = 800
        /** In the order of `perf/budgets.json`. */
        val measured = listOf(
            Signposts.launchFirstFrame, Signposts.launch, Signposts.galleryShow, Signposts.tabSwipeSettle, Signposts.suggestionsShown,
            Signposts.galleryOpenTab, Signposts.tabCloseMotion, Signposts.galleryCardClose, Signposts.newTabReady,
        )
    }
}
