package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.downloadNameFrames
import com.plainbrowser.core.browsercore.downloadNameLetters
import com.plainbrowser.engine.web.scripts.FrameDocument
import com.plainbrowser.engine.web.scripts.isOriginOf

/** What a page calls the file of a link (`download`). The engine does not say it, so `bridge.js` hears it at the click and keeps it for the address. */
object LinkNames {
    /** Of a longer one nobody can tell whether a link was for exactly this address. */
    fun isWhole(address: String) = address.length <= FixedChoices.downloadNameLetters

    /** The word for [address] under which `bridge.js` keeps its name. */
    fun mark(address: String) = "${address.length} ${short(address)}"

    private fun short(text: String): String {
        val most = FixedChoices.downloadNameLetters
        return if (text.length <= most) text else text.take(most / 2) + text.takeLast(most / 2)
    }

    /**
     * Those that may have asked for the file at [address]: of its own site, or for one that stands in its address, anybody. The page comes first, and not more than one question each for [FixedChoices.downloadNameFrames] documents goes out.
     *
     * @param isMainFrames who asked for it, where that is known
     */
    fun asked(documents: List<FrameDocument>, address: String, isMainFrames: Boolean?) = documents.filter {
        when {
            address.startsWith("data:", ignoreCase = true) -> true
            it.origin == "null" || isMainFrames != null && it.isMainFrame != isMainFrames -> false
            address.startsWith("blob:", ignoreCase = true) -> address.startsWith("blob:${it.origin}/", ignoreCase = true)
            else -> isOriginOf(address, it.origin)
        }
    }.sortedByDescending { it.isMainFrame }.take(FixedChoices.downloadNameFrames)

    /** @param said what each of [asked] calls the file of its link: empty for none, null where it has no such link. Two that do not agree name nothing, and a document without an origin never does. */
    fun name(said: List<Pair<FrameDocument, String?>>): String? = said.mapNotNullTo(HashSet()) { (document, name) -> name?.let { if (document.origin == "null") "" else it } }.singleOrNull()?.ifEmpty { null }
}
