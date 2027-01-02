package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.HostDisplay

/**
 * Whether a view asks sites for their desktop page (docs/plan/02, WE-048). The engine has one agent for a view and not one for a load, and a change while something
 * loads makes it load the page there again in the place of that. So the mode is turned right before a load goes out, and back once nothing is on its way.
 * Main thread.
 *
 * @param P a page of the engine
 * @param wants whether the site of an address is to come as its desktop page. Null: it has no site, and comes as the view asks now
 * @param turn with whether the page that is there is left for a load
 */
class PageModes<P : Any>(private val wants: (address: String) -> Boolean?, private val turn: (isDesktop: Boolean, isLeft: Boolean) -> Unit) {
    /** How the view asks now. */
    var isDesktop = false
        private set

    /** How each page was asked for that lives, on the screen or in the engine's cache for Back: the page itself says the agent of now. */
    private val asked = HashMap<P, Boolean>()
    private var here: Boolean? = null

    /** The pages among them that a form brought: a load of theirs would send it again. */
    private val answers = HashSet<P>()
    private var page: P? = null

    /** Where the load on its way was to go at first. */
    private var aim: String? = null

    /** The hosts whose page was loaded again on its way. */
    private var cameAgain = emptySet<String?>()

    /** The page that is there came as a desktop page. Without one: the next would. */
    val showsDesktop get() = here ?: isDesktop

    /** How [address] is asked for, or was where it failed. */
    fun asksDesktop(address: String) = wants(address) ?: isDesktop

    fun fits(address: String) = asksDesktop(address) == isDesktop

    /** Plain is about to load [address], now. */
    fun before(address: String) {
        leads(address)
        wants(address)?.let { turnTo(it, isLeft = true) }
    }

    /** As [before], for the page that is there. @param sendsForm the answer to a form comes anew too. Else it stays, and so does its mode */
    fun reloads(address: String, sendsForm: Boolean) = if (page in answers && !sendsForm) leads(address) else before(address)

    /** The page leads to [address], in the mode that is on. */
    fun leads(address: String) {
        aim = address
        cameAgain = emptySet()
    }

    /** As the page that opens this view. */
    fun begins(isDesktop: Boolean) = turnTo(isDesktop, isLeft = false)

    /** As [before], for a page that [committed] in the wrong mode. @param way what that said */
    fun again(address: String, way: Set<String?>) {
        aim = address
        cameAgain = way + HostDisplay.host(address)
        wants(address)?.let { turnTo(it, isLeft = true) }
    }

    /**
     * A page is there. One that the desktop agent was sent to from another host of the same site stays as it came: the choice was made for that one, and a phone's agent
     * would be sent back there. And none is loaded again twice on one way: two sites may send each other what they do not want.
     *
     * @param mayComeAgain it is no error page
     * @param isForm a form brought it
     * @param isStep a step in the list brought it, and nobody was sent on
     * @return not null: it came by a way that asks nobody, as a redirect or the page's own step back, and has to be loaded in the other mode ([again])
     */
    fun committed(address: String, page: P?, mayComeAgain: Boolean, isForm: Boolean = false, isStep: Boolean = false): Set<String?>? {
        val how = if (page == null) isDesktop else asked.getOrPut(page) { isDesktop }
        here = how
        this.page = page
        if (isForm && page != null) answers += page
        val (from, way) = aim.takeIf { !isStep } to cameAgain
        aim = null
        cameAgain = emptySet()
        val isWrong = mayComeAgain && !isForm && page !in answers && HostDisplay.host(address) !in way && wants(address)?.let { it != how } == true
        return way.takeIf { isWrong && !(how && from != null && wants(from) == true && isOneSite(from, address)) }
    }

    /** It will not come back. */
    fun gone(page: P) {
        asked -= page
        answers -= page
    }

    /** Nothing is on its way: what the page there asks for goes out as the page itself did, also after a load to another site that came to nothing. */
    fun rests() {
        aim = null
        cameAgain = emptySet()
        here?.let { turnTo(it, isLeft = false) }
    }

    private fun isOneSite(one: String, other: String): Boolean {
        val (a, b) = listOf(one, other).map { HostDisplay.parts(HostDisplay.host(it) ?: return false) }
        return a.isRegistrable && a.site == b.site
    }

    private fun turnTo(isDesktop: Boolean, isLeft: Boolean) {
        if (this.isDesktop == isDesktop) return
        this.isDesktop = isDesktop
        turn(isDesktop, isLeft)
    }
}
