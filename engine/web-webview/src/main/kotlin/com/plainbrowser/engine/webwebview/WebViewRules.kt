package com.plainbrowser.engine.webwebview

import android.webkit.ServiceWorkerClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import com.plainbrowser.core.browsercore.BlockedLoad
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.engine.contentblocking.BlockDecision
import com.plainbrowser.engine.contentblocking.LoadKind
import com.plainbrowser.engine.contentblocking.PageBlocker
import com.plainbrowser.engine.contentblocking.SiteChoices
import com.plainbrowser.engine.contentblocking.of
import com.plainbrowser.engine.web.LocalAddress
import com.plainbrowser.engine.web.PageHiding
import com.plainbrowser.engine.web.PageLineage
import com.plainbrowser.engine.web.PageRules
import java.io.IOException
import java.io.InputStream

/** What the content blocker says to the tabs of one kind and to the workers of their profiles. */
fun PageBlocker.rules(isPrivate: Boolean): PageRules = object : PageRules {
    override val hasAny get() = this@rules.hasAny
    override fun stops(address: String) = stopsPage(address, isPrivate)
    override fun stopsLoad(address: String, method: String, headers: Map<String, String>, source: PageOrigin?, counts: (BlockedLoad) -> Unit): Boolean {
        val decision = decide(address, method, headers, source, isPrivate)
        if (decision == BlockDecision.LOAD) return false
        BlockedLoad.of(address, LoadKind.ofWebView(isForMainFrame = false, method, address, headers), decision)?.let(counts)
        return true
    }
    override fun hasException(page: PageOrigin) = choices.hasAny(isPrivate) && choices.on(page, isPrivate) != SiteChoices()
    override fun trackers(loads: List<BlockedLoad>, page: PageOrigin) = judge.trackers(loads, page)
    override fun hides(address: String, source: PageOrigin): PageHiding? = this@rules.hides(address, source, isPrivate).takeIf { it.isNotEmpty() }?.let { rules ->
        object : PageHiding {
            override val selectors = rules.flatMap { it.selectors }
            override val asksForNames = rules.any { it.asksForNames }
            override fun named(classes: List<String>, ids: List<String>) = rules.flatMap { hideByName(it, classes, ids) }
        }
    }
}

/** One request, on a thread of the engine. WebView copies the headers each time that they are read, so they are read once, and only by whoever needs them. */
internal class Asked(val request: WebResourceRequest) {
    val address = request.url.toString()
    val headers: Map<String, String> by lazy(LazyThreadSafetyMode.NONE) { request.requestHeaders }

    private fun says(header: String) = headers.entries.firstOrNull { it.key.equals(header, ignoreCase = true) }?.value.orEmpty()

    /**
     * A page or a frame, also one that a worker fetches for its own site, which WebView never calls one of the main frame. The engine sends the second header with a navigation alone. A script that
     * sets both by hand passes for one. `Sec-Fetch-Dest` would tell them apart, and it is asked first, but WebView does not show it to an app.
     */
    val isDocument: Boolean by lazy(LazyThreadSafetyMode.NONE) {
        request.isForMainFrame || request.method in NAVIGATES && when (destination) {
            "" -> says("Upgrade-Insecure-Requests") == "1" && says("Accept").startsWith("text/html", ignoreCase = true)
            "document" -> true
            else -> isFrame
        }
    }

    /** A document that says it is a frame: it is stopped as one, by the rules for loads. */
    val isFrame get() = destination == "iframe" || destination == "frame"
    private val destination by lazy(LazyThreadSafetyMode.NONE) { says("Sec-Fetch-Dest") }

    private companion object {
        val NAVIGATES = setOf("GET", "POST")
    }
}

/**
 * For a load that is no page of a tab. Rules that fail stop nothing.
 *
 * @param lineage of the view that loads. Null: a worker
 * @param counts hears of a load that stays stopped, with the page that it was of when it was asked for
 */
internal fun PageRules.stops(asked: Asked, lineage: PageLineage?, counts: (BlockedLoad, PageLineage.Loader) -> Unit = { _, _ -> }): Boolean {
    var load: BlockedLoad? = null
    fun stops(source: PageOrigin?) = stopsLoad(asked.address, asked.request.method, asked.headers, source) { load = it }
    return hasAny && try {
        if (lineage == null) stops(null) else lineage.stops(asked.headers, ::hasException, { page -> load?.let { counts(it, page) } }, ::stops)
    } catch (_: Exception) { false }
}

/** For a page. False too when nobody can answer yet. */
internal fun PageRules.stopsPage(address: String) = hasAny && try { stops(address) == true } catch (_: Exception) { false }

/** The service workers of one profile. Their loads come here, and to no view. */
internal class WebViewWorkers(private val rules: PageRules) : ServiceWorkerClient() {
    override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
        val asked = Asked(request)
        val stops = LocalAddress.isRefused(asked.address) || rules.hasAny && if (asked.isDocument && !asked.isFrame) rules.stopsPage(asked.address) else rules.stops(asked, lineage = null)
        return if (stops) refused(asked) else null
    }
}

/**
 * The answer to a load that is stopped: a network error, as if there were no way to it. A page or a frame is a document with nothing in it, for WebView shows a page of its own in place of an error
 * and of an answer without a single byte. Each load needs its own: WebView reads it to its end.
 */
internal fun refused(asked: Asked) =
    if (asked.isDocument) WebResourceResponse("text/plain", "utf-8", 403, "Refused", emptyMap(), byteArrayOf(' '.code.toByte()).inputStream()) else WebResourceResponse("text/plain", "utf-8", NoWay())

/** WebView asks how much there is before it says anything to the page. */
private class NoWay : InputStream() {
    override fun available(): Int = throw REFUSED
    override fun read(): Int = throw REFUSED

    private companion object {
        /** One for all: where it comes from tells nobody anything, and finding that out takes time. */
        val REFUSED = object : IOException("stopped by Plain") {
            override fun fillInStackTrace(): Throwable = this
        }
    }
}
