package com.plainbrowser.core.http

import com.plainbrowser.core.http.HttpFailure.Kind
import kotlin.time.Duration
import kotlin.time.TimeSource
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Response

/**
 * Follows redirects one request at a time, for the clients that follow any (docs/plan/01, 2.5). Every address is held against the client's rules
 * before anything goes there, and its headers are made for it from nothing: what the first address got never travels on by itself.
 */
internal class RedirectRunner(private val client: PlainClient) {
    /**
     * Asks [url] and gives the last answer to [read], whose request has the address it came from. [headers] makes the headers for each address.
     * The whole time of [limits] is for all the hops together. [allows] is asked for every address, the first one too, before a connection is made to
     * it: what the client's owner refuses beyond the rules, such as `FaviconRules.allows` with the page. It has no default, so that nobody can forget
     * it. [limit] and [promised] are those of each request ([Outgoing]). [allows] hears each address as it is reached and, where that is another text, as it was [written]: a host may read as public in one of the two.
     * [leads] is asked for each redirect, from the address that answered to the next one. [answered] hears of each answer before the next address is asked.
     */
    suspend fun <T> run(
        url: HttpUrl, allows: (String) -> Boolean, method: String = "GET", body: ByteArray? = null, headers: (HttpUrl) -> List<Pair<String, String>> = { emptyList() },
        limits: Limits = client.limits, limit: Int? = null, promised: Boolean = true, written: String = url.toString(),
        leads: (from: HttpUrl, to: HttpUrl) -> Boolean = { _, _ -> true }, answered: (Response) -> Unit = {}, read: (Response) -> T,
    ): T {
        fun isAllowed(next: HttpUrl, written: String) = next.toString().let { allows(it) && (written == it || allows(written)) }
        val started = TimeSource.Monotonic.markNow()
        if (!isAllowed(url, written)) client.refuse(url)
        var request = Outgoing(method, url, headers(url), body, limit, promised)
        while (true) {
            val left = limits.whole - started.elapsedNow()
            if (left <= Duration.ZERO) throw HttpFailure(Kind.TIMED_OUT, isLater = request.hop > 0)
            val step = try { client.ask(request, limits.copy(whole = left)) { answer ->
                answered(answer)
                val target = if (answer.code in FOLLOWED) answer.header("Location")?.ifEmpty { null } else null
                if (target == null) return@ask Step.Last(read(answer))
                answer.close()
                Step.Next(answer.code, target)
            } } catch (error: HttpFailure) { throw if (request.hop > 0) HttpFailure(error.kind, isLater = true) else error }
            when (step) {
                is Step.Last -> return step.value
                is Step.Next -> {
                    val hop = request.hop + 1
                    val next = request.url.resolve(step.location)
                    if (hop > client.rules.hops) client.refuse(next, hop, Kind.TOO_MANY_REDIRECTS)
                    if (next == null || client.rules.staysSecure && url.isHttps && !next.isHttps || !leads(request.url, next) || !isAllowed(next, written(step.location, next))) client.refuse(next, hop)
                    // What becomes a GET leaves its body behind: the client sends none with one.
                    request = Outgoing(methodAfter(step.status, request.method), next, headers(next), request.body, limit, promised, hop = hop)
                }
            }
        }
    }

    /** The same for an address as somebody wrote it. */
    suspend fun <T> run(
        address: String, allows: (String) -> Boolean, headers: (HttpUrl) -> List<Pair<String, String>>, limits: Limits = client.limits, limit: Int? = null,
        promised: Boolean = true, leads: (from: HttpUrl, to: HttpUrl) -> Boolean = { _, _ -> true }, answered: (Response) -> Unit = {}, read: (Response) -> T,
    ): T = run(address.toHttpUrlOrNull() ?: client.refuse(null), allows, headers = headers, limits = limits, limit = limit, promised = promised, written = address, leads = leads, answered = answered, read = read)

    private sealed interface Step<out T> {
        class Last<T>(val value: T) : Step<T>
        class Next(val status: Int, val location: String) : Step<Nothing>
    }

    companion object {
        private val FOLLOWED = setOf(301, 302, 303, 307, 308)
        private const val SLASHES = "/\\"
        private val SCHEME = Regex("[A-Za-z][A-Za-z0-9+.-]*:.*")

        /** [location] with its host as the server wrote it, or [next] when it names none. */
        private fun written(location: String, next: HttpUrl): String {
            val text = location.trim()
            // A backslash is a slash to the library, as to a browser.
            val namesHost = text.length > 2 && text[0] in SLASHES && text[1] in SLASHES
            return if (SCHEME.matches(text)) text else if (namesHost) "${next.scheme}://${text.drop(2)}" else next.toString()
        }

        /** As the iPhone's system asks again, measured (docs/decisions.md, C5.1): after a 303 even a HEAD becomes a GET. */
        fun methodAfter(status: Int, method: String): String = when {
            status == 303 -> "GET"
            status in 301..302 && method == "POST" -> "GET"
            else -> method
        }
    }
}
