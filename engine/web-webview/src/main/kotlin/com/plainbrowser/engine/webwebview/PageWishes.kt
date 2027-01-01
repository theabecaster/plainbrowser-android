package com.plainbrowser.engine.webwebview

import android.webkit.GeolocationPermissions.Callback as LocationAnswer
import android.webkit.PermissionRequest
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.PermissionSite
import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.engine.web.EngineViewEvents

/**
 * What a page wants of the phone, out of WebView's words and back into them (docs/plan/02, WE-025). Who is asked and what is kept is no matter of this class. Main thread.
 *
 * @param page the address of the page that is there, null when that is not certain
 * @param arriving the loads under way of which one may bring the page that asks: the engine brings a page's question before the word that the page is there
 */
internal class PageWishes(private val events: EngineViewEvents, private val page: () -> String?, private val arriving: () -> Set<Any>) {
    private val open = HashMap<PermissionRequest, () -> Unit>()
    private val locations = LinkedHashSet<() -> Unit>()

    private class Held(val loads: Set<Any>, val origin: String, val ask: () -> Unit, val refuse: () -> Unit)

    /** Those that wait for their page, by the word of the engine that each has its answer through. */
    private val held = LinkedHashMap<Any, Held>()
    val waits get() = held.size
    private var hasEnded = false

    private fun here() = page()?.let { PageOrigin.of(it).address }

    /** A question may stand open for long: the page that [asker] names may be gone by then, or have failed. Its yes is for nobody else. */
    private fun mayStill(isAllowed: Boolean, asker: String?) = isAllowed && here() == asker

    private fun whenThere(word: Any, origin: String, ask: () -> Unit, refuse: () -> Unit) {
        if (hasEnded) return refuse()
        val loads = arriving()
        if (loads.isEmpty()) ask() else held[word] = Held(loads, origin, ask, refuse)
    }

    /**
     * A load has ended. Who waited for it is of the page that is there now, or of one that never was: a no, which nothing keeps. A load that began later is not waited for.
     * Each is looked at by itself: the answer to one may take back the next, or bring another page.
     */
    fun settled() {
        for (word in held.keys.toList()) {
            val one = held[word] ?: continue
            if (arriving().any { it in one.loads }) continue
            held -= word
            if (here() == PageOrigin.of(one.origin).address) one.ask() else one.refuse()
        }
    }

    /** The view or its process ends: who asks from here on, also in answer to a no, hears no at once. */
    fun over() {
        hasEnded = true
        while (held.isNotEmpty()) held.remove(held.keys.first())?.refuse?.invoke()
    }

    fun asks(request: PermissionRequest) = whenThere(request, request.origin.toString(), { decide(request) }, request::deny)

    private fun decide(request: PermissionRequest) {
        val wanted = request.resources.map { NAMES[it] }
        val site = PermissionSite.of(page(), request.origin.toString())
        // A key for films, a musical instrument: nobody asks the person for these.
        if (site == null || wanted.isEmpty() || null in wanted) return request.deny()
        val asker = here()
        var isOver = false
        val takeBack = events.wants(wanted.filterNotNull().distinct(), site) { isAllowed ->
            // The engine ends the app at a second answer.
            if (isOver) return@wants
            isOver = true
            open -= request
            // Those that the question named, and all of them: a page that wants to see and hear can do nothing with half.
            if (mayStill(isAllowed, asker)) request.grant(request.resources) else request.deny()
        }
        if (!isOver) open[request] = takeBack
    }

    fun takesBack(request: PermissionRequest) { (held.remove(request)?.refuse ?: open.remove(request))?.invoke() }

    fun asksForLocation(origin: String, callback: LocationAnswer) {
        // Never kept by the engine: its own list outlives a clear, and the profile with it.
        val say = { isAllowed: Boolean -> callback.invoke(origin, isAllowed, false) }
        whenThere(callback, origin, { decide(origin, say) }, { say(false) })
    }

    private fun decide(origin: String, say: (Boolean) -> Unit) {
        val site = PermissionSite.of(page(), origin) ?: return say(false)
        val asker = here()
        var isOver = false
        var takeBack = {}
        val end = { takeBack() }
        takeBack = events.wants(listOf(SitePermission.Location), site) {
            if (isOver) return@wants
            isOver = true
            locations -= end
            say(mayStill(it, asker))
        }
        if (!isOver) locations += end
    }

    /** The engine does not say which: all that are open. */
    fun takesBackLocation() {
        for (word in held.keys.filterIsInstance<LocationAnswer>()) held.remove(word)?.refuse()
        locations.toList().forEach { it() }
    }

    private companion object {
        val NAMES = mapOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE to SitePermission.Camera, PermissionRequest.RESOURCE_AUDIO_CAPTURE to SitePermission.Microphone)
    }
}
