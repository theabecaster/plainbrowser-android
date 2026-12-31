package com.plainbrowser.spike.engine

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * One list for a tab: Plain's, with the engine's own as a window in it (docs/plan/02, 2.7). Small and of this spike alone; step 7.6 writes the
 * real one. Main thread.
 */
class TabList {
    /** [PAGE] may be loaded by its address, [FORM] answered a POST, [LOCAL] has an address that nobody can load. */
    enum class Kind { PAGE, FORM, LOCAL }

    /** [kind] is null only in what an engine tells: it does not know it. */
    data class Entry(val address: String, val title: String, val kind: Kind?)

    /** What a move of the person asks for. */
    sealed interface Step {
        /** The engine's own call. */
        data class Engine(val by: Int) : Step
        data class Load(val address: String) : Step

        /** The page came from a form: nothing is loaded. */
        data object Form : Step

        /** The page cannot come back: nothing is loaded. */
        data object Gone : Step
    }

    var entries = emptyList<Entry>()
        private set
    var current = -1
        private set

    /** Where the engine's first entry sits, or null while the engine's list has nothing to do with this one. */
    private var window: Int? = 0
    private var windowSize = 0
    private var hasLanded = false

    val canGoBack get() = current > 0
    val canGoForward get() = current < entries.size - 1

    /** The engine's whole list, as it is now. */
    fun engineHas(list: List<Entry>, index: Int) {
        if (list.isEmpty()) return
        val from = window ?: run {
            // The engine has to let go of all but the page that was loaded by its address.
            if (!hasLanded || list.size != 1) return
            entries = entries.toMutableList().also { it[current] = known(list[0], it[current]) }
            window = current
            windowSize = 1
            hasLanded = false
            return
        }
        val before = entries.subList(from, from + windowSize)
        val merged = list.mapIndexed { n, entry -> known(entry, before.getOrNull(n)) }
        // The same pages: only a move, or another title. Anything else is a new page, and what came after it is gone.
        val isMove = list.map { it.address } == before.map { it.address }
        // A page that takes the place of the last one leaves what is past the window, since nobody went on from there.
        val isReplaced = list.size == before.size && list.dropLast(1).map { it.address } == before.dropLast(1).map { it.address }
        entries = entries.subList(0, from) + merged + if (isMove || isReplaced) entries.drop(from + windowSize) else emptyList()
        windowSize = list.size
        current = from + index
    }

    private fun known(told: Entry, before: Entry?) =
        if (told.kind != null) told else told.copy(kind = before?.takeIf { it.address == told.address }?.kind ?: if (told.address.startsWith("http")) Kind.PAGE else Kind.LOCAL)

    /** The page on screen turned out to be the answer to a form. */
    fun isForm(address: String) {
        val entry = entries.getOrNull(current)?.takeIf { it.address == address } ?: return
        entries = entries.toMutableList().also { it[current] = entry.copy(kind = Kind.FORM) }
    }

    /** Back and Forward and picks in the list; 0 is the page itself, after a relaunch. Null: there is no such entry. */
    fun step(by: Int): Step? {
        val to = current + by
        val entry = entries.getOrNull(to) ?: return null
        window?.let { if (to in it until it + windowSize) return Step.Engine(by) }
        current = to
        window = null
        hasLanded = false
        return when (entry.kind) {
            Kind.FORM -> Step.Form
            Kind.LOCAL -> Step.Gone
            else -> Step.Load(entry.address)
        }
    }

    /** The page of [Step.Load] has committed. True: the engine's list has to be emptied but for it. */
    fun landed(): Boolean {
        if (window != null) return false
        hasLanded = true
        return true
    }

    /** Version, current entry and number of entries, then a line for each. */
    fun write(): String = (listOf("$VERSION $current ${entries.size}") + entries.map { "${checkNotNull(it.kind).name} ${coded(it.address)} ${coded(it.title)}" }).joinToString("\n", postfix = "\n")

    companion object {
        private const val VERSION = 1
        private fun coded(text: String) = "+" + URLEncoder.encode(text, "UTF-8")
        private fun decoded(text: String) = URLDecoder.decode(text.drop(1), "UTF-8")

        /** Of a tab that no engine has yet. A text that is no list of this version is an [IllegalArgumentException]. */
        fun read(text: String): TabList = TabList().apply {
            val lines = text.split('\n')
            val head = lines[0].split(' ').map { it.toInt() }
            require(head.size == 3 && head[0] == VERSION) { "another version" }
            require(lines.size == head[2] + 2 && lines.last().isEmpty()) { "not whole" }
            entries = lines.subList(1, head[2] + 1).map { line ->
                val (kind, address, title) = line.split(' ').also { require(it.size == 3) { "no entry" } }
                Entry(decoded(address), decoded(title), Kind.valueOf(kind))
            }
            current = head[1]
            require(current in entries.indices || entries.isEmpty()) { "entry $current of ${entries.size}" }
            window = null
        }
    }
}

/**
 * The last settled page of a tab: what may be written to the disk (docs/plan/02, 2.7, "Committed-page safeguard"). While a page is on its way the
 * engine's word may be about that one, so it is not asked. [isOff] is the control: it is asked all the same.
 */
class Settled<T>(private val isOff: Boolean = false, private val read: () -> T) {
    var value: T? = null
        private set
    private var onItsWay: Any? = null

    fun began(navigation: Any) { onItsWay = navigation }

    /** It committed, failed, was stopped or became a download. The end of one that another has replaced says nothing. */
    fun ended(navigation: Any) {
        if (onItsWay != navigation) return
        onItsWay = null
        value = read()
    }

    /** A save that is due. */
    fun look() { if (onItsWay == null || isOff) value = read() }
}
