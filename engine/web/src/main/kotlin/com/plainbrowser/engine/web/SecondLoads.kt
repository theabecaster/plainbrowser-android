package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.historyStepWait

/**
 * The loads that Plain begins again in the place of one that the page began: over https first ([HttpsTry]), in the mode of its site ([PageModes]), or both. There is one
 * at a time, and whatever ends it does so here: the page goes there, cannot, refuses to or sets out for elsewhere, or Plain or the person wants something else. What the link
 * said of its page, and whose place it was to take, stays with the page under the address that it set out for (`goes` in `bridge.js`). Main thread.
 *
 * @param turn runs something in the next turn of the main thread, when the engine is done with what it tells now
 */
class SecondLoads(private val tries: HttpsTry<*>, private val modes: PageModes<*>, private val later: Later, private val turn: (() -> Unit) -> Unit, private val page: Page) {
    interface Page {
        /** The document that is there. */
        val there: Any?

        /**
         * The page is to go to [address], as it set out for [own].
         *
         * @param heard once
         * @return false: the page is an empty one, which nobody asks: it is replaced
         */
        fun tells(address: String, own: String, heard: (Heard) -> Unit): Boolean

        /** Nobody there goes to [address], and it is still wanted. @param isTried it goes out as it is, and not over https first @param begins right before it does */
        fun loads(address: String, isTried: Boolean, begins: () -> Unit)

        /** What [loads] was told has not gone out, and is not to. */
        fun takesBack()

        /** It was told to go and did not: what is there stays. */
        fun staysHere()
    }

    enum class Heard {
        Goes,

        /** The page refuses, or has set out for elsewhere. */
        Stays,

        /** Nobody is there who could, or nobody did in time. */
        Nobody,
    }

    private class Load(val address: String, val own: String, val cannot: (Load) -> Unit) {
        /** Who was told. */
        var by: Any? = null
        var isTold = false

        /** It stands in a page that nobody asks. */
        var isEmpty = false

        /** The view itself is to load it. */
        var isViews = false
    }
    private var load: Load? = null

    /** A script that was sent cannot be taken back, and a busy page runs it late. Another page that goes there does so on its own. */
    private val calledOff = ArrayList<Load>()

    /** The page that is there is to come once more. */
    private var again: Any? = null

    /** One is begun, and the engine has not asked for it. */
    val isOpen get() = load != null

    /** The page goes to [address], by no redirect. True: it was told to, and is not to any more. */
    fun isCalledOff(address: String): Boolean {
        calledOff.find { it.address == address && it.by === page.there }?.let { return calledOff.remove(it) }
        if (load?.run { isTold && this.address == address } == true) load = null else over()
        return false
    }

    /**
     * A link goes to [address]. True: not now, for it goes out again.
     *
     * @param from the page it leads from
     * @param mayTry somebody is there who could go over https first
     * @param mayTurn it can be asked for again in the other mode
     * @param begins before that, with true where it goes over https first
     */
    fun takes(address: String, from: String?, mayTry: Boolean, mayTurn: Boolean, begins: (isSecure: Boolean) -> Unit): Boolean {
        val secure = if (mayTry) tries.link(address, from) else null
        when {
            secure != null -> {
                begins(true)
                goes(secure, address) { loads(it, address, isTried = false) }
            }
            mayTurn && !modes.fits(address) -> {
                begins(false)
                goes(address, address) { loads(it, address, isTried = true) }
            }
            else -> {
                modes.leads(address)
                return false
            }
        }
        return true
    }

    /** Over https nothing came, and the page that is there goes to [address] after all. */
    fun goesOn(address: String) = goes(address, address) { tries.cannotGo() }

    private fun loads(mine: Load, address: String, isTried: Boolean) {
        mine.isTold = false
        mine.isViews = true
        load = mine
        page.loads(address, isTried) { if (load === mine) load = null }
    }

    private fun goes(address: String, own: String, cannot: (Load) -> Unit) {
        over()
        val mine = Load(address, own, cannot)
        load = mine
        if (modes.fits(address)) return tells(mine)
        turn {
            if (load !== mine) return@turn
            modes.before(address)
            tells(mine)
        }
    }

    private fun tells(mine: Load) {
        mine.isTold = true
        mine.by = page.there
        mine.isEmpty = !page.tells(mine.address, mine.own) { heard ->
            if (heard == Heard.Nobody) ended(mine) { mine.cannot(mine) } else {
                // Nothing of it comes late, so the next link there is another one.
                if (heard == Heard.Stays) {
                    mine.isTold = false
                    calledOff -= mine
                }
                // The page may refuse at the last moment, and then nothing tells of it.
                val _ = later.after(FixedChoices.historyStepWait) { ended(mine) { if (!mine.isEmpty) staysHere() } }
            }
        }
    }

    private fun staysHere() {
        tries.cannotGo()
        tries.over()
        page.staysHere()
    }

    private fun ended(mine: Load, act: () -> Unit) {
        calledOff -= mine
        if (load !== mine) return
        load = null
        act()
    }

    /** A page came in the wrong mode. [go] loads it anew, unless something else has begun by then. */
    fun comesAgain(go: () -> Unit) {
        val mine = Any()
        again = mine
        turn {
            if (again !== mine) return@turn
            again = null
            go()
        }
    }

    /** The page has begun to go to [address], perhaps with a form, which no link tells of. @param isStep by a reload or a step in its list, and so it is no link's way */
    fun started(address: String, isStep: Boolean) { if (isStep || load?.run { address == this.address || address == own } != true) over() }

    /** Something else is wanted, or nothing any more. */
    fun over() {
        val last = load
        load = null
        if (last?.isTold == true) calledOff += last
        if (last?.isViews == true) page.takesBack()
        again = null
    }
}
