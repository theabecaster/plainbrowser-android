package com.plainbrowser.engine.webwebview

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.hideNamesPerQuestion
import com.plainbrowser.engine.web.PageHiding
import com.plainbrowser.engine.web.PageRules
import com.plainbrowser.engine.web.scripts.FrameDocument
import com.plainbrowser.engine.web.scripts.ScriptFeature
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Answers `hide.js`. Main thread; the rules are asked on another one. A document names its address itself: a page cannot speak in that world, and what it could learn there
 * stands in public lists. What the person chose goes by the page of the tab, which the engine names.
 */
internal class PageHides(private val rules: PageRules, private val mainFrame: () -> FrameDocument?) : ScriptFeature {
    override val handlers = setOf(HANDLER)
    private val known = HashMap<FrameDocument, PageHiding>()

    /** Where the page is, by its own word: the engine calls the origin of one in a sandbox `null`. */
    private var page: Pair<FrameDocument, PageOrigin>? = null

    /** @param json the address, and in later questions the classes and the ids that are new on the page */
    override suspend fun reply(document: FrameDocument, handler: String, json: String): String {
        val main = mainFrame()
        // A document asks with its address alone first, and a page does so before its frames are there.
        if (document === main && page?.first !== main) page = document to PageOrigin.of(JSONArray(json).getString(0))
        val source = page?.takeIf { it.first === main }?.second ?: PageOrigin.of(main?.origin.orEmpty())
        val before = known[document]
        val (hiding, answer) = withContext(HIDING) {
            val asked = JSONArray(json)
            // None is known for one that is back from the cache. Nobody can have switched anything off for a page that nobody knows, so nothing is hidden there.
            val hiding = before ?: if (source.host == null) null else rules.hides(asked.getString(0), source)
            val selectors = if (asked.length() == 1) hiding?.selectors else hiding?.named(asked.names(1), asked.names(2))
            Answer(hiding, "${JSONObject().put("selectors", JSONArray(selectors.orEmpty())).put("names", hiding?.asksForNames == true)}")
        }
        // Not after its end: the wait above throws then.
        if (hiding != null) known[document] = hiding
        return answer
    }

    override fun ended(document: FrameDocument) {
        known -= document
        if (page?.first === document) page = null
    }

    private data class Answer(val hiding: PageHiding?, val json: String)

    private fun JSONArray.names(at: Int) = getJSONArray(at).let { list -> List(minOf(list.length(), FixedChoices.hideNamesPerQuestion), list::getString) }

    companion object {
        const val HANDLER = "plainHide"

        /** One at a time for all tabs: an answer takes a fifth of a millisecond, and while the rules are read only one thread waits. */
        private val HIDING = Dispatchers.Default.limitedParallelism(1)
    }
}
