package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HttpsFirst
import com.plainbrowser.core.browsercore.bridgeReplyTimeout
import com.plainbrowser.core.browsercore.httpsTryWait

/**
 * An address that was `http:` is asked for over https first, and as it was if that fails (docs/plan/02, WE-017). WebKit does it by itself. The list of the tab gets one
 * entry of it: a try that was silent or had a wrong certificate leaves none, and in the place of the engine's own error page comes the page (seen on WebView 149).
 * The engine may tell of a start only after the first redirects, and then with the address they lead to. Main thread.
 *
 * @param N a navigation of the engine
 * @param secure the address over https, or null when it is not to be tried
 */
class HttpsTry<N : Any>(private val secure: (String) -> String?, private val later: Later, private val page: Page) {
    interface Page {
        /** Ends the try that says nothing. The engine tells its end as of any other. */
        fun stopLoading()

        /** The [address] as it was asked for, now. @param isByApp it was the app that asked, and no page */
        fun fallBack(address: String, way: Way, isByApp: Boolean)

        /** The page that was to go on itself does not: what is there stays, and nothing loads. */
        fun nothingCame()
    }

    /** How the page comes that https did not bring. */
    enum class Way {
        /** The app asked for it, and nothing has come: it asks again. */
        Load,

        /** The page that is there asked, and is there still: it goes on itself. */
        Link,

        /** The engine's error page stands in the list. */
        InPlace,
    }

    private class Try<N>(val asked: String, val secure: String, val isByApp: Boolean) {
        var navigation: N? = null
        var hasFailed = false
    }

    private var open: Try<N>? = null
    private var wait: Later.Cancel? = null

    /** How many servers want to know who asks. */
    private var questions = 0

    /** A link that has been tried, on its way back through [link]. */
    private var tried: String? = null
    private var isInPlace = false

    /** Where servers sent a link on, or the page that comes in the place of the error page, before its start was told. */
    private val sentOn = hashSetOf<String>()

    /** The page there was told to go on, and has not begun. */
    private val isAwaited get() = open == null && wait != null

    /** The engine's error page stands there for a moment, until the page comes in its place. */
    val isReplacing get() = isInPlace && tried != null

    /** The app asks for [address]. @return what to load */
    fun load(address: String): String {
        over()
        val other = secure(address) ?: return address
        open = Try(address, other, isByApp = true)
        return other
    }

    /** The page goes to [address] because it was told to, or comes back to it: still the link of before. */
    fun isOn(address: String) = open?.let { !it.isByApp && isSame(it.secure, address) } == true || tried?.let { isSame(it, address) } == true || address in sentOn

    /** The page [from] leads to [address]. @return what it has to go to in its place, or null: it goes there */
    fun link(address: String, from: String?): String? {
        // It comes as it is. What was tried stays known until a page is there: the engine may ask before it says that the way has begun, or after.
        if (isOn(address)) return null
        over()
        if (HttpsFirst.isKnownWithout(from, address)) return null
        val other = secure(address) ?: return null
        open = Try(address, other, isByApp = false)
        return other
    }

    /** @return it brings the page in the place of the engine's error page: the app wants it, though the page there went on itself */
    fun started(navigation: N, address: String, isByApp: Boolean): Boolean {
        val open = open ?: run {
            goesOn()
            // Another one that sets out takes nothing from it.
            if (tried == null && address in sentOn) sentOn.clear()
            return isInPlace && tried?.let { isSame(it, address) || address in sentOn } == true
        }
        when {
            open.navigation != null -> over()
            open.isByApp == isByApp && (isByApp || isSame(open.secure, address)) -> begin(open, navigation)
        }
        return false
    }

    private fun begin(open: Try<N>, navigation: N) {
        open.navigation = navigation
        waitFor(open)
    }

    private fun waitFor(open: Try<N>) {
        wait?.cancel()
        wait = if (questions > 0) null else later.after(FixedChoices.httpsTryWait) {
            open.hasFailed = true
            page.stopLoading()
        }
    }

    /**
     * A server wants to know who asks, or has heard it. It may be that of the try or that of a picture: the engine does not say. So it is no answer to the try, whose
     * time only stands still, or the page would come in the clear while somebody types a password.
     */
    fun asksThePerson(isOpen: Boolean) {
        questions += if (isOpen) 1 else -1
        open?.takeIf { it.navigation != null && !it.hasFailed }?.let(::waitFor)
    }

    /** No connection for the page at [address], or a wrong certificate. */
    fun failed(address: String) { open?.takeIf { it.navigation != null && isSame(it.secure, address) }?.hasFailed = true }

    /**
     * A server has answered: it sends the view on to [address].
     *
     * @param isSameLoad the load that the last link or the app began, whether its start was told or not. The page may have another on its way
     */
    fun answered(address: String, isSameLoad: Boolean) {
        val open = open
        if (open == null) {
            if ((tried != null || sentOn.isNotEmpty()) && isSameLoad) sentOn += address
        } else if (isSameLoad || open.navigation != null) {
            over()
            if (!open.isByApp && open.navigation == null) sentOn += address
        }
    }

    /** @return the page comes by another way now, and nothing is to be told of this end */
    fun ended(navigation: N, didCommit: Boolean): Boolean {
        val open = open?.takeIf { it.navigation === navigation }
        if (open == null) {
            // Another page is there: nobody is on the way back any more.
            if (didCommit) {
                tried = null
                sentOn.clear()
            }
            return false
        }
        over()
        if (!open.hasFailed) return false
        val way = if (didCommit) Way.InPlace else if (open.isByApp) Way.Load else Way.Link
        isInPlace = way == Way.InPlace
        if (way != Way.Load) {
            tried = open.asked
            // A page that hangs says nothing.
            wait = later.after(FixedChoices.bridgeReplyTimeout, ::cannotGo)
        }
        page.fallBack(open.asked, way, open.isByApp)
        return true
    }

    /** The page has nobody who could go on, or did not listen. */
    fun cannotGo() {
        if (!isAwaited) return
        over()
        page.nothingCame()
    }

    private fun goesOn() {
        wait?.cancel()
        wait = null
    }

    /** Something else is wanted, or the view ends. */
    fun over() {
        open = null
        tried = null
        sentOn.clear()
        wait?.cancel()
        wait = null
    }

    /** The engine writes the "/" after a host, and the host in small letters. */
    private fun isSame(one: String, other: String) = one.trimEnd('/').equals(other.trimEnd('/'), ignoreCase = true)
}
