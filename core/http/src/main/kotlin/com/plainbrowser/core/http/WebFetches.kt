package com.plainbrowser.core.http

import com.plainbrowser.core.browsercore.FaviconRules
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HttpAnswer
import com.plainbrowser.core.browsercore.HttpRequest
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** What the iPhone's system says for every request that names nothing else. */
private val TAKES_ANYTHING = "Accept" to "*/*"

/** `CardBuilder`'s fetches. */
internal class LinkPreviewFetches(limits: Limits = LIMITS, trust: Trust? = null) : LinkPreviews {
    private val client = PlainClient(ClientRules.LINK_PREVIEW, null, limits, trust)
    private val runner = RedirectRunner(client)

    override suspend fun <T> fetch(address: String, allows: (String) -> Boolean, read: (WebAnswer) -> T): T =
        runner.run(address, allows, headers = { HEADERS }, limit = WIRE_BYTES, promised = false) { read(WebAnswer(it)) }

    override fun close() = client.close()

    companion object {
        /** `CardBuilder.budgetSeconds`: for one fetch, with its redirects. */
        val LIMITS = Limits(8.seconds, 8.seconds)
        /**
         * The most that comes for one fetch: as much as the largest thing a card reads, a picture (`CardBuilder.maxImageBytes`). A page may name more, because
         * its reader stops after the head. How much of an answer is kept is the reader's to say.
         */
        const val WIRE_BYTES = 8 shl 20
        /** `CardBuilder.userAgent`, to the letter: some sites give their Open Graph text to nobody else. */
        private const val SAFARI = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"
        private val HEADERS = listOf("User-Agent" to SAFARI, "Accept-Language" to "en", TAKES_ANYTHING)
    }
}

/** `EmbedDocumentFetch`, and the look at where a post's link leads. */
internal class EmbedFetches(limits: Limits = LIMITS, trust: Trust? = null) : EmbedChecks {
    private val clients = GroupedClient(ClientRules.EMBED_CHECK, limits, trust)

    override suspend fun document(group: ClientGroup, address: String, allows: (String) -> Boolean): ByteArray? =
        RedirectRunner(clients.of(group)).run(address, allows, headers = { DOCUMENT }, limit = DOCUMENT_BYTES) { if (it.code == 200) it.wholeBody(DOCUMENT_BYTES) else null }

    override suspend fun destination(group: ClientGroup, address: String, userAgent: String, allows: (String) -> Boolean): String =
        RedirectRunner(clients.of(group)).run(address, allows, headers = { listOf("User-Agent" to userAgent, TAKES_ANYTHING) }) { it.request.url.toString() }

    override fun close(group: ClientGroup) = clients.close(group)

    companion object {
        /** `EngineChoices.embedDocumentTimeout`: for everything. */
        val LIMITS = Limits(6.seconds, 6.seconds)
        /** `EngineChoices.embedDocumentMaxBytes`. */
        const val DOCUMENT_BYTES = 2_000_000
        /** `EngineChoices.embedDocumentUserAgent` on the iPhone that Plain asks for (iOS 27.2). The platforms answer it with the document that the rules know. */
        private const val SAFARI = "Mozilla/5.0 (iPhone; CPU iPhone OS 27_2 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/27.2 Mobile/15E148 Safari/604.1"
        private val DOCUMENT = listOf("User-Agent" to SAFARI, "Referer" to "https://plainbrowser.com/", TAKES_ANYTHING)
    }
}

/** Downloads, and `LinkMenu.fetchImage`. */
internal class WebContentFetches(trust: Trust? = null) : WebContent {
    val clients = GroupedClient(ClientRules.WEB_CONTENT, LIMITS, trust)

    override suspend fun <T> fetch(group: ClientGroup, address: String, source: WebSource, idle: Duration, read: (WebAnswer) -> T): T {
        val page = source.page?.toHttpUrlOrNull()
        return clients.held(group) { client ->
            RedirectRunner(client).run(
                address, allows = { true }, limits = client.limits.copy(idle = idle),
                headers = { url ->
                    buildList {
                        add("User-Agent" to source.userAgent)
                        add(TAKES_ANYTHING)
                        source.languages?.let { add("Accept-Language" to it) }
                        source.cookies(url.toString())?.ifEmpty { null }?.let { add("Cookie" to it) }
                        page?.let { source.policy.referrer(it, url) }?.let { add("Referer" to it) }
                    }
                },
            ) { read(WebAnswer(it)) }
        }
    }

    /** Lets a running download end. */
    override fun close(group: ClientGroup) = clients.retire(group)

    companion object {
        /** What Save Image waits on the iPhone, and what most callers name, so that they share one client. A download may take as long as it takes. */
        val LIMITS = Limits(20.seconds, Duration.INFINITE)
    }
}

/** `FaviconService`'s and `SiteIconFetcher`'s fetches. */
internal class FaviconFetches(limits: Limits = LIMITS, trust: Trust? = null) : Favicons {
    private val clients = GroupedClient(ClientRules.FAVICON, limits, trust)

    override suspend fun icon(group: ClientGroup, address: String, page: String): ByteArray? =
        RedirectRunner(clients.of(group)).run(address, { FaviconRules.allows(it, page) }, headers = { HEADERS }, limit = FixedChoices.faviconMaxBytes.toInt()) {
            // Closing reads a short refusal to its end: the site's next icon is asked for over the same connection.
            if (it.code in 200..299) it.wholeBody(FixedChoices.faviconMaxBytes.toInt()) else { it.close(); null }
        }

    override fun close(group: ClientGroup) = clients.close(group)

    companion object {
        val LIMITS = Limits(FixedChoices.faviconTimeout, FixedChoices.faviconTimeout * 2)
        private val HEADERS = listOf("Accept" to "image/png,image/*;q=0.9,*/*;q=0.5")
    }
}

/** What `SuggestionClient` asks. It says what may go out and when, and keeps the answers. */
internal class SuggestionFetches(trust: Trust? = null) : SuggestionLoader {
    private val client = PlainClient(ClientRules.SUGGESTIONS, null, Limits(FixedChoices.suggestionTimeout, FixedChoices.suggestionTimeout), trust)

    override suspend fun load(request: HttpRequest): HttpAnswer {
        val url = request.url.toHttpUrlOrNull()
        if (url == null || request.method != "GET" && request.method != "HEAD") client.refuse(url)
        val limit = if (request.method == "GET") FixedChoices.suggestionAnswerMaxBytes else null
        return client.ask(Outgoing(request.method, url, request.headers.toList(), limit = limit), Limits(request.timeout, request.timeout)) {
            HttpAnswer(it.code, limit?.let(it::wholeBody) ?: ByteArray(0), it.body.contentType()?.parameter("charset"))
        }
    }

    override fun close() = client.close()
}
