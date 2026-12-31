package com.plainbrowser.testing.webcontract

import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle

/** Runs [act] in a window of its own: the runner finishes every activity between two tests. */
fun Instrumentation.inWindow(act: (ContractActivity) -> Unit) = inWindow(Intent.FLAG_ACTIVITY_NEW_TASK, act)

/** While another one is there: without a task of its own Android would only bring that one to the front. */
fun Instrumentation.inSecondWindow(act: (ContractActivity) -> Unit) = inWindow(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK, act)

private fun Instrumentation.inWindow(flags: Int, act: (ContractActivity) -> Unit) {
    val activity = startActivitySync(Intent(targetContext, ContractActivity::class.java).addFlags(flags)) as ContractActivity
    try { act(activity) } finally { runOnMainSync { activity.finish() } }
}

/** Into the output of `am instrument`, where nothing is dropped: the phone's log is full of the engines' own lines. The code is none of a test's own: 0 would be one more that passed. */
fun Instrumentation.tell(fact: String) = sendStatus(2, Bundle().apply { putString("stream", "\n# $fact\n") })
