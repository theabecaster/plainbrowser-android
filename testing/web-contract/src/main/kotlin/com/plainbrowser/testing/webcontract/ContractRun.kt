package com.plainbrowser.testing.webcontract

import android.os.PowerManager
import com.plainbrowser.engine.web.scripts.ScriptWorld
import com.plainbrowser.engine.web.scripts.TabScripts
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Runs the cases against the engine, each in a window of its own. The engine module's test owns it and calls it from the test thread. */
class ContractRun(private val engine: ContractEngine, read: (String) -> String, private val usual: TabScripts = TabScripts.REGULAR, private val note: (String) -> Unit) : AutoCloseable {
    private val server = FramesServer { read("frames/$it") }

    fun prepare(activity: ContractActivity) = onMain {
        Stage(engine, activity, server, usual, note).checkWindow()
        note("screen on ${activity.getSystemService(PowerManager::class.java).isInteractive}, window in front ${activity.hasWindowFocus()}")
        engine.prepare(activity)
    }

    fun run(case: ContractCase, activity: ContractActivity) = onMain {
        val stage = Stage(engine, activity, server, usual) { note("${case.name.substringBefore(':')}: $it") }
        stage.checkWindow()
        try { case.run(stage) } finally { stage.closeAll() }
    }

    private fun onMain(act: suspend () -> Unit) = runBlocking { withContext(Dispatchers.Main) { withTimeout(60.seconds) { act() } } }

    override fun close() = server.close()

    companion object {
        /**
         * All cases once. Or those that [only] names, each as often as it says: "closed:2,sent form:8,cache", by the word before the case's own colon or
         * comma; without a number once. Or one part of them all: "frames", "open" or "scripts".
         * "race idle" and its like are a measure and no part of them (`RaceCases.kt`).
         */
        fun cases(script: (String) -> String, handlers: Map<ScriptWorld, Map<String, Boolean>>, only: String? = null): List<ContractCase> {
            val parts = mapOf("frames" to frameCases, "open" to openCases, "scripts" to scriptCases(script, handlers))
            val all = parts.values.flatten()
            if (only == null) return all
            parts[only]?.let { return it }
            return only.split(',').flatMap { wish ->
                val start = wish.substringBefore(':')
                val named = (all + raceCases).filter { it.name.startsWith("$start:") || it.name.startsWith("$start,") }
                require(named.isNotEmpty()) { "no case is named $start" }
                if (':' !in wish) return@flatMap named
                named.flatMap { case -> List(wish.substringAfter(':').toInt()) { ContractCase("${case.name} (${it + 1})", case.run) } }
            }
        }
    }
}
