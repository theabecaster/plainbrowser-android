package com.plainbrowser.engine.web

/**
 * Where a page view is and whether it loads, out of what the engine tells about navigations [N] and pages [P]. The word of an older one may come late.
 *
 * An address shows before its page is there only when the app asked for it. That of a link shows with its page: until then the old page is on the screen, and it must not
 * stand under another site's name.
 */
class PageLoads<N : Any, P : Any> {
    /** Those that have begun and not ended. */
    private val going = LinkedHashSet<N>()
    private var page: P? = null

    /** It is tried in another way, and the engine has not begun with that. */
    private var handedOn: N? = null
    private val settled = HashSet<N>()

    /** Those that a Stop ended and the engine has not. It may have the page of one in hand already: that one comes, and nobody says that it is whole. */
    private val stopped = HashSet<N>()

    /** Those that nothing waits for any more, and nobody has told the engine to end them. */
    private val passed = HashSet<N>()
    private var isRead = true

    /** Those that live, on the screen or asleep in the engine's cache for Back, and have everything on them. The engine says it once, not again when such a page comes back. */
    private val read = HashSet<P>()
    private var committed: String? = null

    /** The address that the app asked for, until its load has come to something. */
    private var wanted: String? = null

    /** Asked for, and the engine has not begun yet. */
    var isAwaited = false
        private set

    /** The navigation that [wanted] became. */
    private var own: N? = null

    /** It is the view of a window that a page opened, and nobody knows yet whether something comes into it. */
    private var isOpening = false

    val address get() = wanted ?: committed

    /** That of the page which is there, whatever is wanted next. */
    val addressOfPage get() = committed
    val isOnItsWay get() = wanted != null
    val isLoading get() = isOpening || isAwaited || going.isNotEmpty() || !isRead

    fun opens() { isOpening = true }

    /** The window is there. One that sets out for nowhere has the empty page, into which the page that opened it may write. */
    fun opened() {
        if (!isOpening) return
        isOpening = false
        committed = BLANK
    }

    fun asked(address: String) {
        isOpening = false
        wanted = address
        isAwaited = true
        own = null
    }

    /** Something else is wanted before the engine has begun with it. True: it was so, and the address of the page that is there shows again. */
    fun calledOff(): Boolean {
        if (!isAwaited) return false
        isAwaited = false
        wanted = null
        return true
    }

    /**
     * @param isByApp not by the page itself: only such a one is the load that was asked for
     * @param isInside it stays in the page that is there, and the end of it is [moved]
     * @return whether a load begins that nobody has announced with [asked]
     */
    fun started(navigation: N, isByApp: Boolean = true, isInside: Boolean = false): Boolean {
        val isAnnounced = isAwaited && isByApp
        if (isAwaited && isByApp) {
            isAwaited = false
            own = navigation
        } else if (!isAwaited && !isInside) {
            wanted = null
        }
        if (!isInside) {
            handedOn?.let(going::remove)
            handedOn = null
            going += navigation
            isOpening = false
        }
        return !isAnnounced && !isInside
    }

    /** It is the load of [asked]. */
    fun isAsked(navigation: N) = navigation === own

    fun committed(navigation: N, address: String, page: P?) {
        committed = address
        this.page = page
        if (page != null && navigation in stopped) read += page
        isRead = page == null || page in read
        ended(navigation)
    }

    /** It came to a page, or to nothing: a download, an answer without a page, another load in its place. What was asked for since stays. */
    fun ended(navigation: N) {
        going -= navigation
        stopped -= navigation
        passed -= navigation
        if (navigation === own) {
            own = null
            wanted = null
        }
    }

    /** It has ended, and goes on in another way: until that begins the view still loads. */
    fun goesOn(navigation: N) { handedOn = navigation }

    /** Whoever hears of the ends was told of this one's: the engine's error page stays, and [navigation] was to take its place. */
    fun settled(navigation: N) { settled += navigation }

    /** As the engine ends it, once. False: that was told before, by [settled]. */
    fun isNews(navigation: N) = !settled.remove(navigation)

    fun moved(navigation: N, address: String) {
        committed = address
        ended(navigation)
    }

    /** With everything on it. */
    fun read(page: P) {
        read += page
        if (page === this.page) isRead = true
    }

    /** It will not come back. */
    fun gone(page: P) { read -= page }

    /** The engine was told to end what it has begun. */
    fun engineStops() {
        stopped += going + passed
        passed.clear()
    }

    /** The engine ends all of it, and what the page that is there has by now is all it gets. */
    fun pageStops() {
        engineStops()
        page?.let(::read)
    }

    fun stopped() {
        isOpening = false
        wanted = null
        isAwaited = false
        own = null
        handedOn = null
        passed += going - stopped
        going.clear()
        page?.let(::read)
        isRead = true
    }

    private companion object {
        const val BLANK = "about:blank"
    }
}
