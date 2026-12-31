package com.plainbrowser.core.browsercore

import java.nio.charset.Charset
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** One request of the app's own, for a [HttpLoader]. */
data class HttpRequest(val url: String, val method: String = "GET", val headers: Map<String, String> = emptyMap(), val timeout: Duration) {
    override fun toString() = "HttpRequest"
}

/** The answer to a [HttpRequest]. [charset] is the one its Content-Type names, as written there. */
class HttpAnswer(val status: Int, val body: ByteArray, val charset: String?)

/**
 * Loads one request. The app's network client is one; a test has a scripted one and never touches the network.
 *
 * It is called on a background thread and may hold it. That its caller gave up it may hear on any thread, the main one too, so stopping must not wait.
 */
fun interface HttpLoader {
    suspend fun load(request: HttpRequest): HttpAnswer
}

/** Why there are no suggestions. */
sealed class SuggestionException(message: String) : Exception(message) {
    class UnexpectedFormat : SuggestionException("not a list of suggestions")
    class BadStatus(val status: Int) : SuggestionException("status $status")
    class TimedOut : SuggestionException("no answer in time")
}

/**
 * Where suggestions come from, and how the answer is read: `["query", ["suggestion", ...], ...]` from each of them. An engine without an
 * endpoint that works uses DuckDuckGo's.
 */
enum class SuggestionSource(private val base: String, private val after: String = "") {
    Google("https://suggestqueries.google.com/complete/search?client=firefox&q="),
    DuckDuckGo("https://duckduckgo.com/ac/?q=", "&type=list"),
    Brave("https://search.brave.com/api/suggest?q="),
    Kagi("https://kagi.com/api/autosuggest?q="),
    Startpage("https://www.startpage.com/osuggestions?q=");

    /** The address to ask for [query]. `+`, `&` and `#` reach the server as part of it. */
    fun endpoint(query: String): String = base + SearchEngine.encodedQuery(query) + after

    /**
     * The suggestions in an answer in the server's order, without blanks and without a second one in letters of another size (Startpage repeats
     * them). [charset] is the answer's; one nobody knows, or that the body does not fit, is read as JSON says it is.
     */
    @Throws(SuggestionException.UnexpectedFormat::class)
    fun parse(body: ByteArray, charset: String? = null): List<String> {
        val named = charset?.let { name -> runCatching { Charset.forName(name) }.getOrNull() }
        val text = named?.takeIf { it != Charsets.UTF_8 }?.let { strictText(body, it) } ?: strictText(body, unicodeOf(body))
        val list = try {
            (JsonText(text.orEmpty().removePrefix("\uFEFF"), MOST_NESTED).read() as? List<*>)?.getOrNull(1) as? List<*>
        } catch (_: IllegalArgumentException) {
            null
        }
        val seen = HashSet<String>()
        return (list ?: throw SuggestionException.UnexpectedFormat()).filterIsInstance<String>().map { it.swiftTrimmed() }
            .filter { it.isNotEmpty() && seen.add(it.swiftLowercase().inOneSpelling()) }
    }

    /** JSON is UTF-8 unless its first signs, which are ASCII, take two bytes each. */
    private fun unicodeOf(body: ByteArray): Charset = when {
        body.size < 2 -> Charsets.UTF_8
        body[0] == 0xFE.toByte() && body[1] == 0xFF.toByte() || body[0] == 0xFF.toByte() && body[1] == 0xFE.toByte() -> Charsets.UTF_16
        body[0] == 0.toByte() -> Charsets.UTF_16BE
        body[1] == 0.toByte() -> Charsets.UTF_16LE
        else -> Charsets.UTF_8
    }

    private companion object {
        /** As deep as the iPhone's reader goes. */
        const val MOST_NESTED = 512
    }
}

/**
 * Fetches search suggestions while someone types.
 *
 * Each call ends the request of the one before, so only the newest text's answer is ever returned; the call before ends with a
 * `CancellationException`, which callers pass over. A request is given up after [timeout], whether its loader stops or not. There is no waiting
 * for a pause in typing: every key press asks at once.
 *
 * Privacy: text that [SuggestionPolicy] holds back, and anything typed in a private tab, never reaches the network.
 *
 * Speed: answers are kept in memory, so a query asked before returns without a request, and [cachedSuggestions] fills the list from the longest
 * kept beginning of the text while a request runs. [preconnect] warms the connection when the address bar opens. Every function may be called on
 * the main thread: loaders and the reading of answers never run on the caller's, whatever dispatcher [scope] has. The scope says how long they live.
 *
 * [clock] must go on while the phone sleeps (Android: `SystemClock.elapsedRealtimeNanos`), as the iPhone's does, or old answers stay fresh.
 */
class SuggestionClient(
    private val http: HttpLoader,
    private val scope: CoroutineScope,
    private val clock: TimeSource.WithComparableMarks,
    private val timeout: Duration = FixedChoices.suggestionTimeout,
    private val limit: Int = FixedChoices.maxSearchSuggestions,
    private val cacheSize: Int = FixedChoices.suggestionCacheSize,
    private val cacheLifetime: Duration = FixedChoices.suggestionCacheLifetime,
) {
    private class Kept(val suggestions: List<String>, val since: ComparableTimeMark)
    /** [query] in small letters and one spelling. */
    private data class Key(val source: SuggestionSource, val query: String) {
        override fun toString() = "Key"
    }

    /** Runs between a call's begin and its request, where another call may come in between. For tests of the order. */
    internal var whileClassifying: () -> Unit = {}

    private val lock = Any()
    private var current: Deferred<Result<List<String>>>? = null
    /** Counts the calls and the ends of them: a call whose number is no longer the newest asks and shows nothing. */
    private var newest = 0
    /** The least recently used answer first. */
    private val cache = LinkedHashMap<Key, Kept>(16, 0.75f, true)
    /** When each source was last asked for anything: its connection is still warm for a while. */
    private val lastContact = HashMap<SuggestionSource, ComparableTimeMark>()

    /**
     * Suggestions for [query] from the source of [engine]. Empty, without a request, for blank text, for text that is held back, and in a private
     * tab. Throws a [SuggestionException], or what the loader threw.
     */
    suspend fun suggestions(query: String, engine: SearchEngine, isPrivate: Boolean = false): List<String> {
        val mine = supersede()
        val trimmed = query.swiftTrimmed()
        whileClassifying()
        if (!allowsRemote(trimmed, isPrivate)) return emptyList()
        val source = engine.suggestionSource
        val key = key(source, trimmed)
        // It starts below, outside the lock and once its time counts.
        val task = scope.async(LOADING, CoroutineStart.LAZY) { resultOf { load(source, trimmed) } }
        try {
            synchronized(lock) {
                if (mine != newest) throw overtaken()
                kept(key)?.let { return it }
                lastContact[source] = clock.markNow()
                current = task
            }
            val answer = (withTimeoutOrNull(timeout) { task.await() } ?: throw SuggestionException.TimedOut()).getOrThrow()
            synchronized(lock) {
                if (mine != newest) throw overtaken()
                keep(key, answer)
            }
            return answer
        } finally {
            task.cancel()
        }
    }

    private fun overtaken() = CancellationException("a newer text was typed")

    /** Ends what runs and makes every call before now an old one. The number of the call that begins here. */
    private fun supersede(): Int {
        val older: Job?
        val number: Int
        synchronized(lock) {
            older = current
            current = null
            number = ++newest
        }
        // Outside the lock: a loader hears of it on this thread.
        older?.cancel()
        return number
    }

    private suspend fun load(source: SuggestionSource, query: String): List<String> {
        val answer = http.load(HttpRequest(source.endpoint(query), headers = mapOf("Accept" to "application/json"), timeout = timeout))
        if (answer.status !in 200..299) throw SuggestionException.BadStatus(answer.status)
        return source.parse(answer.body, answer.charset).take(limit)
    }

    /**
     * What is known at once: the kept answer for [query], or else the one for its longest kept beginning, with only the suggestions that still
     * start with [query]. Always empty when the text may not go to the engine.
     */
    fun cachedSuggestions(query: String, engine: SearchEngine, isPrivate: Boolean = false): List<String> {
        val trimmed = query.swiftTrimmed()
        if (!allowsRemote(trimmed, isPrivate)) return emptyList()
        val key = key(engine.suggestionSource, trimmed)
        synchronized(lock) {
            kept(key)?.let { return it }
            // At most as many as the cache holds, instead of a new key for every beginning of the text.
            var longest: Key? = null
            for ((other, answer) in cache) {
                if (other.source == key.source && other.query.length > (longest?.query?.length ?: 0) && key.query.beginsWith(other.query) && isFresh(answer)) longest = other
            }
            return longest?.let(::kept)?.filter { it.swiftLowercase().beginsWith(key.query) }.orEmpty()
        }
    }

    /**
     * Warms the connection to the source of [engine] with one small request, so that the first key press skips DNS, TCP and TLS. Nothing typed is
     * sent. Null when there is nothing to do: in a private tab, or when the source was asked for something a moment ago.
     */
    fun preconnect(engine: SearchEngine, isPrivate: Boolean = false): Job? {
        if (isPrivate && !FixedChoices.remoteSuggestionsInPrivateTabs) return null
        val source = engine.suggestionSource
        synchronized(lock) {
            if (lastContact[source]?.let { it.elapsedNow() < FixedChoices.suggestionPreconnectInterval } == true) return null
            lastContact[source] = clock.markNow()
        }
        val request = HttpRequest(source.endpoint(""), method = "HEAD", timeout = timeout)
        return scope.launch(LOADING) {
            // Its answer is no news: a server that is not there shows itself to the first request that matters.
            val load = scope.async(LOADING, CoroutineStart.LAZY) { resultOf { http.load(request) } }
            try {
                withTimeoutOrNull(timeout) { load.await() }
            } finally {
                load.cancel()
            }
        }
    }

    /** Ends the running request, if any. Call it when the address bar closes. */
    fun cancel() {
        supersede()
    }

    private fun key(source: SuggestionSource, query: String) = Key(source, query.swiftLowercase().inOneSpelling())

    private fun isFresh(answer: Kept) = answer.since.elapsedNow() < cacheLifetime

    private fun kept(key: Key): List<String>? {
        val answer = cache[key] ?: return null
        if (isFresh(answer)) return answer.suggestions
        cache.remove(key)
        return null
    }

    private fun keep(key: Key, suggestions: List<String>) {
        cache[key] = Kept(suggestions, clock.markNow())
        while (cache.size > cacheSize) cache.remove(cache.keys.first())
    }

    companion object {
        /** Where loaders run, whatever dispatcher the app's scope has: one may hold its thread, and that must never be the one that asked. */
        private val LOADING = Dispatchers.IO

        /** A failure is a value here: thrown inside [scope], it would end the scope and every request after it. */
        private suspend fun <T> resultOf(work: suspend () -> T): Result<T> = try {
            Result.success(work())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }

        /** Whether [query] may go to the engine at all: never from a private tab, never when it looks like an address. */
        fun allowsRemote(query: String, isPrivate: Boolean): Boolean =
            (!isPrivate || FixedChoices.remoteSuggestionsInPrivateTabs) && SuggestionPolicy.allowsRemote(query)
    }
}
