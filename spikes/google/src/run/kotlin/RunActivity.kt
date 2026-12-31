package com.plainbrowser.spike.google

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Process
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.URL

/** Does the steps in the extra `do`, one after the other, and says what came of each. A step is a name of [steps]. */
class RunActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        run(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        run(intent)
    }

    private fun run(intent: Intent) {
        val names = intent.getStringExtra("do").orEmpty().split(',').filter { it.isNotEmpty() }
        if (names == listOf("die")) {      // a shell may end a process in the background only when Android agrees
            finishAndRemoveTask()
            return Process.killProcess(Process.myPid())
        }
        scope.launch {
            for (name in names) {
                say("begin $name")
                val answer = withTimeoutOrNull(120_000) {
                    runCatching { when (name) {
                            "downloads" -> (application as SpikeApplication).downloads().let { "listed" }
                            // Seen by the driver, or its "nothing" would mean nothing.
                            "probe" -> "code ${(URL("http://probe.example/").openConnection() as HttpURLConnection).responseCode}"
                            else -> steps.getValue(name)(this@RunActivity)
                        } }
                        .getOrElse { "refused ${it.javaClass.name}: ${it.message}" }
                }
                say("end $name: ${answer ?: "no answer in 120 s"}")
            }
            say("idle")
        }
    }
}
