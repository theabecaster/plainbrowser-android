package com.plainbrowser.engine.web.scripts

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.documentsPerView
import com.plainbrowser.core.browsercore.popupsCountedPerPage
import java.util.EnumMap

/**
 * The documents of one web view and the worlds that joined each (docs/plan/02, 2.3). A document is known by a token that the anchor made and no
 * page sees. Only the anchor opens a document here; the page's world joins it later, and only when origin, frame and key say the same. [Channel]
 * is how the engine reaches one world of it. Main thread only.
 */
class FrameBook<Channel : Any>(
    private val view: ScriptView,
    private val began: (FrameDocument) -> Unit = {},
    private val ended: (FrameDocument) -> Unit = {},
) {
    private class Page<Channel>(val token: String, val document: FrameDocument) {
        /** What the page's world joins with. Null when no script of ours ran there. */
        var key: String? = null

        val channels = EnumMap<ScriptWorld, Channel>(ScriptWorld::class.java)
        var popups = 0
    }

    private class Left(val document: FrameDocument, val worlds: Set<ScriptWorld>)

    /** The keys that no page's world has used yet. */
    private val byKey = HashMap<String, Page<Channel>>()
    private val byToken = LinkedHashMap<String, Page<Channel>>()
    private val byDocument = HashMap<FrameDocument, Page<Channel>>()

    /** The last documents that went, as many as a page can have, for what their scripts said as they did. */
    private val left = LinkedHashMap<String, Left>()

    private var isClosed = false

    /** The engine said that a new document is in, and its anchor has not spoken yet. */
    private var waitsForMain = false

    /** The loads of the main frame that set out and are not over. A second one may set out before the first one is in, and end with nothing. */
    private val open = LinkedHashSet<Any>()

    /** The anchor of a new document spoke before the engine said that it is in: one of these brought it. */
    private var spokeFirst = emptySet<Any>()

    /**
     * What had joined a page whose anchor never spoke, when a main anchor spoke during the next load. It was either of the two: these go if that load
     * comes in, and stay if it ends with nothing.
     */
    private var inDoubt = emptySet<String>()

    /** The document number: one more for each new document of the main frame. */
    var number = 0L
        private set

    var mainFrame: FrameDocument? = null
        private set
    val documents get() = listOfNotNull(mainFrame) + byToken.values.mapNotNull { page -> page.document.takeIf { it !== mainFrame } }

    /**
     * A world says that it is there. The document it now belongs to, or null while there is none. The anchor names a [key] for the page's world, which
     * joins with that instead of the token, once for each hello of the anchor: a page may get hold of it.
     */
    fun hello(world: ScriptWorld, token: String, origin: String, isMainFrame: Boolean, channel: Channel, key: String? = null): FrameDocument? {
        if (isClosed || world !in view.worlds || token.isEmpty()) return null
        val known = if (world == ScriptWorld.PAGE) byKey[token] else byToken[token]
        if (known != null) {
            if (!join(known, world, origin, isMainFrame, channel)) return null
            if (world == view.anchor) hand(known, key)
            return known.document
        }
        if (world != view.anchor) return null
        if (isMainFrame) newMain()
        if (byToken.size >= FixedChoices.documentsPerView) return null
        left -= token
        val page = Page<Channel>(token, FrameDocument(origin, isMainFrame, number))
        page.channels[world] = channel
        byToken[token] = page
        byDocument[page.document] = page
        if (isMainFrame) mainFrame = page.document
        hand(page, key)
        began(page.document)
        return page.document
    }

    private fun join(page: Page<Channel>, world: ScriptWorld, origin: String, isMainFrame: Boolean, channel: Channel): Boolean {
        if (page.document.origin != origin || page.document.isMainFrame != isMainFrame) return false
        page.channels[world] = channel
        if (world == ScriptWorld.PAGE) page.key?.let(byKey::remove)
        return true
    }

    private fun hand(page: Page<Channel>, key: String?) {
        page.key?.let(byKey::remove)
        page.key = key
        if (key != null) byKey[key] = page
    }

    private fun newMain() {
        if (waitsForMain) {
            waitsForMain = false
            // Only its own frames could have come since, and they stay.
            if (open.isEmpty()) return
            inDoubt = byToken.keys.toSet()
        } else {
            clear()
            inDoubt = emptySet()
        }
        number++
        spokeFirst = open.toSet()
    }

    /** The main frame set out for another document. It may still end with none: a download, a stop. */
    fun started(load: Any = this) { open += load }

    /** It ended with nothing, and what was there stays. */
    fun cancelled(load: Any) { open -= load }

    /**
     * The main frame has a new document. Not called for a move inside the page. Both orders count as one step: this first, or its hello. An anchor that spoke
     * during the load and does not fit its [address] was that of the page before, and is gone.
     */
    fun committed(load: Any = this, address: String? = null) {
        open -= load
        val isKnown = load in spokeFirst && (address == null || mainFrame?.let { isOriginOf(address, it.origin) } != false)
        val old = inDoubt
        spokeFirst = emptySet()
        inDoubt = emptySet()
        if (isKnown) return old.forEach(::goodbye)
        clear()
        number++
        waitsForMain = true
    }

    /** The document goes, or into the engine's cache: it says hello again if it comes back. */
    fun goodbye(token: String) {
        val page = byToken.remove(token) ?: return
        byDocument -= page.document
        if (mainFrame === page.document) mainFrame = null
        page.key?.let(byKey::remove)
        // How to reach its worlds goes with it.
        left[token] = Left(page.document, page.channels.keys.toSet())
        ended(page.document)
        if (left.size > FixedChoices.documentsPerView) left -= left.keys.first()
    }

    /** A document that went a moment ago, for a message that needs no answer. */
    fun left(token: String, world: ScriptWorld) = left[token]?.takeIf { world in it.worlds }?.document

    fun drop(document: FrameDocument) {
        byDocument[document]?.let { goodbye(it.token) }
    }

    private fun clear() = byToken.keys.toList().forEach(::goodbye)

    /** The view is closed. Nothing of it stays, and nothing comes after. */
    fun close() {
        isClosed = true
        gone()
    }

    /** The renderer ended, and with it everything that was in it. */
    fun gone() {
        clear()
        left.clear()
    }

    /** The document that a message of this world belongs to: one that joined, in the frame the engine names. */
    fun document(token: String, world: ScriptWorld, origin: String, isMainFrame: Boolean): FrameDocument? =
        byToken[token]?.takeIf { world in it.channels && it.document.origin == origin && it.document.isMainFrame == isMainFrame }?.document

    fun token(document: FrameDocument) = byDocument[document]?.token
    /** Whether the page's world of this document can join. */
    fun hasPage(document: FrameDocument) = byDocument[document]?.key != null
    fun channel(document: FrameDocument, world: ScriptWorld) = byDocument[document]?.channels?.get(world)
    operator fun contains(document: FrameDocument) = document in byDocument

    /** Whether one more held-back window of this document is told: a page that tries in a loop is read no further (iOS counts in the page alone). */
    fun countsPopup(document: FrameDocument): Boolean {
        val page = byDocument[document] ?: return false
        return ++page.popups <= FixedChoices.popupsCountedPerPage
    }
}
