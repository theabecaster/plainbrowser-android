package com.plainbrowser.spike.engine

import android.os.Process
import android.os.SystemClock
import kotlin.concurrent.thread
import org.json.JSONArray

/**
 * Probe 9, the cookies: does what driver/cookies.py names, one step after the other. A step is a list: its name, then its values. A page's session is
 * "regular", "private", or the name of a profile. A regular tab closes after its page; a private one stays, since its session ends with it.
 * A step that gets no answer in [LIMIT] ms says "late", and the run ends.
 */
class CookieProbe : Probe {
    private lateinit var stage: Stage
    private val open = mutableListOf<Tab>()

    override fun run(stage: Stage) {
        this.stage = stage
        next(stage.job.blocker.getJSONArray("steps"), 0)
    }

    private fun next(steps: JSONArray, n: Int) {
        if (n == steps.length()) return end()
        val step = steps.getJSONArray(n)
        var isOver = false
        val late = Runnable {
            if (isOver) return@Runnable
            isOver = true
            stage.record.add("late", "step" to step)
            end()
        }
        stage.main.postDelayed(late, LIMIT + if (step.getString(0) == "wait") step.getLong(1) else 0)
        perform(step) {
            if (isOver) return@perform
            isOver = true
            stage.main.removeCallbacks(late)
            next(steps, n + 1)
        }
    }

    private fun perform(step: JSONArray, done: () -> Unit) {
        fun word(n: Int) = step.getString(n)
        when (word(0)) {
            "page" -> page(word(1), word(2), done)
            "wait" -> stage.main.postDelayed(done, step.getLong(1))
            // <main or beside> <profile>
            "flush" -> flush(word(1) == "main", word(2)) { us -> stage.record.add("flush", "on" to word(1), "profile" to word(2), "us" to us); done() }
            // <main or beside> <how many cookies are new before each> <rounds> <address without its number>
            "flush times" -> times(word(1) == "main", step.getInt(2), step.getInt(3), word(4), JSONArray(), done)
            "kill" -> {
                stage.record.add("kills itself", "with" to "SIGKILL of its own process")
                Process.killProcess(Process.myPid())
            }
            // The driver ends the app with `am force-stop` now.
            "stop me" -> stage.record.add("stop me")
            else -> error("no step $step")
        }
    }

    private fun page(session: String, address: String, done: () -> Unit) {
        engine.profile = if (session == "regular" || session == "private") "" else session
        lateinit var tab: Tab
        var isOver = false
        tab = stage.open(isPrivate = session == "private") { events ->
            object : EngineEvents by events {
                override fun finished(isOk: Boolean) {
                    events.finished(isOk)
                    if (isOver) return
                    isOver = true
                    // Closed before the next step: a run may not end with an open tab.
                    if (session == "private") { open += tab; done() } else stage.main.post { stage.close(tab); done() }
                }
            }
        }
        tab.engine.load(address)
    }

    private fun flush(isOnMain: Boolean, profile: String, done: (Long) -> Unit) {
        val act = cookies.flush(profile)
        fun timed(): Long = SystemClock.elapsedRealtimeNanos().let { from -> act(); (SystemClock.elapsedRealtimeNanos() - from) / 1_000 }
        if (isOnMain) done(timed()) else thread { timed().let { us -> stage.main.post { done(us) } } }
    }

    private fun times(isOnMain: Boolean, count: Int, rounds: Int, address: String, found: JSONArray, done: () -> Unit) {
        if (found.length() == rounds) {
            stage.record.add("flush times", "on" to (if (isOnMain) "main" else "beside"), "cookies" to count, "us" to found)
            return done()
        }
        var left = count
        // Fifty for a site: an engine keeps only so many of one.
        for (n in 0 until count) cookies.set("", address.replace("#", "${n / 50}"), "n$n=${found.length()}-${"x".repeat(40)}; Path=/") {
            if (--left == 0) flush(isOnMain, "") { times(isOnMain, count, rounds, address, found.put(it), done) }
        }
    }

    private fun end() {
        open.forEach(stage::close)
        open.clear()
        stage.end()
    }

    private companion object { const val LIMIT = 8_000L }
}
