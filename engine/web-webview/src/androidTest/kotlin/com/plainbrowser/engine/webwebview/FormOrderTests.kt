package com.plainbrowser.engine.webwebview

import android.os.SystemClock
import android.util.Log
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.Navigation
import androidx.webkit.NavigationListener
import androidx.webkit.WebViewCompat
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.freshFormTime
import java.util.Collections
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertTrue
import org.junit.Test

/** What `FormAnswers` rests on, asked of a bare WebView. For each new WebView and each maker's phone. The log has the orders that came. */
class FormOrderTests {
    private data class Said(val word: String, val path: String, val load: Navigation? = null, val hasPage: Boolean = false, val time: Long = SystemClock.uptimeMillis())

    private class Bare(private val stage: Stage, private val site: TestSite) {
        private val said = Collections.synchronizedList(mutableListOf<Said>())
        val web = WebView(stage.ground.activity)
        val all get() = said.toList()
        private fun path(address: String) = address.substringAfter("localhost:${site.port}")
        fun has(word: String, path: String) = all.any { it.word == word && it.path == path }

        /** What of the main thread calls the listener. */
        var teller = ""
        val isQuiet get() = all.run { count { it.word == "begin" } == count { it.word == "end" } }

        init {
            web.settings.javaScriptEnabled = true
            web.settings.domStorageEnabled = true
            web.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) = null.also {
                    if (request.isForMainFrame) said += Said("request ${request.method}", path(request.url.toString()))
                }
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = false.also {
                    if (request.isRedirect) said += Said("sent on ${request.method}", path(request.url.toString()))
                }
            }
            WebViewCompat.addNavigationListener(web, object : NavigationListener {
                override fun onNavigationStarted(navigation: Navigation) {
                    teller = Throwable().stackTrace.filter { it.className.startsWith("android.os.") }.joinToString { "${it.className}.${it.methodName}" }
                    if (!navigation.isSameDocument) said += Said("begin", path(navigation.url), navigation)
                }
                override fun onNavigationRedirected(navigation: Navigation) { said += Said("redirected", path(navigation.url), navigation) }
                override fun onNavigationCompleted(navigation: Navigation) { if (!navigation.isSameDocument) said += Said("end", path(navigation.url), navigation, navigation.didCommit()) }
            })
            stage.ground.activity.ground.addView(web, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }

        /** What is said from [act] on, in the page with the form. */
        suspend fun does(what: String, act: () -> Unit, isOver: () -> Boolean): List<Said> {
            web.loadUrl("http://localhost:${site.port}/a")
            until("$what: the page with the form") { web.title == "a" && web.progress == 100 && isQuiet }
            return goesOn(what, act, isOver)
        }

        suspend fun goesOn(what: String, act: () -> Unit, isOver: () -> Boolean): List<Said> {
            still()
            said.clear()
            act()
            until("$what is over") { isOver() && isQuiet }
            // A late word would come now.
            still()
            redirectsName(what)
            return all.also { now -> Log.w("FormOrder", "$what: ${now.joinToString { "${it.word}${if (it.load?.isHistory == true) " (return)" else ""}${if (it.hasPage) " with a page" else ""} ${it.path}" }}") }
        }

        /** The word with the method comes right before the one that names the load, and both while that is under way. None may come for a form that is sent on as one (to `/sent`). */
        private fun redirectsName(what: String) {
            val now = all.filter { !it.word.startsWith("request") }
            fun text() = "$what: ${now.joinToString { "${it.word} ${it.path}" }}"
            for ((at, one) in now.withIndex()) {
                if (one.word.startsWith("sent on")) assertTrue(text(), now.getOrNull(at + 1).let { it?.word == "redirected" && it.path == one.path })
                if (one.word == "redirected") assertTrue(text(), (one.path == "/sent" || now.getOrNull(at - 1)?.word == "sent on GET") && now.take(at).run { any { it.word == "begin" && it.load === one.load } && none { it.word == "end" && it.load === one.load } })
            }
        }

        fun script(text: String): () -> Unit = { web.evaluateJavascript(text, null) }

        fun end() {
            stage.ground.activity.ground.removeView(web)
            web.destroy()
        }
    }

    private val many = 1..3
    private fun form(to: String) = "document.forms[0].action = '$to'; document.forms[0].submit();"
    private fun List<Said>.words() = joinToString { "${it.word} ${it.path}" }

    private var longest = 0L

    /** Of a form's load at [path]: its request comes before its end, and its begin not long after the request. */
    private fun holds(what: String, all: List<Said>, path: String) {
        val asked = all.indexOfFirst { it.word == "request POST" && it.path == path }
        val begun = all.indexOfFirst { it.word == "begin" && it.path == path }
        assertTrue("$what: ${all.words()}", asked >= 0 && begun >= 0)
        val end = all.indexOfFirst { it.word == "end" && it.load === all[begun].load }
        assertTrue("$what, asked for before its end: ${all.words()}", asked < end)
        longest = maxOf(longest, all[begun].time - all[asked].time)
    }

    private val answers = { path: String ->
        when (path) {
            "/nothing" -> "HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n"
            "/file" -> "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Disposition: attachment; filename=a.bin\r\nContent-Length: 1\r\nConnection: close\r\n\r\na"
            "/worker.js" -> WORKER.let { "HTTP/1.1 200 OK\r\nContent-Type: text/javascript\r\nContent-Length: ${it.length}\r\nConnection: close\r\n\r\n$it" }
            else -> null
        }
    }

    private fun bare(act: suspend Bare.(TestSite) -> Unit) = TestSite(
        answersLate = "/slow", onward = { if (it == "/on" || it == "/slow") 303 to "/done" else if (it == "/keep") 307 to "/sent" else if (it == "/back") 303 to "/a" else null }, answer = answers,
    ) { "<!doctype html><title>${it.drop(1)}</title><form method=post></form><p>A page." }.use { site ->
        site.isStored = false
        onStage(limit = 180.seconds) { Bare(this, site).run { act(site); end() } }
    }

    @Test fun aFormIsAskedForBeforeItsEndAndBeginsAtOnce() = bare { site ->
        val ways = mapOf<String, Triple<String, String, () -> Boolean>>(
            "a form" to Triple(form("/sent"), "/sent") { has("end", "/sent") },
            "sent on to a page" to Triple(form("/on"), "/on") { web.title == "done" },
            "sent back to its page" to Triple(form("/back"), "/back") { web.title == "a" && has("request POST", "/back") },
            "sent on as a form" to Triple(form("/keep"), "/keep") { web.title == "sent" },
            "nothing came" to Triple(form("/nothing"), "/nothing") { has("end", "/nothing") },
            "a download" to Triple(form("/file"), "/file") { has("end", "/file") },
            "over a slow redirect" to Triple("location.href = '/slow'; setTimeout(() => { ${form("/sent")} }, 100)", "/sent") { has("end", "/sent") },
            // The main thread has other work as the form goes out.
            "while the phone is busy" to Triple("setTimeout(() => { ${form("/sent")} }, 50)", "/sent") { has("end", "/sent") },
        )
        for (round in many) for ((what, way) in ways) {
            val (script, path, isOver) = way
            holds(what, does("$what $round", { script(script)(); if ("busy" in what) web.post { work(300) } }, isOver), path)
        }
        // About when its redirect comes.
        for (wait in 360..440 step 10) {
            val _ = does("called off after $wait ms, while it is sent on", script("location.href = '/slow'; setTimeout(() => { ${form("/sent")} }, $wait)")) { web.title == "sent" || web.title == "done" }
        }
        Log.w("FormOrder", "the longest time from a form's request to its begin: $longest ms")
        assertTrue("$longest ms", longest < FixedChoices.freshFormTime.inWholeMilliseconds / 10)
        Log.w("FormOrder", "a begin is told from: $teller")
        site.letGo()
    }

    /** The main thread does nothing else for so long. */
    private fun work(millis: Long) {
        val end = SystemClock.uptimeMillis() + millis
        while (SystemClock.uptimeMillis() < end) Unit
    }

    /** Only for the log: a return may ask or not. By the page's script: the view's own Back passes by pages that nobody touched. */
    @Test fun returnsAreWrittenDown() = bare {
        for (round in many) {
            val _ = does("a form $round", script(form("/sent"))) { has("end", "/sent") && web.title == "sent" }
            val _ = goesOn("back $round", script("history.back()")) { has("end", "/a") }
            val _ = goesOn("forward to the form's page $round", script("history.forward()")) { has("end", "/sent") }
            val _ = does("a page after it $round", script("location.href = '/c'")) { has("end", "/c") && web.title == "c" }
            val _ = goesOn("back that a form overtakes $round", script("history.back(); ${form("/a")}")) { has("end", "/a") }
        }
    }

    /** Only for the log: what a WebView says of a page that a worker of its site gives. */
    @Test fun aWorkersPagesAreWrittenDown() = bare { site ->
        val _ = does("the worker comes", script("navigator.serviceWorker.register('/worker.js'); navigator.serviceWorker.oncontrollerchange = () => { document.title = 'ready' };")) { web.title == "ready" }
        for (round in 1..2) for (way in listOf("through", "own")) {
            val _ = does("a worker's page, $way $round", script("location.href = '/$way'")) { has("end", "/$way") }
            val _ = does("a worker's answer to a form, $way $round", script(form("/$way"))) { has("end", "/$way") }
            Log.w("FormOrder", "the site had for it: ${site.last("/$way").substringBefore(' ')}")
        }
    }

    private companion object {
        const val WORKER = "onactivate = e => e.waitUntil(clients.claim()); onfetch = e => { if (e.request.mode === 'navigate') e.respondWith(e.request.url.endsWith('/own') ? new Response('<title>own</title>', { headers: { 'Content-Type': 'text/html' } }) : fetch(e.request)); };"
    }
}
