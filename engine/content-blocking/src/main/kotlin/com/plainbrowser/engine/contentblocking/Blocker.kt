package com.plainbrowser.engine.contentblocking

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.hideNameLength
import com.plainbrowser.core.signposts.MainThreadGuard
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicInteger

/** Who stopped a load, if anybody did. The order is the library's. */
enum class BlockDecision { LOAD, NETWORK, PAGES, COOKIES }

/** What the person chose for the site of the page. */
data class SiteChoices(val blocksContent: Boolean = true, val blocksCookieBanners: Boolean = true, val opensAnyway: Boolean = false) {
    internal val bits get() = (if (blocksContent) 1 else 0) + (if (blocksCookieBanners) 2 else 0) + (if (opensAnyway) 4 else 0)
}

/** What hides parts of one page, from one of the two switches. */
class HideRules internal constructor(
    val selectors: List<String>,
    /** Whether [Blocker.hideByName] has more, for the classes and ids that are on the page. */
    val asksForNames: Boolean,
    internal val isCookieBanners: Boolean,
    internal val exceptions: ByteArray,
)

/**
 * The content blocker: which loads go through, and what a page hides. One for the process.
 *
 * [decide] is quick and works on any thread, also the main one and several of WebView's at once. What happens when something is wrong:
 *
 * | What | Who can cause it | What happens |
 * |---|---|---|
 * | No rules yet, or none could be read | the app's own files | Everything loads, as on the iPhone where a list is missing |
 * | A page's address is long, odd or none | the page | Only its origin is asked with; without one its loads count as those of an unknown page and stay blocked |
 * | A load's address is too long | the page | It is judged by its first 64 KiB, without the user name before the host |
 * | A load's address has no host | the page | That load goes through: no rule could name it |
 * | A load's address makes the matcher panic | the page | The library makes the same rules anew and asks again. At a second panic that load goes through, no other |
 * | The rules cannot be made anew | memory | The load goes through, and the files are read again |
 * | A new set is refused or fails | the app's own files | The one in use stays |
 */
class Blocker internal constructor(private val files: RuleFiles, private val worker: Executor, private val library: Lazy<BlockerCalls>) {
    /** [worker] never runs on the main thread. */
    constructor(files: RuleFiles, worker: Executor) : this(files, worker, lazy { BlockerNative })
    internal constructor(files: RuleFiles, worker: Executor, calls: BlockerCalls) : this(files, worker, lazyOf(calls))

    /** The first call reads the library from the disk: [prepare]'s. */
    private val calls by library
    internal val hasReadLibrary get() = library.isInitialized()

    /** After each change of the set: the old one goes, and the new one, which a panic may have made, gets its lanes for matches at the same time. */
    private val tending = Errand { calls.freeOld(); look(calls.widen()) }
    private val mending = Errand { Signposter.interval(Signposts.contentBlockingPrepare) { load() || build() } }

    @Volatile private var hasRules = false

    /**
     * Puts the rules of this build in place; false when they could not be. Blocks, so never on the main thread. Rules that are in use stay
     * then. Only where there are none do the raw lists stand in.
     */
    fun prepare(): Boolean {
        MainThreadGuard.check()
        return Signposter.interval(Signposts.contentBlockingPrepare) { load() || !hasRules && build() }
    }

    private fun load(): Boolean {
        val index = RuleIndex.of(files) ?: return false
        val (network, pages, cookies) = ENGINES.map { index.map(files, it) ?: return false }
        return isDone(calls.load(index.build.encodeToByteArray(), network, pages, cookies))
    }

    /** From the raw lists in the app. About a hundred times as long as [load]: only when the engine files are not this build's. */
    private fun build(): Boolean {
        val index = RuleIndex.of(files) ?: return false
        val lists = LISTS.map { index.read(files, it) ?: return false }
        return isDone(calls.build(lists.toTypedArray(), 1 shl LISTS.indexOf(COOKIE_LIST)))
    }

    private fun isDone(answer: Int): Boolean = (look(answer) == BlockDecision.LOAD.ordinal).also {
        if (!it) return@also
        hasRules = true
        // Not before the answer: the first page waits for that.
        tending.ask()
    }

    /**
     * Whether a load goes through. [source] is where the page in the tab or the worker is, or [PageOrigin.unknown]. For [LoadKind.PAGE] it
     * does not count.
     */
    fun decide(address: String, source: PageOrigin, kind: LoadKind, choices: SiteChoices): BlockDecision {
        if (choices.bits and 3 == 0) return BlockDecision.LOAD
        val from = if (kind == LoadKind.PAGE) "" else source.address
        val answer = look(calls.decide(beginning(address), from.encodeToByteArray(), kind.ordinal, choices.bits))
        return BlockDecision.entries.getOrElse(answer) { BlockDecision.LOAD }
    }

    /** The rules for a page or a frame at [address]; none where a switch is off. Not on the main thread: it can take milliseconds. */
    fun hideRules(address: String, choices: SiteChoices): List<HideRules> {
        MainThreadGuard.check()
        val answer = read(calls.hideRules(beginning(address), choices.bits)) ?: return emptyList()
        return listOf(false, true).mapNotNull { isCookieBanners ->
            val state = answer.next()
            val selectors = answer.lines()
            val exceptions = answer.text()
            HideRules(selectors, state == 2, isCookieBanners, exceptions).takeIf { state != 0 }
        }
    }

    /** More selectors, for names that are on the page, however many. One with a line end in it is no name, and a very long one is in no rule. */
    fun hideByName(rules: HideRules, classes: Collection<String>, ids: Collection<String>): List<String> {
        MainThreadGuard.check()
        if (!rules.asksForNames) return emptyList()
        val found = LinkedHashSet<String>()
        val part = arrayOf(StringBuilder(), StringBuilder())
        fun ask() {
            if (part.all { it.isEmpty() }) return
            val names = "${part[0]}\u0000${part[1]}".encodeToByteArray()
            read(calls.hideByName(rules.isCookieBanners, names, rules.exceptions))?.let { found += it.lines() }
            part.forEach { it.clear() }
        }
        for ((n, names) in listOf(classes, ids).withIndex()) for (name in names) {
            if (name.isEmpty() || name.length > FixedChoices.hideNameLength || name.any { it == '\n' || it == '\r' || it == '\u0000' }) continue
            if (part.sumOf { it.length } + name.length >= MOST_NAMES) ask()
            if (part[n].isNotEmpty()) part[n].append('\n')
            part[n].append(name)
        }
        ask()
        return found.toList()
    }

    /** What the library looks at of an address, cut before it is copied. A user name goes first: a long one would push the host out. */
    private fun beginning(address: String): ByteArray {
        if (address.length <= LONGEST_ADDRESS) return address.encodeToByteArray()
        val start = address.indexOf("://") + 3
        val end = address.indexOfAny(charArrayOf('/', '?', '#'), start).let { if (it < 0) address.length else it }
        val host = address.lastIndexOf('@', end - 1) + 1
        val from = if (host > start) host else start
        return (address.substring(0, start) + address.substring(from, minOf(address.length, from + LONGEST_ADDRESS))).encodeToByteArray()
    }

    /** The answer without its flag. What it asks for goes to the worker. */
    private fun look(answer: Int): Int {
        if (answer and Answer.OLD_WAITS != 0) tending.ask()
        val low = answer and Answer.LOW
        if (low == Answer.BROKEN) mending.ask()
        return low
    }

    /** Work for the worker, asked for by many at once: it is there once. What is asked for while it runs is done after it, never forgotten. */
    private inner class Errand(private val work: () -> Any) {
        private val state = AtomicInteger(IDLE)

        fun ask() {
            if (state.getAndUpdate { if (it == IDLE) ASKED else AGAIN } != IDLE) return
            try { worker.execute(::run) } catch (_: RejectedExecutionException) { state.set(IDLE) }
        }

        private fun run() {
            do {
                state.set(ASKED)
                try { val _ = work() } catch (fault: Throwable) { state.set(IDLE); throw fault }
            } while (!state.compareAndSet(ASKED, IDLE))
        }
    }

    private fun read(bytes: ByteArray?): Lines? {
        if (bytes == null || bytes.isEmpty()) return null
        val first = bytes[0].toInt()
        val answer = (first and Answer.OLD_IN_BYTES.inv() and Answer.LOW) or (if (first and Answer.OLD_IN_BYTES != 0) Answer.OLD_WAITS else 0)
        return if (look(answer) == 0) Lines(bytes) else null
    }

    /** Reads what `write_lines` in rust/jni/src/lib.rs wrote. */
    private class Lines(private val bytes: ByteArray) {
        private var at = 1
        fun next() = bytes[at++].toInt()

        /** Up to the zero byte. */
        fun text(): ByteArray {
            val from = at
            while (bytes[at] != 0.toByte()) at++
            return bytes.copyOfRange(from, at++)
        }

        fun lines(): List<String> = text().decodeToString().split('\n').filter { it.isNotEmpty() }
    }

    internal companion object {
        private const val IDLE = 0
        private const val ASKED = 1
        private const val AGAIN = 2

        /** `LONGEST_ADDRESS` in rust/blocker/src/engines.rs, which cuts the bytes at the same number. */
        const val LONGEST_ADDRESS = 64 * 1024

        /** Characters in one question: at three bytes each less than `MOST_NAMES` in rust/jni/src/lib.rs. */
        const val MOST_NAMES = 64 * 1024

        val ENGINES = listOf("network.engine", "pages.engine", "cookies.engine")
        const val COOKIE_LIST = "fanboy-cookiemonster.txt"

        /** In the order of contract/blocklists/sources.json: a line that an earlier list has is not taken again. */
        val LISTS = listOf("easylist.txt", "easyprivacy.txt", COOKIE_LIST)
    }
}
