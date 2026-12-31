package com.plainbrowser.spike.engine

import android.graphics.Color
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** One probe of docs/plan/02, 6.1, or a part of one. It knows the engine by the seam alone. */
fun interface Probe {
    /** On the main thread, with the engine prepared. Ends with [Stage.end]. */
    fun run(stage: Stage)
}

val probes: Map<String, Probe> = mapOf("pages" to PagesProbe(), "download" to DownloadProbe(), "calibrate" to CalibrationProbe(),
    "blocker" to BlockerProbe(), "blocker-times" to BlockerTimes(), "bars" to BarsProbe(), "moves" to MovesProbe(), "tabs" to TabsProbe(), "frameless" to FramelessProbe(), "alone" to AloneProbe(), "picture" to PictureProbe(),
    "hide" to HideProbe(), "first page" to FirstPageProbe(), "state" to StateProbe(), "costs" to CostProbe(), "cookies" to CookieProbe())

/**
 * Loads each page in a tab of its own, one after the other, or two and two in one tab ([Job.isPaired]). A page is done when it has painted
 * and its load has ended.
 */
class PagesProbe : Probe {
    override fun run(stage: Stage) = run(stage, stage::end)

    fun run(stage: Stage, end: () -> Unit) = next(stage, stage.job.requests, null, end)

    /** A tab, and who hears of the page that it loads now. */
    private class Open {
        lateinit var tab: Tab
        var painted = {}
        var finished = {}
        var over: (String) -> Unit = {}
    }

    /** before: the tab of the page before, when this page follows it there. */
    private fun next(stage: Stage, rest: List<String>, before: Open?, end: () -> Unit) {
        val request = rest.firstOrNull() ?: return end()
        stage.record.add("page", "request" to request, "hertz" to stage.activity.display.refreshRate.toDouble())
        val open = before ?: Open()
        val isFirst = (stage.job.requests.size - rest.size) % 2 == 0
        val stays = stage.job.isPaired && isFirst && rest.size > 1
        var isOver = false
        var isPainted = false
        var isFinished = false
        fun over(how: String) {
            if (isOver) return
            isOver = true
            stage.record.add("over", "request" to request, "how" to how)
            stage.main.postDelayed({
                stage.record.add("closed", "request" to request)
                if (!stays) stage.close(open.tab)
                // The next page is asked for when this one's tab is off the screen too: its last frame is not the next one's.
                stage.main.postDelayed({ stage.cleanUp { next(stage, rest.drop(1), open.takeIf { stays }, end) } }, 100)
            }, stage.job.holdMillis)
        }
        fun check() { if (isPainted && isFinished) over("done") }
        open.painted = { isPainted = true; check() }
        open.finished = { isFinished = true; check() }
        open.over = ::over
        if (before == null) open.tab = stage.open { events ->
            object : EngineEvents by events {
                override fun painted(by: String) { events.painted(by); open.painted() }
                override fun finished(isOk: Boolean) { events.finished(isOk); open.finished() }
                override fun failed(address: String, reason: String) { events.failed(address, reason); open.over("failed") }
                override fun gone(reason: String) { events.gone(reason); open.over("gone") }
            }
        }
        val base = stage.job.firstBase.takeIf { isFirst && it.isNotEmpty() } ?: stage.job.base
        open.tab.engine.load(base + request + if (stage.job.control == "address") "?other" else "")
        if (stage.job.control == "twice") stage.main.postDelayed({ if (!isOver) open.tab.engine.load(base + request) }, 1_000)
        stage.main.postDelayed({ over("timeout") }, 30_000)
    }
}

/** Opens an address that answers with a file, saves the file as the engine gives it, and sends it to the server for comparison. */
class DownloadProbe : Probe {
    override fun run(stage: Stage) {
        val request = stage.job.requests.single()
        lateinit var tab: Tab
        var isOver = false
        fun over(how: String) {
            if (isOver) return
            isOver = true
            stage.record.add("over", "request" to request, "how" to how)
            stage.close(tab)
            stage.end()
        }
        tab = stage.open { events ->
            object : EngineEvents by events {
                override fun download(source: DownloadSource) {
                    events.download(source)
                    thread {
                        val how = runCatching {
                            val body = source.open()
                            val file = body.stream.use { it.readBytes() }
                            if (stage.job.control == "file") file[file.size / 2]++
                            compare(stage.job.base, body.answer ?: error("the answer has no number"), file)
                        }.fold({ "done" }, { "failed: $it" })
                        // Time for a request that should not come.
                        stage.main.postDelayed({ over(how) }, 1_000)
                    }
                }
            }
        }
        tab.engine.load(stage.job.base + request)
        stage.main.postDelayed({ over("timeout") }, 30_000)
    }

    private fun compare(base: String, answer: Int, file: ByteArray) {
        val connection = URL("$base/_spike/compare?$answer").openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setFixedLengthStreamingMode(file.size)
        connection.outputStream.use { it.write(file) }
        check(connection.responseCode == 200) { "the server took no file: ${connection.responseCode}" }
    }
}

/**
 * What the eye needs until it has seen a change: pages like any other run's, and then colours of the app's own in the place of a page's
 * mark, put up at known times for two frames of the display each.
 */
class CalibrationProbe : Probe {
    override fun run(stage: Stage) = PagesProbe().run(stage) { next(stage, stage.job.patches) }

    private fun next(stage: Stage, rest: List<String>) {
        val code = rest.firstOrNull() ?: return stage.end()
        val strip = LinearLayout(stage.activity)
        for (letter in code) strip.addView(View(stage.activity).apply { setBackgroundColor(COLORS.getValue(letter)) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        inFrames(1) {
            stage.container.addView(strip, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, stage.container.height / 16, Gravity.CENTER))
            // Called when the frame with the strip has gone to the system: from here on the time is the screen's and the eye's.
            strip.viewTreeObserver.registerFrameCommitCallback { stage.record.add("patch", "code" to code) }
            inFrames(2) {
                stage.container.removeView(strip)
                stage.main.postDelayed({ next(stage, rest.drop(1)) }, 200)
            }
        }
    }

    private fun inFrames(count: Int, then: () -> Unit) {
        Choreographer.getInstance().postFrameCallback { if (count == 1) then() else inFrames(count - 1, then) }
    }

    private companion object {
        val COLORS = mapOf('R' to Color.RED, 'G' to Color.GREEN, 'B' to Color.BLUE, 'C' to Color.CYAN, 'M' to Color.MAGENTA, 'Y' to Color.YELLOW)
    }
}
