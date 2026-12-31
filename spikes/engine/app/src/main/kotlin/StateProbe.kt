package com.plainbrowser.spike.engine

import android.os.Process
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Probe 9: does what driver/state.py names, one step after the other. A step is a list: its name, then its values. One tab at a time is open.
 * A step that gets no answer in [LIMIT] ms says "late", and the run ends.
 */
class StateProbe : Probe {
    private lateinit var stage: Stage
    private lateinit var folder: File
    private var tab: SavedTab? = null
    private var shown: EngineView? = null

    override fun run(stage: Stage) {
        this.stage = stage
        folder = stage.activity.filesDir.resolve("state").apply { mkdirs() }
        next(stage.job.blocker.getJSONArray("steps"), 0)
    }

    private fun next(steps: JSONArray, n: Int) {
        if (n == steps.length()) { shut(); return stage.end() }
        val step = steps.getJSONArray(n)
        var isOver = false
        val late = Runnable {
            if (isOver) return@Runnable
            isOver = true
            stage.record.add("late", "step" to step)
            shut()
            stage.end()
        }
        stage.main.postDelayed(late, LIMIT)
        perform(step) {
            if (isOver) return@perform
            isOver = true
            stage.main.removeCallbacks(late)
            stage.main.post { next(steps, n + 1) }
        }
    }

    private fun perform(step: JSONArray, done: () -> Unit) {
        val name = step.getString(0)
        fun word(n: Int) = step.getString(n)
        when (name) {
            // <file> <what is done wrong> <private or not>: from its file, if there is one.
            "open" -> {
                val isPrivate = step.optBoolean(3)
                val made = SavedTab(
                    stage.activity, states, folder.resolve(word(1)).takeUnless { isPrivate }, isPrivate,
                    { path -> stage.activity.assets.open(path).use { it.readBytes().decodeToString() } }, step.optString(2),
                ) { kind, told -> stage.record.add(kind, *told.toList().toTypedArray()) }
                tab = made
                shown = EngineView(stage.activity, made.view, isPrivate).also { it.uncover(); stage.container.addView(it) }
                val isBack = made.restore()
                stage.record.add("opened", "file" to word(1), "restored" to isBack)
                if (isBack) here().comes(0, done) else done()
            }
            "load" -> here().loaded.let { before -> here().load(word(1)); here().comes(before, done) }
            // A page whose answer the server keeps.
            "start" -> { here().load(word(1)); stage.main.postDelayed(done, 700) }
            "go" -> here().loaded.let { before -> here().go(step.getInt(1)); here().comes(before, done) }
            // Without waiting for a page: whether one comes is the question.
            "send back" -> { here().go(-1); done() }
            // An element of the page; "moves" when another page comes from it.
            "click" -> {
                val before = here().loaded
                here().ask(JSONObject().put("do", "click").put("id", word(1))) { if (step.optString(2) != "moves") done() }
                if (step.optString(2) == "moves") here().comes(before, done)
            }
            // A finger on an element, from which another page comes. Not before the page had its first frames.
            "tap" -> stage.main.postDelayed({
                val before = here().loaded
                here().ask(JSONObject().put("do", "where").put("id", word(1))) { told ->
                    val at = told.getJSONArray("at")
                    val scale = here().view.width / at.getDouble(2)
                    tap((at.getDouble(0) * scale).toFloat(), (at.getDouble(1) * scale).toFloat())
                    here().comes(before, done)
                }
            }, 500)
            "fill" -> here().ask(JSONObject().put("do", "fill").put("word", word(1))) { done() }
            // The engine's own bytes: into a file, one of three ways to break it, and into a tab without a file of ours.
            "bytes" -> here().engineTab.bytes { text, names ->
                text?.let { folder.resolve(word(1)).writeText(it) }
                stage.record.add("bytes", "file" to word(1), "size" to (text?.length ?: 0), "names" to names)
                done()
            }
            "spoil" -> {
                val file = folder.resolve(word(1))
                file.writeText(Bytes.spoiled(file.readText(), word(2)))
                done()
            }
            "restore bytes" -> {
                here().engineTab.sendsForm = step.optBoolean(2)
                val isTaken = here().engineTab.restoreBytes(folder.resolve(word(1)).readText())
                stage.record.add("restored bytes", "file" to word(1), "taken" to isTaken)
                // Whether a page comes of them is what is asked.
                stage.main.postDelayed({ stage.record.add("after bytes", "loaded" to here().loaded, "engine says" to here().engineAddress()); done() }, 2_000)
            }
            "store" -> here().ask(JSONObject().put("do", "store").put("word", word(1))) { done() }
            "scroll" -> here().ask(JSONObject().put("do", "scroll").put("y", step.getInt(1))) { done() }
            "wait" -> stage.main.postDelayed(done, step.getLong(1))
            "save" -> here().save(done)
            // What the tab is now: the page's own word, and Plain's list.
            "tell" -> {
                val list = here().list
                val told = arrayOf("what" to word(1), "shows" to here().shown, "current" to list.current, "engine says" to here().engineAddress(),
                    "list" to JSONArray(list.entries.map { "${it.kind} ${it.address}" }))
                if (here().shown == "form" || here().shown == "gone") { stage.record.add("tab", *told); done() } else here().ask(JSONObject().put("do", "read")) { place ->
                    stage.record.add("tab", *told, "page" to place)
                    done()
                }
            }
            "write" -> { folder.resolve(word(1)).writeText(word(2)); done() }
            "file" -> { stage.record.add("file", "name" to word(1), "text" to folder.resolve(word(1)).let { if (it.exists()) it.readText() else "none" }); done() }
            "search" -> { stage.record.add("search", "word" to word(1), "found" to JSONArray(Disk.search(folder, word(1)).found)); done() }
            "close" -> here().save { shut(); done() }
            "kill" -> {
                stage.record.add("kills itself", "with" to "SIGKILL of its own process")
                Process.killProcess(Process.myPid())
            }
            // The driver ends the app with `am force-stop` now.
            "stop me" -> stage.record.add("stop me")
            else -> error("no step $name")
        }
    }

    private fun tap(x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        for ((action, after) in listOf(MotionEvent.ACTION_DOWN to 0L, MotionEvent.ACTION_UP to 60L)) stage.main.postDelayed({
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            tab?.view?.dispatchTouchEvent(event)
            event.recycle()
        }, after)
    }

    private fun here() = checkNotNull(tab) { "no tab is open" }

    /** Another page is loaded, or the step led to none. */
    private fun SavedTab.comes(before: Int, done: () -> Unit) {
        if (loaded > before || shown != "page" && shown != "nothing" || tab !== this) return done()
        stage.main.postDelayed({ comes(before, done) }, 16)
    }

    private fun shut() {
        shown?.let(stage.container::removeView)
        tab?.close()
        tab = null
        shown = null
    }

    private companion object { const val LIMIT = 8_000L }
}
