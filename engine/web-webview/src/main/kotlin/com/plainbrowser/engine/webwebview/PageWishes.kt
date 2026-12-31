package com.plainbrowser.engine.webwebview

import android.webkit.GeolocationPermissions.Callback as LocationAnswer
import android.webkit.PermissionRequest
import com.plainbrowser.core.browsercore.PermissionSite
import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.engine.web.EngineViewEvents

/**
 * What a page wants of the phone, out of WebView's words and back into them (docs/plan/02, WE-025). Who is asked and what is kept is no matter of this class. Main thread.
 *
 * @param page the address of the page that is there, null when that is not certain
 */
internal class PageWishes(private val events: EngineViewEvents, private val page: () -> String?) {
    private val open = HashMap<PermissionRequest, () -> Unit>()
    private val locations = LinkedHashSet<() -> Unit>()

    fun asks(request: PermissionRequest) {
        val wanted = request.resources.map { NAMES[it] }
        val site = PermissionSite.of(page(), request.origin.toString())
        // A key for films, a musical instrument: nobody asks the person for these.
        if (site == null || wanted.isEmpty() || null in wanted) return request.deny()
        var isOver = false
        val takeBack = events.wants(wanted.filterNotNull().distinct(), site) { isAllowed ->
            // The engine ends the app at a second answer.
            if (isOver) return@wants
            isOver = true
            open -= request
            // Those that the question named, and all of them: a page that wants to see and hear can do nothing with half.
            if (isAllowed) request.grant(request.resources) else request.deny()
        }
        if (!isOver) open[request] = takeBack
    }

    fun takesBack(request: PermissionRequest) { open.remove(request)?.invoke() }

    fun asksForLocation(origin: String, callback: LocationAnswer) {
        // Never kept by the engine: its own list outlives a clear, and the profile with it.
        fun say(isAllowed: Boolean) = callback.invoke(origin, isAllowed, false)
        val site = PermissionSite.of(page(), origin) ?: return say(false)
        var isOver = false
        var takeBack = {}
        val end = { takeBack() }
        takeBack = events.wants(listOf(SitePermission.Location), site) {
            if (isOver) return@wants
            isOver = true
            locations -= end
            say(it)
        }
        if (!isOver) locations += end
    }

    /** The engine does not say which: all that are open. */
    fun takesBackLocation() = locations.toList().forEach { it() }

    private companion object {
        val NAMES = mapOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE to SitePermission.Camera, PermissionRequest.RESOURCE_AUDIO_CAPTURE to SitePermission.Microphone)
    }
}
