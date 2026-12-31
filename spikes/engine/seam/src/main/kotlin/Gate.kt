package com.plainbrowser.spike.engine

import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.SiteKey
import com.plainbrowser.engine.contentblocking.BlockDecision
import com.plainbrowser.engine.contentblocking.Blocker
import com.plainbrowser.engine.contentblocking.LoadKind
import com.plainbrowser.engine.contentblocking.SiteChoices

/**
 * What the engine asks before a load, in the order of docs/plan/02, 2.4, "Dispatch". Every question goes into the record, with the names of
 * the headers that came along: which of them it sends is one of the answers this spike is for. All of it may be called on any thread.
 */
class Gate(
    private val blocker: Blocker,
    /** False: nothing is blocked anywhere, also where nobody knows the site. The run that shows what the fixtures load. */
    private val isOn: Boolean,
    /** Sites with blocking off, and sites opened anyway ([SiteKey]). */
    private val off: Set<String>,
    private val anyway: Set<String>,
    /** Sites with Cookie Banner Blocking off, and those that only a private tab has blocking off for. */
    private val bannersOff: Set<String> = emptySet(),
    private val privateOff: Set<String> = emptySet(),
    private val note: (Map<String, String>) -> Unit,
) {
    /** For the controls of the measurements: every match takes so many ms longer. */
    @Volatile var wait = 0L

    /** Null: no hide script comes into any page. Set before the engine is guarded. */
    var hiding: Hiding? = null

    /** [at]: the place that asks. */
    fun stopsPage(address: String, at: String, said: Map<String, String> = emptyMap()): Boolean = decide("page", address, PageOrigin.of(address), LoadKind.PAGE, at, said)
    fun stopsLoad(address: String, page: PageOrigin, kind: LoadKind, said: Map<String, String>, isPrivate: Boolean = false) =
        decide("load", address, page, kind, "", said, isPrivate)

    /** [source] is the worker's own site, or unknown. Then no site's choice counts. */
    fun stopsWorker(address: String, source: PageOrigin, kind: LoadKind, said: Map<String, String>) = decide("worker", address, source, kind, "", said)

    private fun decide(who: String, address: String, source: PageOrigin, kind: LoadKind, at: String, said: Map<String, String>, isPrivate: Boolean = false): Boolean {
        val from = System.nanoTime()
        val decision = blocker.decide(address, source, kind, choices(source, isPrivate))
        if (wait > 0) Thread.sleep(wait)
        val took = (System.nanoTime() - from) / 1_000
        val told = said.entries.filter { it.key.lowercase() in TOLD }.joinToString { "${it.key}: ${it.value}" }
        note(mapOf("who" to who, "address" to address, "source" to source.address, "load" to kind.name, "at" to at, "said" to told, "answer" to decision.name, "us" to "$took"))
        return decision != BlockDecision.LOAD
    }

    fun choices(site: PageOrigin, isPrivate: Boolean) = SiteChoices(
        blocksContent = isOn && !SiteKey.isIn(site.host, off) && !(isPrivate && SiteKey.isIn(site.host, privateOff)),
        blocksCookieBanners = isOn && !SiteKey.isIn(site.host, bannersOff), opensAnyway = SiteKey.isIn(site.host, anyway),
    )

    companion object {
        private val TOLD = setOf("sec-fetch-dest", "sec-fetch-mode", "sec-fetch-site", "origin", "referer", "accept", "ping-to")
    }
}
