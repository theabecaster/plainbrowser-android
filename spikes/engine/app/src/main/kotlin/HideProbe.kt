package com.plainbrowser.spike.engine

import android.os.Process
import com.plainbrowser.engine.contentblocking.AssetRuleFiles
import com.plainbrowser.engine.contentblocking.Blocker
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import org.json.JSONObject

private val worker = Executors.newSingleThreadExecutor()

/** The rules of driver/hiding.py: its own two lists, or with `built` the ones that the app ships. [ready] on the main thread. */
internal fun gateOf(stage: Stage, ready: (Gate) -> Unit) {
    val job = stage.job.blocker
    fun sites(name: String) = job.optJSONArray(name)?.let { list -> List(list.length()) { list.getString(it) } }.orEmpty().toSet()
    val blocker = if (job.optBoolean("built")) Blocker(AssetRuleFiles(stage.activity.assets), worker) else {
        val files = mapOf("easylist.txt" to job.getString("rules"), "easyprivacy.txt" to "! empty", "fanboy-cookiemonster.txt" to job.optString("banners", "! empty")).mapValues { it.value.encodeToByteArray() }
        val index = "build\tprobe\n" + files.entries.joinToString("\n") { (name, bytes) -> "$name\t${MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()}\t${bytes.size}" }
        Blocker({ ByteArrayInputStream((files + ("index.tsv" to index.encodeToByteArray()))[it] ?: throw FileNotFoundException(it)) }, worker)
    }
    fun note(kind: String) = { told: Map<String, String> -> stage.record.add(kind, *told.toList().toTypedArray()) }
    thread {
        check(blocker.prepare()) { "no rules" }
        val gate = Gate(blocker, !job.optBoolean("free"), sites("off"), sites("anyway"), sites("banners_off"), sites("private_off"), note("asked"))
        val hide = job.optString("hide", "none")
        if (hide != "none") gate.hiding = Hiding(blocker, watches = hide == "all", gate::choices, note("hidden"))
        stage.main.post { ready(gate) }
    }
}

/** Opens each page in a tab of its own and leaves it for a while. What was loaded is the server's word; what was hidden the page tells the server. */
class HideProbe : Probe {
    override fun run(stage: Stage) = gateOf(stage) { gate ->
        engine.guard(gate) { stage.main.post { next(stage, stage.job.requests) } }
    }

    private fun next(stage: Stage, rest: List<String>) {
        val address = rest.firstOrNull() ?: return stage.end()
        val tab = stage.open()
        tab.engine.load(address)
        stage.main.postDelayed({
            stage.close(tab)
            next(stage, rest.drop(1))
        }, stage.job.holdMillis)
    }
}

/**
 * The first page of a launch (case K7 of docs/research/engine-frames-2026-12-28.md). `waits`: the page is opened once the blocker says that it is
 * ready, or after `limit` ms all the same. Without it the page is opened at once. `kill_ms`: the launch ends itself that long after it began.
 */
class FirstPageProbe : Probe {
    override fun run(stage: Stage) {
        val job: JSONObject = stage.job.blocker
        fun kill() {
            stage.record.add("kills itself", "with" to "SIGKILL of its own process")
            Process.killProcess(Process.myPid())
        }
        if (job.has("kill_ms")) stage.main.postDelayed(::kill, job.getLong("kill_ms"))
        gateOf(stage) { gate ->
            var isOpen = false
            fun open(why: String) {
                if (isOpen) return
                isOpen = true
                stage.record.add("opens", "why" to why)
                val tab = stage.open()
                tab.engine.load(stage.job.requests.single())
                stage.main.postDelayed({ stage.close(tab); stage.end() }, stage.job.holdMillis)
            }
            stage.record.add("guard asked")
            engine.guard(gate) {
                stage.record.add("guard ready")
                if (job.optBoolean("waits")) stage.main.post { open("the blocker is ready") }
            }
            if (job.optBoolean("waits")) stage.main.postDelayed({ open("the blocker was not ready in time") }, job.getLong("limit")) else open("nobody waited")
        }
    }
}
