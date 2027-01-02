package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.earlyLoadWait
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration

/**
 * Which page a view's loads belong to, and which addresses of the navigation on its way were asked of the [PageRules]. For an engine that tells the two apart in no
 * call. Any thread.
 */
class PageLineage(private val limit: Duration = FixedChoices.earlyLoadWait) {
    /** Runs after each change of [coming]: on the thread that made it, and without the lock. */
    @Volatile var moved: () -> Unit = {}

    private var onScreen = PageOrigin.unknown
    private var onItsWay: PageOrigin? = null

    /** The engine told of the one on its way, and so it tells of its redirects. Of a form's it does not: the page that comes may be of any site. */
    private var isTold = true
    private val asked = HashSet<String>()

    /** What the one on its way was told to begin with, until its first request. */
    private var awaited: String? = null

    /** Called off before their first request, which may come all the same: the engine's threads are on their way. Until when it is still theirs. */
    private val late = HashMap<String, Long>()

    /** Counts navigations, for the word of the engine's thread about one that is over by then. */
    private var number = 0

    /** Open until the navigation on its way is over, however it ends. */
    private var end = CountDownLatch(1)

    /** When all loads that wait for the one on its way give up. The engine has few threads for them: each with a time of its own would hold up the others, one after another. */
    private var waitsUntil: Long? = null

    /** The [end] of the one that brought the page on screen. Null for an error page and for the empty answer to what was refused. */
    private var broughtBy: CountDownLatch? = null
    private var isOver = false

    /** What the first request of the one on its way was refused with. The empty answer becomes a page, and only then it is over. */
    private var refused: String? = null

    /** A navigation begins with [address]. The one before it is over. @param isAsked the rules have answered, or do now */
    fun began(address: String, isAsked: Boolean = true) {
        synchronized(this) { begin(address, isAsked) }
        moved()
    }

    private fun begin(address: String, isAsked: Boolean = true) {
        end()
        late -= address
        isTold = true
        leads(address, isAsked)
        awaited = address.takeIf { isAsked }
    }

    /** The list or a reload goes to [address], of which only its request tells: that is no late one, and none that a late one has asked for already. */
    @Synchronized fun moves(address: String) {
        late -= address
        asked -= address
    }

    /** A redirect goes to [address]. */
    fun hop(address: String, isAsked: Boolean = true) {
        synchronized(this) { leads(address, isAsked) }
        moved()
    }

    private fun leads(address: String, isAsked: Boolean) {
        if (isOver) return
        onItsWay = PageOrigin.of(address)
        if (isAsked) asked += address
    }

    /**
     * The first request of a navigation, for a view that hears of it in no other way. It is a new one, also to the address of the one before. True: the rules stop it, and
     * it gets an empty answer.
     */
    fun opens(address: String, stops: (String) -> Boolean): Boolean {
        val navigation = synchronized(this) {
            begin(address)
            number
        }
        moved()
        if (!stops(address)) return false
        val _ = refused(address, navigation)
        return true
    }

    /** The request for a page goes out. A number: nobody told of it, as of a posted form, so this navigation begins here and [address] is to be asked now. */
    fun requested(address: String, isForm: Boolean = false): Int? {
        val navigation = synchronized(this) {
            if (address == awaited) awaited = null
            if (address in asked) return null
            // Of a form nobody tells, so it is never that one.
            if (!isForm && late.remove(address)?.let { it > System.nanoTime() } == true) return null
            begin(address)
            awaited = null
            isTold = false
            number
        }
        moved()
        return navigation
    }

    /** The answer about [requested]. It may have taken a while, and then it says nothing of the navigation that came since: false. */
    @Synchronized fun refused(address: String, navigation: Int): Boolean {
        if (navigation != number) return false
        refused = address
        return true
    }

    /** The navigation on its way was refused [address]: another request of it gets the same answer. */
    @Synchronized fun isRefused(address: String) = refused == address

    /** [New]: no callback showed this address, so it is to be asked now. */
    enum class Arrival { Known, New, Refused }

    /** The page at [address] is there. @param isPage it is no error page */
    fun committed(address: String, isPage: Boolean = true): Arrival = synchronized(this) {
        val arrival = when (address) {
            refused -> Arrival.Refused
            !in asked -> Arrival.New
            else -> Arrival.Known
        }
        broughtBy = end.takeIf { isPage && arrival != Arrival.Refused }
        end()
        late.clear()
        onScreen = PageOrigin.of(address)
        arrival
    }.also { moved() }

    /** Refused, failed, stopped, or another took its place. */
    fun ended() {
        synchronized(this) { end() }
        moved()
    }

    /** The view is over: no page comes any more, whatever its last requests say, and no load waits for one. */
    fun close() {
        synchronized(this) {
            isOver = true
            end()
        }
        moved()
    }

    private fun end() {
        awaited?.let { late[it] = System.nanoTime() + limit.inWholeNanoseconds }
        awaited = null
        number++
        end.countDown()
        end = CountDownLatch(1)
        waitsUntil = null
        refused = null
        onItsWay = null
        asked.clear()
    }

    /** What is known in one moment. All that is said of a load comes from one: a page that comes meanwhile changes nothing of whose it is. */
    private class Look(private val onScreen: PageOrigin, val onItsWay: PageOrigin?, private val isTold: Boolean, private val number: Int, val end: CountDownLatch, headers: Map<String, String>) {
        val names by lazy(LazyThreadSafetyMode.NONE) { names(headers) }

        fun source(): PageOrigin {
            val next = onItsWay ?: return onScreen
            listOf(next, onScreen).firstOrNull { it.host != null && it.address in names }?.let { return it }
            return if (names.isEmpty() && isTold && next.address == onScreen.address) onScreen else PageOrigin.unknown
        }

        fun owner(): Loader? {
            val next = onItsWay
            return when {
                next == null -> Loader(onScreen, null).takeIf { names.isEmpty() || onScreen.address in names }
                next.address in names || isTold && names.isEmpty() && next.address == onScreen.address -> Loader(next, number)
                onScreen.address in names -> Loader(onScreen, null)
                else -> null
            }?.takeIf { it.origin.host != null }
        }
    }

    @Synchronized private fun look(headers: Map<String, String>) = Look(onScreen, onItsWay, isTold, number, end, headers)

    /**
     * The page on screen, while no other is on its way: also for what a frame of another site loads in it. WebView tells of a commit a moment after the page has begun to
     * load things, so until then a load has to name one of the two pages. Else it is nobody's: it may be of the next one, and must not have what is allowed on the page before.
     * One that names nobody is theirs where both are of one site, and sure to be.
     */
    fun sourceOf(headers: Map<String, String>): PageOrigin = look(headers).source()

    /**
     * Whether a load is stopped: [stops] says it for a page. One that names nobody, and that only an exception for the page on its way would let through, waits a moment for
     * that page. Never on the main thread, which says that the page is there.
     *
     * @param counts hears of a load that stays stopped, with the page that it was of ([pageOf]) when it was asked for
     */
    fun stops(headers: Map<String, String>, hasException: (PageOrigin) -> Boolean, counts: (Loader) -> Unit = {}, stops: (PageOrigin) -> Boolean): Boolean {
        val look = look(headers)
        if (!stops(look.source()) || isOfTheNextPage(look, hasException, stops)) return false
        look.owner()?.let(counts)
        return true
    }

    private fun isOfTheNextPage(look: Look, hasException: (PageOrigin) -> Boolean, stops: (PageOrigin) -> Boolean): Boolean {
        val next = look.onItsWay ?: return false
        if (look.names.isNotEmpty() || !hasException(next) || stops(next)) return false
        try {
            val _ = look.end.await(timeLeft(look.end), TimeUnit.NANOSECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return false
        }
        return synchronized(this) { broughtBy === look.end && onScreen.address == next.address }
    }

    /** Begins with the first that waits. */
    @Synchronized private fun timeLeft(of: CountDownLatch): Long {
        if (of !== end) return 0
        val now = System.nanoTime()
        return (waitsUntil ?: (now + limit.inWholeNanoseconds).also { waitsUntil = it }) - now
    }

    /** @param navigation the one that brings the page. Null: it is there */
    class Loader(val origin: PageOrigin, val navigation: Int?) {
        /** A redirect keeps the navigation and changes the page. */
        fun isSame(other: Loader?) = other != null && navigation == other.navigation && origin.address == other.origin.address
    }

    /** The page on its way, and null without one. */
    val coming: Loader? @Synchronized get() = onItsWay?.let { Loader(it, number) }

    /**
     * The page whose own document wants something. Null for a frame of another site, which names itself, and while nobody can tell. A frame of the same site passes for the
     * page, and so does one that names nobody. Of two pages of one site it is the next one: that may come to nothing, and then it was the one that is there.
     */
    fun pageOf(headers: Map<String, String>): Loader? = look(headers).owner()

    private companion object {
        fun names(headers: Map<String, String>) = headers.filterKeys { it.equals("Referer", ignoreCase = true) || it.equals("Origin", ignoreCase = true) }.values.mapTo(HashSet()) { PageOrigin.of(it).address }
    }
}
