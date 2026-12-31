package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FileAsk
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.SitePermission

/**
 * A page's own question, or a server's, with an answer of type [A]. What a page writes in it is a stranger's text. The shell has the words around it and shows one at a
 * time.
 *
 * @param unasked the answer when nobody is asked, or nobody answers any more
 */
sealed class PageQuestion<A>(val word: PageWord, val unasked: A) {
    /** `alert()`. @param site as [siteOf] says it */
    class Says(val site: String?, val text: String) : PageQuestion<Unit>(PageWord.Says, Unit)

    /** `confirm()` */
    class Confirms(val site: String?, val text: String) : PageQuestion<Boolean>(PageWord.Confirms, false)

    /** `prompt()`: a text, empty too, or null for Cancel. */
    class WantsText(val site: String?, val text: String, val given: String) : PageQuestion<String?>(PageWord.WantsText, null)

    /**
     * A server wants a name and a password. Null: its own page for that shows (401).
     *
     * @param isInClear anybody on the way could read the password
     * @param hasFailed the last answer was wrong
     */
    class SignIn(val host: String, val isInClear: Boolean, val hasFailed: Boolean) : PageQuestion<Credentials?>(PageWord.SignIn, null)

    /**
     * "Allow https://a.com to use your camera?" Null is no answer of the person's: the page gets a no for this once, and nothing is remembered.
     *
     * @param permissions in the order in which the page named them
     */
    class Allows(val site: String, val permissions: List<SitePermission>) : PageQuestion<Boolean?>(PageWord.Allows, null)

    /** A file input: the person picks, takes a picture, or names a place to save to. Null: nothing. `FileInputRules.chooser` says what opens. */
    class Files(val ask: FileAsk) : PageQuestion<PickedFiles?>(PageWord.Files, null)

    /**
     * Whoever makes one takes only addresses that came with a grant to read in this very answer, and the camera's own. Plain can read files that
     * the other app cannot: named without a grant, such a one was not that app's to give.
     *
     * @param addresses as the other app gave them. The engine looks at each before the page gets it
     * @param camera the address that the camera wrote to, when Plain made one
     * @param forget deletes the camera's file. Called once, when the page that got it has gone or never got it
     */
    class PickedFiles(val addresses: List<String>, val camera: String? = null, val forget: () -> Unit = {})

    /** They stay in memory, and the engine keeps them until Plain ends. */
    class Credentials(val user: String, val password: String)

    companion object {
        /** The site of a frame at [address] as the iPhone names it: scheme, host and the port, which the engine leaves out where it is the usual one. Null for one that has none, as `data:`; the page around it speaks then. */
        fun siteOf(address: String): String? = PageOrigin.of(address).address.removeSuffix("/").ifEmpty { null }

        /**
         * Whether a password may go out unprotected. The engine does not say who asks, nor whether the way of asking hides the password; the iPhone knows both. So it is
         * protected only where nothing that could ask is in the clear: on a secure page every part is secure.
         *
         * @param onTheirWay every page that was asked for since [page] came ([LoadAddresses])
         */
        fun isInClear(onTheirWay: Collection<String>, page: String?): Boolean {
            val known = onTheirWay + listOfNotNull(page)
            return known.any { it.startsWith("http:", ignoreCase = true) } || known.none { it.startsWith("https:", ignoreCase = true) }
        }
    }
}
