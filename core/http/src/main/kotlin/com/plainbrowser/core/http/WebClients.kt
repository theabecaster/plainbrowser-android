package com.plainbrowser.core.http

import com.plainbrowser.core.browsercore.Asker
import com.plainbrowser.core.browsercore.HttpLoader
import com.plainbrowser.core.browsercore.PageCookies
import java.io.FilterInputStream
import java.io.InputStream
import kotlin.time.Duration
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Response

/** An answer of the web while a client's thread reads it. It ends with the reading, and what was not read by then never comes. */
class WebAnswer internal constructor(private val response: Response) {
    val status get() = response.code

    /** Where the redirects ended. */
    val address: String get() = response.request.url.toString()

    /** What the server says its body is long; null when it does not say, and when the body came packed. */
    val length: Long? get() = response.body.contentLength().takeIf { it >= 0 }

    /** The header's last value, whatever the size of its letters. */
    fun header(name: String): String? = response.header(name)

    /** The whole body, or [HttpFailure.Kind.TOO_LONG] as soon as it shows. */
    fun bytes(limit: Int): ByteArray = response.wholeBody(limit)

    /** The body as it arrives. */
    fun stream(): InputStream = object : FilterInputStream(response.body.byteStream()) {
        /** The library's own waits for the next byte even when nobody asks for one, which `readNBytes` does at its end. */
        override fun read(into: ByteArray, from: Int, count: Int) = if (count == 0) 0 else super.read(into, from, count)
    }

    override fun toString() = "WebAnswer($status)"
}

/** A client that asks for tabs. Private tabs and each profile have connections of their own ([ClientGroup]); a group that never asks costs nothing. */
interface GroupedFetches {
    /**
     * The group is over, for good: the engine says so when the last private tab closes, and when a profile is deleted. Its connections go, and what asks
     * for it later is refused with [HttpFailure.Kind.CLOSED]. The next private session is another group. Returns at once, on any thread.
     */
    fun close(group: ClientGroup)
}

/**
 * Pages and pictures for a link's card (`CardBuilder`). It asks as the iPhone does, as Safari on an iPhone in English, over HTTPS alone: a site gives
 * such a visitor its Open Graph text without a sign-in.
 */
interface LinkPreviews : AutoCloseable {
    /**
     * A GET whose answer [read] gets, whatever its status. [allows] is `LinkFetchRules.isAllowed`: it is asked for the first address and for each of
     * the five redirects at most, before a connection is made.
     */
    suspend fun <T> fetch(address: String, allows: (String) -> Boolean, read: (WebAnswer) -> T): T
}

/** The two looks at a post's address (plan 02, 2.16). Both end after 6 s, whatever the server does. */
interface EmbedChecks : GroupedFetches {
    /**
     * The document that an embed loads, asked for as the iPhone does: as its Safari, from Plain's host page. Null when the platform says anything but
     * 200. [allows] is `EmbedDocumentCheck.mayFollow`, asked for every address.
     */
    suspend fun document(group: ClientGroup, address: String, allows: (String) -> Boolean): ByteArray?

    /** Where [address] leads, with the tab's own [userAgent]. Only heads are read, no body. */
    suspend fun destination(group: ClientGroup, address: String, userAgent: String, allows: (String) -> Boolean): String
}

/** What a page has the engine send along with the files it asks for. */
class WebSource(
    /** The page that asks. Null: none does, but the person or Plain. */
    val page: String?, val userAgent: String, val policy: ReferrerPolicy = ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN,
    /** The engine's own `Accept-Language`: a site may answer in another language than its page has, without it. */
    val languages: String? = null,
    /** What the engine's own request named as its `Referer`, empty for nothing. Null when nobody saw one: then [page] is named, as [policy] has it. */
    val referrer: String? = null,
    /** The engine came to the address over another site. */
    val isForeign: Boolean = false,
    /** A frame led to it, and not the page itself. */
    val isInFrame: Boolean = false,
    /** What the answers set goes to [cookies], as with a page's own requests. */
    val setsCookies: Boolean = false,
    /** Those of the tab's profile. Asked for every address anew, on the caller's thread. */
    val cookies: PageCookies,
) {
    /** For an ask that may come only after the end of a private session: what the first of [addresses] get is read now. */
    fun held(addresses: List<String>): WebSource {
        val firsts = addresses.mapNotNull { it.toHttpUrlOrNull() }.associate { it.toString() to asker(isForeign || isForeignTo(it, it)) }
        return WebSource(page, userAgent, policy, languages, referrer, isForeign, isInFrame, setsCookies, cookies.held(firsts))
    }

    /** The same, where no other site had a part in it after all. Whose [page] asks still counts. */
    fun ofItsSite() = WebSource(page, userAgent, policy, languages, referrer, isForeign = false, isInFrame, setsCookies, cookies)

    /** Another site than that of [url] asks. Where no page does, the [first] address is the person's wish. */
    internal fun isForeignTo(url: HttpUrl, first: HttpUrl) =
        url.site != (if (page == null) first.site else siteOf(page)) || !referrer.isNullOrEmpty() && siteOf(referrer) != url.site

    internal fun asker(isForeign: Boolean) = if (!isForeign) Asker.ItsSite else if (isInFrame) Asker.AnotherSitesFrame else Asker.AnotherSite

    /** Nothing of the page. */
    override fun toString() = "WebSource"

    companion object {
        /** As the engine draws the line for `SameSite`: with the scheme. Null for an address without a site, which is no part of any. */
        fun siteOf(address: String): String? = address.toHttpUrlOrNull()?.site

        /** As it goes into a request: the host in small letters, no port that goes without saying. */
        fun written(address: String): String = address.toHttpUrlOrNull()?.toString() ?: address
    }
}

/** Files of web pages: downloads, Save Image, Copy Image. It takes `http:` too, because the page says where its files are. */
interface WebContent : GroupedFetches {
    /**
     * A GET whose answer [read] gets, whatever its status. [idle]: how long nothing may move; there is no limit for all of it. When this returns,
     * [read] is over, also after a cancel. What the phone's storage refuses it comes out as it is, no [HttpFailure]. A fetch that runs when its group closes goes on to its end, as a private download does.
     */
    suspend fun <T> fetch(group: ClientGroup, address: String, source: WebSource, idle: Duration, read: (WebAnswer) -> T): T = hold(group).use { it.fetch(address, source, idle, read) }

    /** For whoever may ask only later, or twice. It fails with a [HttpFailure] when the group is over. */
    fun hold(group: ClientGroup): WebHold
}

/** A group's connections, open until [close], also when the group is over by then. */
interface WebHold : AutoCloseable {
    /** As [WebContent.fetch]. */
    suspend fun <T> fetch(address: String, source: WebSource, idle: Duration, read: (WebAnswer) -> T): T
}

/** Icons of sites, and pictures for the system's player. */
interface Favicons : GroupedFetches {
    /**
     * The picture at [address] for [page], or null when the site has none there. `FaviconRules.allows` is asked for every address, as it is written and
     * as it is reached. It fails with a [HttpFailure] when the picture is longer than `faviconMaxBytes`.
     */
    suspend fun icon(group: ClientGroup, address: String, page: String): ByteArray?
}

/** Loads for a `SuggestionClient`, which says what may be asked and when. One for each profile; `:app` closes it when the profile is deleted. */
interface SuggestionLoader : HttpLoader, AutoCloseable
