package com.plainbrowser.spike.engine

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import android.view.Gravity
import android.view.WindowInsets
import android.widget.FrameLayout
import java.io.File
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject

/** One run, as the driver (driver/run.py) asks for it. */
class Job(json: JSONObject) {
    val run: String = json.getString("run")
    val probe: String = json.getString("probe")
    val base: String = json.getString("base")
    val requests = json.getJSONArray("requests").let { list -> List(list.length()) { list.getString(it) } }
    val isPrivate = json.optBoolean("private")

    /** The first and second page share a tab, the third and fourth, and so on. */
    val isPaired = json.optBoolean("paired")

    /** Where the first page of each two comes from, if not from [base]. */
    val firstBase: String = json.optString("first_base")
    val holdMillis = json.optLong("hold_ms", 500)

    /** Before the first tab: time for the system to finish opening the window, where every frame after the request is judged. */
    val restMillis = json.optLong("rest_ms", 0)

    /** What the calibration puts up itself, after its pages. */
    val patches = json.optJSONArray("patches").let { list -> List(list?.length() ?: 0) { list!!.getString(it) } }

    /** A word to look for in all of the app's files at the end of the run. */
    val word: String = json.optString("word")

    /** What the blocker's probe needs: its rules and the sites with a choice. */
    val blocker: JSONObject = json.optJSONObject("blocker") ?: JSONObject()

    /** What the bars' probe needs: its page and its motions. */
    val bars: JSONObject = json.optJSONObject("bars") ?: JSONObject()

    /** One thing done wrong on purpose, for the negative controls of the driver's checks. */
    val control: String = json.optString("control")
}

/**
 * The record of a run: numbered lines in the log, so the driver sees a missing one. Times are milliseconds since [from], on the
 * clock of the phone's uptime, which is also the eye's.
 */
class Record(private val job: Job, val from: Long) {
    private var number = 0

    @Synchronized fun add(kind: String, vararg values: Pair<String, Any>) {
        val line = JSONObject().put("n", number++).put("ms", SystemClock.uptimeMillis() - from).put("kind", kind)
        values.forEach { (name, value) -> line.put(name, value) }
        val text = "${job.run} $line"
        check(text.length < 4_000) { "the log would cut this line of $kind: ${text.length}" }
        Log.i("PlainSpike", text)
    }
}

/** What a probe works with. It names no engine. */
class Stage(val activity: Activity, val job: Job, val record: Record, val container: FrameLayout, private val pulse: Pulse) {
    val main = Handler(Looper.getMainLooper())
    private var tabs = 0
    private var privateTab: EngineTab? = null

    /** One private tab stays open over all the work, so the session is one session, whatever closes between two pages. */
    fun beginPrivateSession() {
        if (!job.isPrivate) return
        privateTab = engine.tab(activity, true, Quiet)
        record.add("private begun")
    }

    /** A new tab on screen, over the ground that every tab begins with. */
    fun open(isPrivate: Boolean = job.isPrivate, events: (EngineEvents) -> EngineEvents = { it }): Tab = Tab(this, isPrivate, events).also { container.addView(it.view); tabs++ }

    fun close(tab: Tab) {
        container.removeView(tab.view)
        tab.engine.close()
        tabs--
    }

    /** The first page of a launch has been on screen: now earlier launches' private stores go. */
    fun cleanUp(done: () -> Unit) {
        if (hasCleanedUp) return done()
        hasCleanedUp = true
        engine.removeOldPrivateStores { removed, failed ->
            record.add("old stores", "removed" to JSONArray(removed), "failed" to JSONArray(failed))
            done()
        }
    }

    /** Every tab is closed. The private session ends, the disk is looked at if the job asks, and the record closes. */
    fun end() {
        check(tabs == 0) { "$tabs tabs are still open" }
        if (!job.isPrivate || job.control == "wipe") return look()
        val start = SystemClock.uptimeMillis()
        // The end is this one step: the last private tab closes, and the engine is told.
        privateTab?.close()
        privateTab = null
        engine.endPrivateSession {
            record.add("private ended", "how" to it.how, "means" to it.means, "tries" to it.tries, "took" to SystemClock.uptimeMillis() - start)
            look()
        }
    }

    private fun look() {
        if (job.word.isEmpty()) return over()
        // Time for an engine that writes behind the call.
        main.postDelayed({
            val stores = engine.privateStores()
            thread {
                val disk = Disk.search(File(activity.applicationInfo.dataDir), job.word)
                main.post {
                    record.add("disk", "files" to disk.files, "bytes" to disk.bytes, "found" to JSONArray(disk.found), "unread" to JSONArray(disk.unread), "stores" to JSONArray(stores))
                    over()
                }
            }
        }, 1_000)
    }

    private fun over() {
        lastRun = job.run
        activity.filesDir.resolve(RAN).writeText("")
        record.add("pulse", "beats" to JSONArray(pulse.beats().map { it - record.from }))
        record.add("end")
    }

    companion object {
        /** Lies in the app's files once a run has ended: a start without it is the first one after an install. */
        const val RAN = "spike-ran"
        private var hasCleanedUp = false

        /** The run that this process ended before: a warm run names the one that warmed it. */
        var lastRun = ""
            private set
    }
}

class Tab(stage: Stage, isPrivate: Boolean, events: (EngineEvents) -> EngineEvents) {
    val engine: EngineTab
    val view: EngineView

    init {
        lateinit var shown: EngineView
        engine = com.plainbrowser.spike.engine.engine.tab(stage.activity, isPrivate, events(Recorder(stage) { shown }))
        shown = EngineView(stage.activity, engine.view, isPrivate)
        // Not a fault: what the cover costs is the same start without it.
        if (stage.job.control == "bare") shown.uncover()
        view = shown
    }
}

private object Quiet : EngineEvents {
    override fun began(address: String) = Unit
    override fun committed(address: String) = Unit
    override fun titled(title: String) = Unit
    override fun painted(by: String) = Unit
    override fun finished(isOk: Boolean) = Unit
    override fun failed(address: String, reason: String) = Unit
    override fun gone(reason: String) = Unit
    override fun download(source: DownloadSource) = Unit
    override fun note(name: String, value: String) = Unit
}

/** Every event goes into the record, and the ground follows them. */
private class Recorder(private val stage: Stage, private val view: () -> EngineView) : EngineEvents {
    private val record = stage.record
    override fun began(address: String) = record.add("began", "address" to address)

    override fun committed(address: String) {
        record.add("committed", "address" to address)
        view().committed()
        if (stage.job.control == "ground") {
            val shown = view()
            shown.foreground = ColorDrawable(Color.WHITE)
            stage.main.postDelayed({ shown.foreground = null }, 100)
        }
    }

    override fun titled(title: String) = record.add("titled", "title" to title)

    override fun painted(by: String) {
        // The control "hidden": all is told as it should be, and the page never comes to the screen.
        val isHidden = stage.job.control == "hidden"
        if (!isHidden) view().painted()
        record.add("painted", "ground" to (view().isGroundShown && !isHidden), "by" to by)
    }

    override fun finished(isOk: Boolean) = record.add("finished", "ok" to isOk)
    override fun failed(address: String, reason: String) = record.add("failed", "address" to address, "reason" to reason)

    override fun gone(reason: String) {
        view().gone()
        record.add("gone", "reason" to reason)
    }

    override fun download(source: DownloadSource) = record.add("download", "address" to source.address, "name" to source.fileName, "asks_again" to source.asksAgain)
    override fun note(name: String, value: String) = record.add("note", "name" to name, "value" to value)
}

/** The start: the ground, the first frame, the engine's preparation, then the probe. */
class SpikeActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        begin(intent, Process.getStartUptimeMillis())
    }

    /** A warm run: the process, its engine and this activity are there already. */
    override fun onNewIntent(next: Intent) {
        val from = SystemClock.uptimeMillis()
        super.onNewIntent(next)
        // Without a job it only comes back to the front.
        if (next.hasExtra("job")) begin(next, from)
    }

    private fun begin(intent: Intent, from: Long) {
        val text = intent.getStringExtra("job") ?: return finish()
        val job = Job(JSONObject(Base64.decode(text, Base64.DEFAULT).decodeToString()))
        val record = Record(job, from)
        record.add(
            "created", "engine" to engine.name, "from" to from, "pid" to Process.myPid(), "start" to ++starts,
            "ran_before" to filesDir.resolve(Stage.RAN).exists(), "after" to Stage.lastRun,
        )
        // An app that dies says of what, in its own record: a driver that only waits for the end learns nothing (2026-12-28).
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, fault ->
            record.add("died", "of" to "$fault", "in" to fault.stackTrace.take(6).joinToString(" < "))
            before?.uncaughtException(thread, fault)
        }
        val container = FrameLayout(this)
        container.setBackgroundColor(Ground.color(job.isPrivate))
        container.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsets.CONSUMED
        }
        val frame = FrameLayout(this)
        frame.addView(container)
        val pulse = Pulse(this)
        frame.addView(pulse, FrameLayout.LayoutParams(Pulse.SIZE, Pulse.SIZE, Gravity.BOTTOM or Gravity.START))
        setContentView(frame)
        val stage = Stage(this, job, record, container, pulse)
        fun ready(facts: EngineFacts) {
            prepared = facts
            record.add("ready", "version" to facts.version, "floor" to JSONObject(facts.floor), "optional" to JSONObject(facts.optional))
            stage.main.postDelayed({
                stage.beginPrivateSession()
                probes.getValue(job.probe).run(stage)
            }, job.restMillis)
        }
        var isDrawn = false
        fun drawn() {
            if (!isDrawn) {
                isDrawn = true
                val at = IntArray(2).also(container::getLocationOnScreen)
                val screen = windowManager.currentWindowMetrics.bounds
                record.add(
                    "first frame", "screen" to JSONArray(listOf(screen.width(), screen.height())), "density" to resources.displayMetrics.density.toDouble(),
                    "page" to JSONArray(listOf(at[0] + container.paddingLeft, at[1] + container.paddingTop,
                        container.width - container.paddingLeft - container.paddingRight, container.height - container.paddingTop - container.paddingBottom)),
                )
                prepared?.let(::ready) ?: engine.prepare(this, { record.add("note", "name" to it, "value" to "") }, ::ready)
            }
        }
        val decor = window.decorView
        // Which of the two a lost confirmation was: a frame that the app never drew, or one that it drew and Android dropped.
        var draws = 0
        decor.viewTreeObserver.addOnDrawListener { draws++ }
        fun ask() {
            decor.viewTreeObserver.registerFrameCommitCallback { stage.main.post(::drawn) }
            // Seen once: no confirmation came (2026-12-27, the cause is open). The run goes on and says so, and its time is not used.
            stage.main.postDelayed({
                if (!isDrawn && !isDestroyed) {
                    record.add("note", "name" to "first frame lost", "value" to "drawn $draws, focus ${hasWindowFocus()}, shown ${decor.isShown}")
                    ask()
                    decor.invalidate()
                }
            }, 1_000)
        }
        ask()
    }

    private companion object {
        var starts = 0
        var prepared: EngineFacts? = null
    }
}
