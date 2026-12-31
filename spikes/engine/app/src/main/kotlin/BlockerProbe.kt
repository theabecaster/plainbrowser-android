package com.plainbrowser.spike.engine

import android.content.res.AssetManager
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.engine.contentblocking.AssetRuleFiles
import com.plainbrowser.engine.contentblocking.Blocker
import com.plainbrowser.engine.contentblocking.LoadKind
import com.plainbrowser.engine.contentblocking.SiteChoices
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import kotlin.concurrent.thread
import org.json.JSONObject

private val worker = Executors.newSingleThreadExecutor()

/**
 * One case of driver/blocker.py: opens its pages, each in a tab of its own, one after the other, and leaves all of them open until the end.
 * What got through is the server's word, not this one's.
 */
class BlockerProbe : Probe {
    /** Opened in the tab before its page. Empty: nothing is. */
    private var first = ""
    private var taps = false

    override fun run(stage: Stage) {
        val job = stage.job.blocker
        fun sites(name: String) = job.getJSONArray(name).let { list -> List(list.length()) { list.getString(it) } }.toSet()
        first = job.optString("first")
        taps = job.optBoolean("tap")
        val rules = job.getString("rules").encodeToByteArray()
        // The raw lists alone: the blocker finds no engine file and builds from them.
        val files = mapOf("easylist.txt" to rules, "easyprivacy.txt" to "! empty".encodeToByteArray(), "fanboy-cookiemonster.txt" to "! empty".encodeToByteArray())
        val index = "build\tprobe\n" + files.entries.joinToString("\n") { (name, bytes) -> "$name\t${MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()}\t${bytes.size}" }
        val blocker = Blocker({ ByteArrayInputStream((files + ("index.tsv" to index.encodeToByteArray()))[it] ?: throw FileNotFoundException(it)) }, worker)
        thread {
            check(blocker.prepare()) { "no rules" }
            stage.main.post {
                val gate = Gate(blocker, !job.optBoolean("free"), sites("off"), sites("anyway")) { stage.record.add("asked", *it.toList().toTypedArray()) }
                engine.guard(gate) { stage.main.post { open(stage, stage.job.requests, emptyList()) } }
            }
        }
    }

    private fun open(stage: Stage, rest: List<String>, tabs: List<Tab>) {
        val address = rest.firstOrNull()
        if (address == null) {
            stage.main.postDelayed({ tabs.forEach(stage::close); stage.end() }, stage.job.holdMillis)
            return
        }
        lateinit var tab: Tab
        var isBefore = first.isNotEmpty()
        var taps = taps
        tab = stage.open { events ->
            object : EngineEvents by events {
                override fun finished(isOk: Boolean) {
                    events.finished(isOk)
                    if (isBefore) {
                        isBefore = false
                        stage.main.postDelayed({ tab.engine.load(address) }, 300)
                    } else if (taps) {
                        taps = false
                        stage.main.postDelayed({ tap(tab.engine.view) }, 300)
                    }
                }

                // The blocked page came to the screen. Where Go Back leads from it is the next "committed" of the record.
                override fun failed(address: String, reason: String) {
                    events.failed(address, reason)
                    if (reason == "blocked after its commit") stage.main.postDelayed({ tab.engine.goBack() }, 500)
                }
            }
        }
        tab.engine.load(first.ifEmpty { address })
        // The page tells the server when it is through, and the driver judges by that. This is only the time it gets.
        stage.main.postDelayed({ open(stage, rest.drop(1), tabs + tab) }, stage.job.holdMillis)
    }

    /** A finger in the middle: for the engine the same as one on the glass, so the page has been touched. */
    private fun tap(view: View) {
        val down = SystemClock.uptimeMillis()
        for ((action, at) in listOf(MotionEvent.ACTION_DOWN to down, MotionEvent.ACTION_UP to down + 60)) {
            view.postDelayed({
                val event = MotionEvent.obtain(down, at, action, view.width / 2f, view.height / 2f, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
                view.dispatchTouchEvent(event)
                event.recycle()
            }, at - down)
        }
    }
}

/**
 * The built engines on this device, through Kotlin and JNI: what each step of their loading takes, and how long a match takes. Each step says
 * on which core it ended and at which clock, since a small core at its lowest clock is many times slower than a big one.
 */
class BlockerTimes : Probe {
    private val page = PageOrigin.of("https://www.example.com/story")
    private val scripts = List(64) { "https://cdn$it.example.net/assets/${it * 7919}/app.js?v=$it" } + "https://securepubads.g.doubleclick.net/tag/js/gpt.js"
    private val pages = List(64) { "https://www.site$it.example/story/${it * 7919}?from=$it" } + "https://ad.doubleclick.net/ddm/clk/1"

    override fun run(stage: Stage) {
        thread {
            val assets = stage.activity.assets
            val blocker = Blocker(AssetRuleFiles(assets), worker)
            fun tell(name: String, value: JSONObject) = stage.record.add("times", "of" to name, "is" to value)
            // The very first one of the process, then five more: the launch pays the first.
            val loads = List(6) { step { check(blocker.prepare()) { "no rules" } } }
            tell("load, mapped", split(loads))
            // What the worker does after that: the old set goes, and the new one gets its lanes for matches at the same time.
            worker.submit {}.get()
            tell("lanes, on the worker", split(List(6) {
                check(blocker.prepare()) { "no rules" }
                val from = SystemClock.elapsedRealtimeNanos()
                val end = worker.submit<Step> { step {} }.get()
                Step((SystemClock.elapsedRealtimeNanos() - from) / 1e6, end.core, end.clock)
            }))
            // The way of the first run: read as a stream and copied.
            val streamed = Blocker({ assets.open(it) }, worker)
            tell("load, copied", split(List(6) { step { check(streamed.prepare()) { "no rules" } } }))
            steps(assets) { name, work -> tell(name, split(List(6) { step(work) })) }

            check(blocker.prepare()) { "no rules" }
            worker.submit {}.get()
            // Of a new set, each address for the first time.
            tell("one thread, load, the first ${scripts.size}", told(match(blocker, scripts, LoadKind.SCRIPT, scripts.size)))
            match(blocker, scripts, LoadKind.SCRIPT, 5_000)
            tell("one thread, load", told(match(blocker, scripts, LoadKind.SCRIPT, 20_000)))
            tell("one thread, page", told(match(blocker, pages, LoadKind.PAGE, 20_000)))
            tell("eight threads, load", eight(blocker))
            var isOver = false
            var replaced = 0
            val replacing = thread { while (!synchronized(this) { isOver }) { check(blocker.prepare()) { "no rules" }; replaced++; Thread.sleep(20) } }
            val beside = eight(blocker)
            synchronized(this) { isOver = true }
            replacing.join()
            tell("eight threads, load, while the rules are replaced", beside.put("replaced", replaced))
            for ((name, addresses, kind) in listOf(Triple("load", scripts, LoadKind.SCRIPT), Triple("page", pages, LoadKind.PAGE))) {
                val main = FutureTask { match(blocker, addresses, kind, 2_000) }
                stage.activity.runOnUiThread(main)
                tell("main thread, $name", told(main.get()))
            }
            stage.main.post { stage.end() }
        }
    }

    /** What the loading is made of, each part alone. The raw list shows what unpacking costs: it is the one file packed with compression. */
    private fun steps(assets: AssetManager, tell: (String, () -> Unit) -> Unit) {
        val engines = listOf("network.engine", "pages.engine", "cookies.engine")
        val bytes = engines.map { name -> assets.open(name).use { it.readBytes() } }
        val direct = bytes.map { ByteBuffer.allocateDirect(it.size) }
        tell("index") { assets.open("index.tsv").use { it.readBytes() } }
        tell("engines, read as a stream") { engines.forEach { name -> assets.open(name).use { it.readBytes() } } }
        tell("engines, mapped") { engines.forEach { AssetRuleFiles(assets).map(it) } }
        tell("engines, mapped and every page read") {
            engines.forEach { name -> AssetRuleFiles(assets).map(name)?.let { file -> var sum = 0; for (at in 0 until file.capacity() step 4096) sum += file.get(at); check(sum != 1) } }
        }
        tell("engines, sha256") { bytes.forEach { MessageDigest.getInstance("SHA-256").digest(it) } }
        tell("engines, one copy") { bytes.zip(direct) { from, to -> to.duplicate().put(from) } }
        tell("easylist.txt, unpacked") { assets.open("easylist.txt").use { it.readBytes() } }
    }

    private fun eight(blocker: Blocker): JSONObject {
        val all = arrayOfNulls<LongArray>(8)
        val from = System.nanoTime()
        List(8) { n -> thread { all[n] = match(blocker, scripts, LoadKind.SCRIPT, EACH) } }.forEach { it.join() }
        val seconds = (System.nanoTime() - from) / 1e9
        return told(LongArray(8 * EACH) { all[it / EACH]!![it % EACH] }).put("matches a second", (8 * EACH / seconds).toInt())
    }

    private fun match(blocker: Blocker, addresses: List<String>, kind: LoadKind, times: Int) = LongArray(times) {
        val from = System.nanoTime()
        blocker.decide(addresses[it % addresses.size], page, kind, SiteChoices())
        System.nanoTime() - from
    }

    private fun told(times: LongArray) = times.sorted().let {
        JSONObject().put("median us", it[it.size / 2] / 1e3).put("p95 us", it[it.size * 95 / 100] / 1e3).put("p99 us", it[it.size * 99 / 100] / 1e3)
    }

    private class Step(val millis: Double, val core: Int, val clock: String)

    private fun step(work: () -> Unit): Step {
        val from = SystemClock.elapsedRealtimeNanos()
        work()
        val millis = (SystemClock.elapsedRealtimeNanos() - from) / 1e6
        // After the name in brackets, which may have blanks: the 39th value of the line is the core.
        val core = File("/proc/thread-self/stat").readText().substringAfterLast(") ").split(' ')[36].toInt()
        val clock = try { "${File("/sys/devices/system/cpu/cpu$core/cpufreq/scaling_cur_freq").readText().trim().toInt() / 1000} MHz" } catch (_: IOException) { "not told" }
        return Step(millis, core, clock)
    }

    private fun split(steps: List<Step>): JSONObject {
        fun told(step: Step) = "%.2f ms, core %d, %s".format(step.millis, step.core, step.clock)
        return JSONObject().put("first", told(steps.first())).put("later", told(steps.drop(1).sortedBy { it.millis }[2]))
    }

    private companion object { const val EACH = 40_000 }
}
