package com.plainbrowser.app

import android.app.Activity
import android.os.Bundle
import android.view.Choreographer
import android.view.ViewTreeObserver
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import com.plainbrowser.core.signposts.HasLaunch
import com.plainbrowser.core.signposts.LaunchLabel

/**
 * A window with one field of Android's own, as Android draws it, and two buttons, measured by the same sections as Plain's launch (docs/plan/01, 2.13; iOS:
 * Plain/PerfReference.swift). What it takes on a phone is no floor: it wears the stock look, which Plain does not. The readers are proved here too ([MadeUpWork]).
 */
class PerfReferenceActivity : Activity() {
    private val launch get() = (application as HasLaunch).launch
    private lateinit var field: EditText
    private var countsLaunch = true

    override fun onCreate(savedInstanceState: Bundle?) {
        TestLaunch.begin(this, restored = false)
        super.onCreate(savedInstanceState)
        val madeUp = MadeUpWork(this)
        countsLaunch = !madeUp.hasSections
        if (countsLaunch) launch.windowComes()
        field = EditText(this)
        val focus = Button(this).apply { setOnClickListener { field.requestFocus() } }
        val done = Button(this).apply { setOnClickListener { field.clearFocus() } }
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (view in listOf(field, focus, done)) rows.addView(view)
        rows.fitsSystemWindows = true
        setContentView(rows)
        field.requestFocus()
        madeUp.begin(rows)
        if (countsLaunch) endLaunch(rows)
    }

    private fun endLaunch(rows: LinearLayout) {
        rows.viewTreeObserver.addOnDrawListener(object : ViewTreeObserver.OnDrawListener {
            private var isSeen = false
            override fun onDraw() {
                if (isSeen) return
                isSeen = true
                Choreographer.getInstance().postFrameCallback {
                    launch.firstFrame()
                    if (hasWindowFocus()) launch.ready(LaunchLabel.reference)
                    rows.post { rows.viewTreeObserver.removeOnDrawListener(this) }
                }
            }
        })
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Android gives a window the keys once it has been drawn.
        if (hasFocus && countsLaunch) window.decorView.post { launch.ready(LaunchLabel.reference) }
    }
}
