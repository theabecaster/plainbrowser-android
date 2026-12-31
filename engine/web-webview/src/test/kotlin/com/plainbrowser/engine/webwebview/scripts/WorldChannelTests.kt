package com.plainbrowser.engine.webwebview.scripts

import android.annotation.SuppressLint
import androidx.webkit.JavaScriptExecutionException
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewOutcomeReceiver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class WorldChannelTests {
    /** It calls the receiver, so there must be one. */
    @SuppressLint("RestrictedApi")
    private class Engine(private val answer: (WebViewOutcomeReceiver<String, JavaScriptExecutionException>) -> Unit) : JavaScriptReplyProxy() {
        override fun postMessage(message: String) = Unit
        override fun postMessage(arrayBuffer: ByteArray) = Unit
        override fun executeJavaScript(script: String, receiver: WebViewOutcomeReceiver<String, JavaScriptExecutionException>?) = answer(receiver!!)
    }

    @Test fun everyScriptHasAReceiver() {
        val heard = mutableListOf<Any?>()
        WorldChannel(Engine { it.onResult("1") }).run("1", failed = { _, _ -> }) { heard += it }
        WorldChannel(Engine { it.onResult(null) }).run("throw 1", failed = { _, _ -> }) { heard += it }
        assertEquals(listOf("1", null), heard)
    }
}
