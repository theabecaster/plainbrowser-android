package com.plainbrowser.core.http

import okhttp3.HttpUrl

/** Hears of every address that a client asks or refuses. Empty in every build but `traffic`, where a launch argument may put [NetworkLog] here. */
internal fun interface NetworkWatch {
    fun saw(client: PlainClient, url: HttpUrl?, hop: Int, headers: List<Pair<String, String>>, asked: Boolean)

    companion object {
        @Volatile var current: NetworkWatch? = null
    }
}

/**
 * The lines that the traffic session reads (docs/plan/01, 2.4): one for each address that a client asks, each hop of a redirect too, or refuses.
 *
 * A line holds the [part] of the session, the client's name, the host, the route's first word when the server is Plain's own, the hop's number, and
 * whether a cookie, a session and `Plain-Client` went along: yes or no. It never holds a path of a site, a query, a value or a body, and of a private
 * tab not even the host. A request that the library repeats on a new connection by itself is one line.
 *
 * Only the source set `traffic` of `:app` may name this object. `sourceRules` refuses the name everywhere else, and `verifyTestCode` looks for it in
 * every finished release.
 */
object NetworkLog {
    private val PART = Regex("[A-Za-z0-9._-]+")
    private val ROUTE = Regex("[a-z-]{1,24}")

    /**
     * From now on every client writes its lines to [write], on whatever thread it runs. The first line says that it does, and what this app is: [about].
     * Without it, an app that asked nothing and one that recorded nothing would look the same.
     */
    fun open(part: String, about: String, write: (String) -> Unit) {
        require(PART.matches(part)) { "a part of the session is one word" }
        NetworkWatch.current = Lines(part, write)
        write("part=$part begin $about")
    }

    /** A name that the phone's DNS is asked for. It goes through no client, so whoever asks says so. */
    fun lookup(host: String) { (NetworkWatch.current as? Lines)?.lookup(host) }

    /** The last line, from whoever hears of the addresses now: how many came between, so that a lost one shows too. */
    fun end() { (NetworkWatch.current as? Lines)?.end() }

    private class Lines(private val part: String, private val write: (String) -> Unit) : NetworkWatch {
        private var count = 0

        @Synchronized override fun saw(client: PlainClient, url: HttpUrl?, hop: Int, headers: List<Pair<String, String>>, asked: Boolean) {
            fun has(name: String) = if (headers.any { it.first.equals(name, ignoreCase = true) }) "yes" else "no"
            count++
            write(
                "part=$part client=${client.rules.word} host=${host(client, url)} route=${route(client, url)} hop=$hop cookie=${has("Cookie")} " +
                    "authorization=${has("Authorization")} plain-client=${has("Plain-Client")} ${if (asked) "asked" else "refused"}",
            )
        }

        @Synchronized fun lookup(host: String) {
            count++
            write("part=$part client=lookup host=$host route=- hop=0 cookie=no authorization=no plain-client=no asked")
        }

        @Synchronized fun end() = write("part=$part end lines=$count")
    }

    internal fun shut() { NetworkWatch.current = null }

    /** `LINK_PREVIEW` is `linkPreview` in the plan's table. */
    private val ClientRules.word get() = name.lowercase().replace(Regex("_([a-z])")) { it.groupValues[1].uppercase() }

    private fun host(client: PlainClient, url: HttpUrl?) = when {
        client.isPrivate -> "private"
        url == null -> "-"
        url.port == HttpUrl.defaultPort(url.scheme) -> url.host
        else -> "${url.host}:${url.port}"
    }

    private fun route(client: PlainClient, url: HttpUrl?) = if (!client.rules.ownServer) "-" else url?.pathSegments?.getOrNull(1)?.takeIf(ROUTE::matches) ?: "-"
}
