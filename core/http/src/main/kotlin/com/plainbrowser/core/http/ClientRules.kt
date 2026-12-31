package com.plainbrowser.core.http

import com.plainbrowser.core.http.HttpFailure.Kind
import okhttp3.HttpUrl

/**
 * What each of the nine clients allows (docs/plan/01, 2.5, "The HTTP clients"). Time limits and the shape of a request belong to the rows that the
 * table names.
 *
 * [carries]: the only headers a request may have beside `User-Agent`, in small letters; null for a transfer, which sends what the server gave with
 * the address. [hops]: how many redirects are followed. [plainHttp]: takes `http:` too, because it reads what web pages point at. [ownServer]:
 * goes to Plain's own server and nowhere else. [testServer]: a test's server may stand in ([LoopbackServer]). [webTls]: TLS as a browser takes it;
 * the others ask for what App Transport Security asks for on the iPhone. [staysSecure]: a fetch that began with `https:` never goes on with `http:`.
 * [perHost]: how many of its requests one host gets at a time, where that is fewer than the library's own number.
 */
internal enum class ClientRules(
    val carries: Set<String>?, val hops: Int = 0, val plainHttp: Boolean = false, val ownServer: Boolean = false, val testServer: Boolean = false,
    val webTls: Boolean = false, val staysSecure: Boolean = false, val perHost: Int? = null,
) {
    API(
        setOf("accept", "accept-encoding", "authorization", "content-type", "idempotency-key", "last-event-id", "plain-caps", "plain-client"),
        ownServer = true, testServer = true,
    ),
    TRANSFER(null, testServer = true),
    LINK_PREVIEW(setOf("accept", "accept-language"), hops = 5),
    EMBED_CHECK(setOf("accept", "referer"), hops = 5),
    WEB_CONTENT(setOf("accept", "accept-language", "cookie", "referer"), hops = 20, plainHttp = true, webTls = true),
    FAVICON(setOf("accept", "accept-language"), hops = 20, plainHttp = true, webTls = true, staysSecure = true, perHost = 2),
    COMMENTS_READ(setOf("content-type", "plain-client"), ownServer = true, testServer = true),
    SUGGESTIONS(setOf("accept")),
    REPORTS(setOf("content-type", "plain-client"), ownServer = true, testServer = true);

    /** Throws before anything is sent, or a connection made. [server]: Plain's own, for the clients that know it. */
    fun check(url: HttpUrl, headers: Iterable<Pair<String, String>>, server: PlainServer?) {
        val origin = Origin(url.scheme, url.host, url.port)
        val own = server != null && origin == server.origin
        val secure = url.isHttps || plainHttp || (testServer && own)
        val named = url.username.isNotEmpty() || url.password.isNotEmpty()
        if (!secure || named || (ownServer && !own)) throw HttpFailure(Kind.REFUSED)
        for ((name, value) in headers) if (!allows(name.lowercase()) || !isPlainText(name, value)) throw HttpFailure(Kind.REFUSED)
    }

    private fun allows(header: String) = header == "user-agent" || (carries?.contains(header) ?: (header !in PLAINS_OWN && header.isNotEmpty() && header.all { it in TOKEN }))

    private companion object {
        /** Never with a file, whatever address the server gives for it. */
        val PLAINS_OWN = setOf("authorization", "cookie", "plain-client", "plain-caps", "idempotency-key", "last-event-id")
        val TOKEN = (('a'..'z') + ('0'..'9') + "!#$%&'*+-.^_`|~".toList()).toSet()

        /** The library's own refusal quotes the value. A site may set a cookie with letters outside ASCII or a tab, and gets it back as it is. */
        fun isPlainText(name: String, value: String) = value.all { it in ' '..'~' || name.equals("cookie", ignoreCase = true) && (it == '\t' || it > '\u009f') }
    }
}
