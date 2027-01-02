package com.plainbrowser.engine.web

/**
 * What the file of a tab is to it, and whose step its next page is. Every step between the states is here, and nobody else decides what may load or be written.
 *
 * ```
 * Waiting --2 s--> Late
 *    |              |
 *    +------+-------+--- it did not open ---> Unreadable --- the person goes on ---> Here
 *           |                                     |
 *           +--- read, or there is none ---> Here <--- read after all
 * ```
 *
 * Who goes on while it is Waiting or Late has gone on: then a file that does not open is Here at once. Main thread.
 */
class TabFile internal constructor(isAwaited: Boolean) {
    enum class State {
        /** It is being read: nothing loads. */
        Waiting,

        /** It is still being read, and the tab waits no longer: its page may come by the address. */
        Late,

        /** Something is there, and it does not open. What stands in for it takes its place only once the person goes on. */
        Unreadable,

        /** Read, or there was none: what the tab has is what counts. */
        Here,
    }

    var state = if (isAwaited) State.Waiting else State.Here
        private set
    internal val mayLoad get() = state != State.Waiting

    /** Otherwise nothing of the tab may take the place of its file. */
    val mayWrite get() = state == State.Here

    /** The tab has what its file has not, and nobody knows yet what that says. */
    val isOwed get() = hasPage && (state == State.Waiting || state == State.Late)

    internal fun waitsNoLonger() { if (state == State.Waiting) state = State.Late }
    internal fun isRead() { state = State.Here }
    internal fun cannotBeRead() { if (state != State.Here) state = if (hasGoneOn) State.Here else State.Unreadable }

    // The first page

    /** It is there. */
    internal var hasPage = false
        private set

    /** The first page came by this address alone, and stands for the one that the file has there. Null: the person asked for it, or there is none. */
    internal var standIn: String? = null
        private set

    // The steps. Each has one record, from the wish on: it goes from hand to hand below, belongs to one navigation at a time, and ends with that, once. Nothing is concluded
    // later from an address, or from what happened last.

    private var hasGoneOn = false

    /** What Plain has asked for, until the engine begins with it. */
    private var asked: PageStep? = null

    /** A view was told of it. Until then it waits for one, and outlives the one that is there. */
    private var isTold = false

    /** Those that the engine has begun and not ended, the last one last. */
    private val steps = LinkedHashMap<Any?, PageStep>()

    /** A tapped link leads on, and the engine has not begun with it. */
    private var linked: PageStep? = null

    /** It goes on in another way, and the engine has not begun with that. */
    private var onward: PageStep? = null

    /** Plain sends the engine to this entry of its own. */
    private var moved: TabHistory.Mark? = null

    /** And that is the page which is there, once more. */
    private var isReloaded = false

    /** What the tab shows a failure of, and the number of that. Null: of a page that is there. */
    internal var failed: PageStep? = null
        private set
    private var failure: Int? = null
    private var hasFailed: PageStep? = null

    /** What the tab stands on while it has had no page: what it was made with, or was to have as its view went. */
    internal var standing: PageStep? = null

    /** The last one that Plain wants and that is not there yet. */
    internal val coming get() = asked ?: onward?.takeIf(::isWanted) ?: steps.values.lastOrNull(::isWanted)

    /** What Plain has asked for by its address, and what of that the tab shows a failure of. */
    internal val wanted get() = (coming ?: failed)?.takeIf { it.way == PageStep.Way.Load && it.address != null }

    /** Where it leads Back and Forward count from. A page that is loaded again since is where the tab is. */
    internal val ahead get() = when {
        asked != null -> asked
        isReloaded -> null
        else -> onward?.takeIf(::isWanted) ?: steps.values.lastOrNull { isWanted(it) || it.way == PageStep.Way.Reload && !it.isStopped }?.takeIf(::isWanted)
    }
    private fun isWanted(step: PageStep) = step.way == PageStep.Way.Load && !step.isStopped

    /** Another page is to take the place of the one that is there. */
    internal val isLeaving get() = isReloaded || asked != null && isTold || onward != null || steps.values.any { !it.isStopped }

    /** So many are in somebody's hand. */
    val underWay get() = steps.size + (if (onward != null) 1 else 0) + if (asked != null && isTold) 1 else 0

    internal fun asks(step: PageStep) {
        asked = step
        isTold = false
        isReloaded = false
    }

    /** The view is told. */
    internal fun loads(step: PageStep) {
        asks(step)
        isTold = true
    }

    /** The engine is told to go to [entry] of its own list, or to load that one again, which is there. What it was told before and has not begun with is off. */
    internal fun moves(entry: TabHistory.Mark?, isReload: Boolean = false) {
        asked = null
        moved = entry
        isReloaded = isReload
    }

    /** As [EngineViewEvents.followsLink]. */
    internal fun linked(navigation: Any?) {
        val step = steps[navigation] ?: PageStep(PageStep.Way.Link).also { linked = it }
        step.isPersons = true
    }

    /** As [EngineViewEvents.triesLink]. */
    internal fun triesLink(navigation: Any?) {
        onward = steps.remove(navigation) ?: linked ?: PageStep(PageStep.Way.Link)
        linked = null
    }

    /** As [EngineViewEvents.goesOn]. */
    internal fun goesOn(navigation: Any?) { onward = steps.remove(navigation) }

    /** As [EngineViewEvents.begins], of another place in the page that is there, and not by that page. */
    internal fun beginsInside(navigation: Any?, isStep: Boolean) {
        if (isStep) moved = null else asked.takeIf { isTold }?.let {
            steps[navigation] = it
            asked = null
        }
    }

    /** As [EngineViewEvents.begins], of another page than the one that is there, which is at [here]. */
    internal fun begins(navigation: Any?, isByPage: Boolean, isReload: Boolean, isStep: Boolean, isAgain: Boolean, isTapped: Boolean, here: String?) {
        val isAsked = !isAgain && !isReload && !isStep && !isByPage
        val step = when {
            isAgain -> onward ?: linked ?: PageStep(PageStep.Way.Link)
            isReload -> PageStep(PageStep.Way.Reload, entry = moved, address = moved?.address ?: here)
            isStep -> PageStep(PageStep.Way.Move, isPersons = !isByPage, entry = moved.takeUnless { isByPage })
            isByPage -> linked ?: PageStep(PageStep.Way.Link, isPersons = isTapped)
            else -> asked.takeIf { isTold } ?: onward ?: PageStep(PageStep.Way.Load)
        }
        if (isAsked && isTold) asked = null
        if (!isByPage) {
            moved = null
            isReloaded = false
        }
        if (!isByPage || step === onward) onward = null
        linked = null
        steps[navigation] = step
    }

    /** That of a page which comes: null names what was to go on, and the engine's error page stays in its place. */
    internal fun stepOf(navigation: Any?) = if (navigation == null) onward else steps[navigation]

    /** The page of [navigation] is there. @param isAnother not the same one loaded again */
    internal fun came(navigation: Any?, isAnother: Boolean) {
        val step = stepOf(navigation)
        steps -= navigation
        // Another page is there: no page goes on by itself any more. What Plain asks for again still comes.
        if (navigation == null || onward?.way != PageStep.Way.Load) onward = null
        if (!hasPage) standIn = (step ?: coming)?.run { entry?.address.takeUnless { isPersons } }
        hasPage = true
        if (step == null || !step.isPersons || !isAnother) return
        hasGoneOn = true
        if (state == State.Unreadable) state = State.Here
    }

    /** As [EngineViewEvents.failed]. */
    internal fun fails(navigation: Any?) { hasFailed = steps[navigation] }

    /** As [EngineViewEvents.refused], before a page is there. */
    internal fun refused(by: Any?) {
        hasFailed = when (by) {
            EngineViewEvents.ASKED -> asked?.takeIf { isTold }?.also { asked = null } ?: onward
            EngineViewEvents.LINK -> linked
            else -> steps[by]
        } ?: PageStep(PageStep.Way.Link)
        linked = null
        onward = null
    }

    /** The tab shows the failure with this [number] now, or none. Its record comes and goes with it. */
    internal fun shows(number: Int?) {
        if (number != failure) failed = hasFailed.takeIf { number != null }
        failure = number
        hasFailed = null
    }

    /** The list is known now, or its first page is there: each that had only an address leads to an entry from here on, or to a new page. */
    internal fun knows(entryOf: (String) -> TabHistory.Mark?) {
        for (step in steps.values + listOfNotNull(asked, linked, onward, failed, hasFailed, standing)) step.entry?.let { if (it.of == null) step.entry = entryOf(it.address) }
    }

    /** It has led to no page, or to another place in the one that is there. Null: what was to go on does not. */
    internal fun ends(navigation: Any?) {
        if (navigation != null) return steps.minusAssign(navigation)
        onward = null
        linked = null
    }

    /** Nothing of it is wanted any more. What the engine has begun may still come. */
    internal fun stopped() {
        asked = null
        linked = null
        onward = null
        isReloaded = false
        steps.values.forEach { it.isStopped = true }
    }

    /** All that was in its hands ends with it. @param hasList else the next one brings what was to come in this one */
    internal fun viewIsGone(hasList: Boolean) {
        val left = if (hasList) null else coming ?: failed
        if (isTold || asked == null) asked = left?.takeIf { it.isPersons }
        if (left?.isPersons == false) standing = left
        isTold = false
        linked = null
        onward = null
        moved = null
        isReloaded = false
        steps.clear()
        shows(null)
    }
}

/**
 * A step of a tab to a page. What it is stays with it from the wish on: a try over https, its way back, a server that sends it on, a failure and a repeat change nothing.
 *
 * @property isPersons the person goes on to that page
 * @property entry it leads to this page of the list, and not to a new one
 * @property address what Plain asked for, or where the page is that is loaded again
 */
internal class PageStep(val way: Way, var isPersons: Boolean = false, var entry: TabHistory.Mark? = null, val address: String? = null) {
    /** The person wants it no more. */
    var isStopped = false

    enum class Way {
        /** Plain asked for an address. */
        Load,

        /** The page leads on. */
        Link,
        Reload,

        /** Back or Forward in the engine's list. */
        Move,
    }
}
