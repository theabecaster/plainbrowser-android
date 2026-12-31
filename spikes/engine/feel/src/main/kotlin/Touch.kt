package com.plainbrowser.spike.feel

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.window.OnBackInvokedDispatcher
import java.io.File
import org.json.JSONObject

/** One line of JSON for each thing that happened, in the app's own folder. */
class Record(activity: Activity, name: String) {
    private val file: File = activity.filesDir.resolve(name)

    fun say(kind: String, vararg more: Pair<String, Any>) {
        val line = JSONObject().put("kind", kind).put("ms", SystemClock.uptimeMillis())
        for ((key, value) in more) line.put(key, value)
        file.appendText("$line\n")
    }
}

/** SP-21: the whole window is one view that writes down every touch it gets, and what the system took. */
class TouchActivity : Activity() {
    private lateinit var record: Record

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        record = Record(this, "touch.jsonl")
        window.setDecorFitsSystemWindows(false)
        val view = View(this).apply { setBackgroundColor(Color.rgb(20, 60, 90)) }
        view.setOnTouchListener { _, e ->
            if (e.actionMasked != MotionEvent.ACTION_MOVE) record.say("touch", "action" to MotionEvent.actionToString(e.actionMasked), "x" to e.rawX, "y" to e.rawY)
            else record.say("move", "x" to e.rawX, "y" to e.rawY, "of" to e.historySize + 1)
            true
        }
        view.setOnApplyWindowInsetsListener { _, insets ->
            fun of(type: Int) = insets.getInsets(type).let { listOf(it.left, it.top, it.right, it.bottom).toString() }
            record.say("insets", "mandatory" to of(WindowInsets.Type.mandatorySystemGestures()), "gestures" to of(WindowInsets.Type.systemGestures()),
                "tappable" to of(WindowInsets.Type.tappableElement()), "navigation" to of(WindowInsets.Type.navigationBars()),
                "density" to resources.displayMetrics.density, "height" to windowManager.currentWindowMetrics.bounds.height(), "width" to windowManager.currentWindowMetrics.bounds.width())
            insets
        }
        setContentView(view)
        // Back is ours here: it is written down, and the window stays.
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { record.say("back") }
    }

    /** The driver starts each case with a word of its own. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        record.say("mark", "name" to intent.getStringExtra("mark").orEmpty())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) = record.say("focus", "has" to hasFocus)
    override fun onStart() { super.onStart(); record.say("start") }
    override fun onStop() { super.onStop(); record.say("stop") }
}

/** Where a quick switch leads: the task that was there before. */
class OtherActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(View(this).apply { setBackgroundColor(Color.rgb(90, 60, 20)) })
    }
    override fun onStart() { super.onStart(); Record(this, "touch.jsonl").say("other") }
}
