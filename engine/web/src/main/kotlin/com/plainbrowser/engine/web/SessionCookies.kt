package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.Asker
import com.plainbrowser.core.browsercore.PageCookies
import java.util.concurrent.CompletableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asExecutor

/**
 * The only way to the cookies of one private session. Once that is over nobody asks its profile, nor sets anything there: a file that still comes has for its first address
 * what was read when it came, and for a later one nothing. On any thread.
 */
internal class SessionCookies {
    private var inside = 0
    private var isOver = false
    private val left = Job()

    /** @return done when the last one that is asking has its answer: the profile is emptied after that */
    fun end(): Job {
        val isEmpty = synchronized(this) { isOver = true; inside == 0 }
        if (isEmpty) { val _ = left.complete() }
        return left
    }

    private fun enter() = synchronized(this) { !isOver.also { if (!it) inside++ } }

    private fun leave() {
        val isLast = synchronized(this) { --inside == 0 && isOver }
        if (isLast) { val _ = left.complete() }
    }

    fun of(cookies: PageCookies): PageCookies = Way(cookies, emptyMap(), null)

    private inner class Way(private val cookies: PageCookies, private val firsts: Map<String, Asker>, private val kept: CompletableFuture<Map<String, String?>>?) : PageCookies {
        override fun of(address: String, asker: Asker): String? {
            if (enter()) try { return cookies.of(address, asker) } finally { leave() }
            return if (firsts[address] == asker) kept?.join()?.get(address) else null
        }

        override fun came(address: String, asker: Asker, lines: List<String>) { if (enter()) try { cookies.came(address, asker, lines) } finally { leave() } }

        override fun held(firsts: Map<String, Asker>): PageCookies {
            if (!enter()) return this
            return Way(cookies, firsts, CompletableFuture.supplyAsync({ try { firsts.mapValues { cookies.of(it.key, it.value) } } finally { leave() } }, Dispatchers.IO.asExecutor()))
        }
    }
}
