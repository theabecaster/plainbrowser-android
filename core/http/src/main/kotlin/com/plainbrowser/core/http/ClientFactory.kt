package com.plainbrowser.core.http

import com.plainbrowser.core.http.HttpFailure.Kind
import com.plainbrowser.core.signposts.MainThreadGuard
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.NANOSECONDS
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.ConnectionSpec
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.AsyncTimeout
import okio.Buffer
import okio.BufferedSink
import okio.ForwardingSource
import okio.Source
import okio.buffer

/** [idle]: how long nothing may move. [whole]: how long all of it may take, from the first look at the name to the last byte of the answer. */
internal data class Limits(val idle: Duration, val whole: Duration)

/** Whom to trust instead of the system, for the tests' own servers. */
internal class Trust(val sockets: SSLSocketFactory, val manager: X509TrustManager)

/**
 * One request as it goes out: every header it has is here. [limit]: the most its answer may bring over the wire; [promised]: whether an answer that names a
 * greater length is refused at once, or only what comes counts. [content]: a body that is no array,
 * instead of [body], and [writer] whoever writes it. [hop]: how many redirects led here.
 */
internal class Outgoing(
    val method: String, val url: HttpUrl, val headers: List<Pair<String, String>>, val body: ByteArray? = null, val limit: Int? = null, val promised: Boolean = true,
    val content: RequestBody? = null, val writer: Turn? = null, val hop: Int = 0,
)

/** One piece of work on another thread, which begins once or never. After [close], as often as that is called, it is over or will not begin. */
internal class Turn {
    private enum class State { WAITS, WORKS, NEVER }
    private val state = AtomicReference(State.WAITS)
    private val over = CompletableDeferred<Unit>()

    fun begin(): Boolean = state.compareAndSet(State.WAITS, State.WORKS)
    fun end() { over.complete(Unit) }

    suspend fun close() {
        state.compareAndSet(State.WAITS, State.NEVER)
        if (state.get() == State.WORKS) withContext(NonCancellable) { over.await() }
    }
}

/**
 * One of the nine clients, or one of several of a kind ([GroupedClient]). This file alone makes an `OkHttpClient`; `sourceRules` refuses the name
 * elsewhere.
 *
 * Each has connections, threads and TLS sessions of its own, so nothing one of them knows can reach another. Making this object costs nothing: the
 * library's client, whose making reads the system's certificates, comes with the first call, off the main thread. [isPrivate]: it asks for private tabs.
 */
internal class PlainClient(
    val rules: ClientRules, private val server: PlainServer?, val limits: Limits, private val trust: Trust? = null, val isPrivate: Boolean = false,
) {
    private val made = lazy(::make)
    private val http by made
    private val running = ConcurrentHashMap.newKeySet<Running>()
    @Volatile private var closed = false
    private var holders = 0
    private var retired = false

    private fun make(): OkHttpClient {
        MainThreadGuard.check()
        val tls = if (rules.webTls) ConnectionSpec.MODERN_TLS else ConnectionSpec.RESTRICTED_TLS
        val takesPlainHttp = rules.plainHttp || (rules.testServer && server?.origin?.isSecure == false)
        val builder = OkHttpClient.Builder()
            .connectionPool(ConnectionPool())
            // A host's share is the library's whole number: with HTTP/2 the calls to one server share a connection, and none should wait for five others.
            .dispatcher(Dispatcher().apply { maxRequestsPerHost = rules.perHost ?: maxRequests; idleCallback = Runnable(::letGo) })
            .connectionSpecs(if (takesPlainHttp) listOf(tls, ConnectionSpec.CLEARTEXT) else listOf(tls))
            .followRedirects(false).followSslRedirects(false)
            .cookieJar(CookieJar.NO_COOKIES).cache(null)
            .authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE)
            .addInterceptor(HeldAnswers.Release).addNetworkInterceptor(HeldAnswers.Hold)
            .addNetworkInterceptor(WireLimit.Counted).addNetworkInterceptor(Interceptor(::secondWall))
        trust?.let { builder.sslSocketFactory(it.sockets, it.manager) }
        return builder.idle(limits).build()
    }

    private fun OkHttpClient.Builder.idle(limits: Limits): OkHttpClient.Builder {
        val wait = limits.idle.inWholeMilliseconds.coerceAtLeast(1)
        return connectTimeout(wait, MILLISECONDS).readTimeout(wait, MILLISECONDS).writeTimeout(wait, MILLISECONDS)
    }

    /** The address was checked before; this looks at what the library is about to send. */
    private fun secondWall(chain: Interceptor.Chain): Response {
        val request = chain.request()
        rules.check(request.url, emptyList(), server)
        if (request.url.isHttps && chain.connection()?.handshake() == null) throw HttpFailure(Kind.REFUSED)
        return chain.proceed(request)
    }

    /**
     * Checks [request] and makes its call. The whole time begins now: that the first call has to make the library's client is part of it. Other [limits]
     * than the client's own keep its connections. Blocks the first time.
     */
    fun start(request: Outgoing, limits: Limits = this.limits): Running {
        val began = TimeSource.Monotonic.markNow()
        MainThreadGuard.check()
        if (closed) throw HttpFailure(Kind.CLOSED)
        require(limits.idle > Duration.ZERO) { "a wait of nothing is one without an end to the library" }
        try { rules.check(request.url, request.headers, server) } catch (_: HttpFailure) { refuse(request.url, request.hop) }
        val headers = Headers.Builder()
        if (request.headers.none { it.first.equals("User-Agent", ignoreCase = true) }) headers.add("User-Agent", USER_AGENT)
        // The rules have read the values, and take letters outside ASCII in a cookie alone.
        for ((name, value) in request.headers) headers.addUnsafeNonAscii(name, value)
        val body = if (request.method in ONLY_ASK) null else request.content ?: OnceBody(request.body ?: ByteArray(0))
        val client = if (limits.idle == this.limits.idle) http else http.newBuilder().idle(limits).build()
        val asked = Request.Builder().url(request.url).headers(headers.build()).method(request.method, body)
        request.limit?.let { asked.tag(WireLimit::class.java, WireLimit(it, request.promised)) }
        val left = limits.whole - began.elapsedNow()
        if (left <= Duration.ZERO) throw HttpFailure(Kind.TIMED_OUT)
        return Running(client.newCall(asked.build()), left) { NetworkWatch.current?.saw(this, request.url, request.hop, request.headers, asked = true) }
    }

    /** Sends nothing to [url], which the client's rules or its owner's do not allow. Null when it is no address. */
    fun refuse(url: HttpUrl?, hop: Int = 0, why: Kind = Kind.REFUSED): Nothing {
        NetworkWatch.current?.saw(this, url, hop, emptyList(), asked = false)
        throw HttpFailure(why)
    }

    /**
     * Sends [request] and gives its answer to [read] on a thread of this client. When this returns, [read] is over, after a cancel or a time limit too, and so is
     * the request's writer. What [read] left unread never comes: the call ends with it. An error of [read]'s own, such as a full disk, comes out as it is.
     */
    suspend fun <T> ask(request: Outgoing, limits: Limits = this.limits, read: (Response) -> T): T {
        currentCoroutineContext().ensureActive()
        val running = start(request, limits)
        val reader = Turn()
        var own: IOException? = null
        try {
            return running.answer { answer ->
                if (!reader.begin()) throw HttpFailure(Kind.CLOSED) // nobody waits any more
                val network = Heard(answer.body.source())
                val response = answer.newBuilder().body(network.buffer().asResponseBody(answer.body.contentType(), answer.body.contentLength())).build()
                try {
                    read(response).also {
                        // First the call: closing alone would read on for a moment. After the last byte neither does anything.
                        running.call.cancel()
                        response.close()
                    }
                } catch (error: Throwable) {
                    if (error is IOException && network.trouble == null) own = error
                    running.call.cancel()
                    throw error
                } finally {
                    reader.end()
                }
            }
        } catch (error: HttpFailure) {
            // Only when the reader is over is it known what went wrong for it.
            reader.close()
            throw error.orOwn(own)
        } finally {
            running.finish()
            reader.close()
            request.writer?.close()
        }
    }

    /** Runs [block] on a thread of this client. */
    fun execute(block: Runnable) = http.dispatcher.executorService.execute(block)

    /** Ends what runs, lets the connections go and takes no request any more. Returns at once, and may be called on any thread. */
    fun close() {
        closed = true
        if (!made.isInitialized()) return
        // Threads without work end now, and the others with their work, instead of a minute later. Nothing that still ends is refused a thread.
        threads.setKeepAliveTime(0, NANOSECONDS)
        if (running.isNotEmpty() || http.connectionPool.connectionCount() > 0) execute {
            running.forEach { it.call.cancel() }
            letGo()
        }
    }

    /** The library's own, which it makes as one of these. */
    private val threads get() = http.dispatcher.executorService as ThreadPoolExecutor

    /** Takes a place in this client until [leave]. */
    fun hold() { synchronized(this) { holders++ } }

    fun leave() { if (synchronized(this) { --holders == 0 && retired }) close() }

    /** Closes the client as soon as nobody holds it. May be called on any thread. */
    fun retire() { if (synchronized(this) { retired = true; holders == 0 }) close() }

    /** What ends after [close] leaves its connection behind for the next call, and there is none. */
    private fun letGo() { if (closed) http.connectionPool.evictAll() }

    internal val isMade get() = made.isInitialized()
    internal fun idleConnections() = http.connectionPool.idleConnectionCount()
    internal fun threadCount() = threads.poolSize
    internal fun connections() = http.connectionPool.connectionCount()

    /** A call from the moment somebody asks until [finish]: its [whole] time also passes while it waits for a free thread, which the library's own limit leaves out. */
    inner class Running(val call: Call, whole: Duration, private val goesOut: () -> Unit) {
        @Volatile private var expired = false
        private val finished = AtomicBoolean()
        private var onExpiry: () -> Unit = {}
        private val clock = object : AsyncTimeout() {
            override fun timedOut() {
                expired = true
                call.cancel()
                onExpiry()
            }
        }.apply { if (whole.isFinite()) timeout(whole.inWholeNanoseconds, NANOSECONDS) }

        /**
         * The answer as [read] makes it. Who stops waiting ends the call: its connection is closed, or with HTTP/2 its stream, and no other call's.
         * What [read] made and nobody took goes to [drop].
         */
        suspend fun <T> answer(drop: (T) -> Unit = {}, read: (Response) -> T): T {
            return suspendCancellableCoroutine { waiting ->
                val settled = AtomicBoolean()
                fun fail(error: Throwable) { if (settled.compareAndSet(false, true)) waiting.resumeWithException(error) }
                onExpiry = { fail(HttpFailure(Kind.TIMED_OUT)) }
                waiting.invokeOnCancellation { call.cancel() }
                // Whoever closes the client from here on finds this call. Who closed it before does not, and who is gone asks nothing.
                running += this
                if (closed) fail(HttpFailure(Kind.CLOSED))
                if (!waiting.isActive) return@suspendCancellableCoroutine
                goesOut()
                clock.enter()
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) = fail(failure(e, inBody = false))
                    override fun onResponse(call: Call, response: Response) {
                        val answer = try {
                            read(response)
                        } catch (error: Throwable) {
                            // First the call: closing alone would read on for a moment, to save the connection.
                            call.cancel()
                            response.close()
                            return fail(if (error is IOException) failure(error, inBody = true) else error)
                        }
                        if (settled.compareAndSet(false, true)) waiting.resume(answer) { _, unused, _ -> drop(unused) } else drop(answer)
                    }
                })
                // Closed since the call was made: whoever closed the client did not see this one.
                if (closed) call.cancel()
            }
        }

        fun failure(error: IOException, inBody: Boolean) = when {
            expired -> HttpFailure(Kind.TIMED_OUT)
            closed -> HttpFailure(Kind.CLOSED)
            else -> HttpFailure.of(error, inBody)
        }

        /** Nobody waits for it any more. */
        fun finish() {
            if (!finished.compareAndSet(false, true)) return
            clock.exit()
            running -= this
            if (closed) letGo()
        }
    }

    companion object {
        /** The product and nothing about the phone. */
        const val USER_AGENT = "Plain"
        /** The library may send these again when a kept connection turns out dead. Every other method may have changed something, and goes out once. */
        private val ONLY_ASK = setOf("GET", "HEAD")
    }
}

/** Goes out once. The library repeats a request that a dead connection swallowed; never one whose body has begun to travel, because the server may have acted on it. */
private class OnceBody(private val bytes: ByteArray) : RequestBody() {
    override fun contentType() = null
    override fun contentLength() = bytes.size.toLong()
    override fun isOneShot() = true
    override fun writeTo(sink: BufferedSink) { sink.write(bytes) }
}

/**
 * The library asks again by itself after a 408 and after a 503 that says `Retry-After: 0`. When to ask again is the caller's to decide, as on the
 * iPhone, so the library sees a wait that it does not take, and the caller sees what the server said.
 */
private object HeldAnswers {
    private const val HEADER = "Retry-After"
    private const val HELD = "Plain-Held-Retry-After"

    val Hold = Interceptor { chain ->
        val answer = chain.proceed(chain.request())
        if (answer.code != 408 && answer.code != 503) return@Interceptor answer
        answer.newBuilder().removeHeader(HELD).apply { answer.header(HEADER)?.let { header(HELD, it) } }.header(HEADER, "1").build()
    }
    val Release = Interceptor { chain ->
        val answer = chain.proceed(chain.request())
        if (answer.code != 408 && answer.code != 503) return@Interceptor answer
        val said = answer.header(HELD)
        answer.newBuilder().removeHeader(HELD).removeHeader(HEADER).apply { said?.let { header(HEADER, it) } }.build()
    }
}

/** The most an answer may bring over the wire. The library unpacks an answer and then no longer says how long it was; this looks before that. */
private class WireLimit(val bytes: Int, val promised: Boolean) {
    private inner class Counting(source: Source) : ForwardingSource(source) {
        private var came = 0L
        override fun read(sink: Buffer, byteCount: Long): Long {
            val count = super.read(sink, byteCount)
            if (count > 0) came += count
            if (came > bytes) throw HttpFailure(Kind.TOO_LONG)
            return count
        }
    }

    companion object {
        val Counted = Interceptor { chain ->
            val answer = chain.proceed(chain.request())
            val limit = chain.request().tag(WireLimit::class.java) ?: return@Interceptor answer
            val body = answer.body
            // A refusal's length is no matter: its reader takes the status and leaves the rest.
            if (limit.promised && answer.isSuccessful && body.contentLength() > limit.bytes) {
                answer.close()
                throw HttpFailure(Kind.TOO_LONG)
            }
            answer.newBuilder().body(limit.Counting(body.source()).buffer().asResponseBody(body.contentType(), body.contentLength())).build()
        }
    }
}

/** What the reader's or the writer's [own] side met, unless the call was ended from outside: that is then the reason for everything else. */
internal fun HttpFailure.orOwn(own: IOException?): IOException = if (own == null || kind == Kind.TIMED_OUT || kind == Kind.CLOSED) this else own

/** Remembers what the network did wrong while somebody read. */
private class Heard(source: Source) : ForwardingSource(source) {
    @Volatile var trouble: IOException? = null
        private set
    override fun read(sink: Buffer, byteCount: Long): Long = try { super.read(sink, byteCount) } catch (error: IOException) { trouble = error; throw error }
}

/** The whole body, or [Kind.TOO_LONG] before a byte past [limit] is kept. */
internal fun Response.wholeBody(limit: Int): ByteArray {
    if (body.contentLength() > limit) throw HttpFailure(Kind.TOO_LONG)
    val source = body.source()
    if (source.request(limit + 1L)) throw HttpFailure(Kind.TOO_LONG)
    return source.buffer.readByteArray().also { close() }
}
