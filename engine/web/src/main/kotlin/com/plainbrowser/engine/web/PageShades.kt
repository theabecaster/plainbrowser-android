package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.DarkPagesPage
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.SiteKey
import com.plainbrowser.engine.web.scripts.AppearanceScript
import com.plainbrowser.engine.web.scripts.FrameDocument

/**
 * What page appearance does on the page that is there.
 *
 * @property toward Dark or Light: what [page] speaks of
 * @property document names the document that said so. Null while none has
 */
data class PageShade(val page: DarkPagesPage = DarkPagesPage.None, val toward: PageAppearance = PageAppearance.Dark, val document: String? = null)

/**
 * Page appearance in one view: which colours its pages are asked for, which document gets the script when, and what it says of itself. A page whose site has a choice has the
 * script from its start ([AppearanceScript.Chosen.origins]); any other one gets it once it is loaded and at rest, only to say whether it could be converted. Main thread.
 */
class PageShades(private val later: Later, private val page: Page) {
    interface Page {
        /** The newest, with the person's choices for this kind of tab. */
        val script: AppearanceScript.Chosen
        /** The page's own document, while it is there. */
        val main: FrameDocument?
        /** All that are there, the page's own too. */
        val documents: Collection<FrameDocument>
        /** A finger is on it, or it scrolled a moment ago. */
        val isMoving: Boolean
        /** What the page's own design is asked for: dark, light, or with Off Plain's colours. */
        fun colours(pick: PageAppearance)
        fun run(script: String, on: FrameDocument)
        /** @param then hears whether its value is true */
        fun ask(script: String, of: FrameDocument, then: (Boolean) -> Unit)
        /** Runs the body of a function. @param then hears whether it gave a value, in time */
        fun call(body: String, on: FrameDocument, then: (Boolean) -> Unit)
    }

    /** What the script calls the state of its document. */
    enum class State(val page: DarkPagesPage) {
        Inactive(DarkPagesPage.None), Native(DarkPagesPage.None), Converted(DarkPagesPage.Converted), Off(DarkPagesPage.Off), Available(DarkPagesPage.Available);

        companion object { fun of(word: String) = entries.firstOrNull { it.name.equals(word, ignoreCase = true) } }
    }

    /**
     * What a document said.
     *
     * @property mode the choice that it holds
     * @property ground what lies under a converted page, opaque
     */
    data class Word(val state: State, val mode: String, val isOwn: Boolean, val toward: PageAppearance, val document: String?, val ground: Int?)

    private val said = HashMap<FrameDocument, Word>()
    /** Those that have the script, and whether it came late: then the frames of before could not ask for it. */
    private val has = HashMap<FrameDocument, Boolean>()
    private var wait: Later.Cancel? = null
    private var isLoaded = false
    private var colouredFor: String? = null
    private var coloured = PageAppearance.Off

    val now: PageShade get() = page.main?.let(said::get)?.run { PageShade(state.page, toward, document) } ?: NONE

    /** That of a converted page. Null: the page's own. */
    val ground: Int? get() = page.main?.let(said::get)?.takeIf { it.state == State.Converted }?.run { ground ?: if (toward == PageAppearance.Light) LIGHT else DARK }

    /** The view is at a page of [host], or on its way there and nothing was in it yet. */
    fun isFor(host: String?) {
        colouredFor = host
        colour()
    }

    private fun colour() {
        val pick = pickOf(colouredFor)
        if (pick == coloured) return
        coloured = pick
        page.colours(pick)
    }

    private fun pickOf(host: String?) = SiteKey.site(host)?.let(page.script.choices::appearance) ?: PageAppearance.Off
    private fun isOwn(host: String?) = SiteKey.site(host)?.let(page.script.choices::hasOwnChoice) ?: false

    /** A document is there, also one that comes back from the cache as it was. */
    fun began(document: FrameDocument) {
        if (!document.isMainFrame) return
        wait?.cancel()
        wait = null
        val script = page.script
        if (pickOf(document.host) == PageAppearance.Off) return judge()
        if (!script.beginsWith(document.origin)) return send(document)
        // One that was kept since before the choice has not got it.
        if (document !in has) has[document] = false
        page.ask(AppearanceScript.IS_THERE, document) { if (!it && document === page.main) send(document) }
    }

    private fun send(document: FrameDocument) {
        has[document] = true
        page.run(page.script.late, document)
    }

    /** Told often, before and after the document says that it is there. */
    fun loads(isLoading: Boolean) {
        isLoaded = !isLoading
        judge()
    }

    /** Once for a document, when it is loaded and nobody moves it. The script waits a moment of its own, and looks in short pieces. */
    private fun judge() {
        val document = page.main ?: return
        if (!isLoaded || wait != null || document in said || document in has || document.host == null) return
        if (!page.isMoving) return send(document)
        wait = later.after(FixedChoices.darkPagesCheckDelay) {
            wait = null
            judge()
        }
    }

    /** A frame of the page's own origin wants to follow it. */
    fun frameAsks(document: FrameDocument) { if (isOfPage(document)) page.run(page.script.late, document) }

    /** Two origins without a name are not the same. */
    private fun isOfPage(frame: FrameDocument) = !frame.isMainFrame && frame.host != null && frame.origin == page.main?.origin

    /** @return whether it says something new */
    @IgnorableReturnValue
    fun told(document: FrameDocument, word: Word): Boolean {
        if (document !== page.main) return false
        val before = said.put(document, word)
        // Kept from before a change, or loaded while that was on its way.
        if (word.mode != pickOf(document.host).name.lowercase() || word.isOwn != isOwn(document.host)) page.run(choice(document), document)
        if (word.state == State.Converted && before?.state != State.Converted && has[document] == true) {
            for (frame in page.documents.toList()) if (isOfPage(frame)) page.run(page.script.late, frame)
        }
        return word != before
    }

    private fun choice(document: FrameDocument) = AppearanceScript.quietChoice(pickOf(document.host), isOwn(document.host))

    /** The page has another address, and is the same document. One that is darkened stays so; a lightened one may show a film now, which stays as it was made. */
    fun moved() {
        val document = page.main ?: return
        val word = said[document] ?: return
        if (word.state == State.Converted && word.toward != PageAppearance.Light || word.state == State.Inactive && !isLoaded) return
        page.run(AppearanceScript.RECHECK, document)
    }

    /**
     * The person chose something, here or elsewhere.
     *
     * @param drawn for a page that is seen: once it shows the choice. False: nobody can tell. Null: nobody sees it
     */
    fun chosen(drawn: ((Boolean) -> Unit)?) {
        colour()
        val document = page.main
        val isThere = document != null && (document in said || document in has)
        if (document == null || !isThere && pickOf(document.host) == PageAppearance.Off) {
            drawn?.invoke(true)
            return
        }
        if (!isThere) send(document)
        if (drawn == null) page.run(choice(document), document)
        else page.call(AppearanceScript.choice(pickOf(document.host), isOwn(document.host)), document) { drawn(it && document === page.main) }
    }

    fun ended(document: FrameDocument) {
        said -= document
        has -= document
    }

    fun close() { wait?.cancel() }

    private companion object {
        val NONE = PageShade()
        /** White as Dark turns it, and black as Light does. */
        const val DARK = 0xFF181818.toInt()
        const val LIGHT = 0xFFF0F0F0.toInt()
        val FrameDocument.host get() = PageOrigin.of(origin).host
    }
}
