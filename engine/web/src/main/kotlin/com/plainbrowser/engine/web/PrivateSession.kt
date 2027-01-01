package com.plainbrowser.engine.web

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The one private session that there can be at a time, for the private tabs of all windows (docs/plan/02, 2.5). Its profile is made when the first of them is to have a view. Main thread. */
internal class PrivateSession(private val profiles: ProfileGate, private val over: (name: String) -> Unit, private val came: () -> Unit) {
    private var profile: ProfileGate.Private? = null
    private var isAsked = false

    /** Of the session that there is, or of the next one. */
    var cookies = SessionCookies()
        private set

    /** An answer for a session that has ended is not this one's. */
    private var number = 0
    private val none = MutableStateFlow(false)

    /** This session gets no profile, and its tabs get no page. */
    val hasNone: StateFlow<Boolean> = none.asStateFlow()

    /** The last one that asked got none: only a new process surely has one. */
    var needsNewStart = false
        private set

    /** The engine's name for it, null until it is there. */
    val name get() = profile?.name

    fun begin() {
        if (isAsked) return
        isAsked = true
        val mine = number
        profiles.beginPrivate { made ->
            if (mine != number) {
                made?.let { profiles.endPrivate(it) }
            } else {
                profile = made
                none.value = made == null
                needsNewStart = made == null
                came()
            }
        }
    }

    /** Its pages are closed. @param views what else showed it and is not gone yet */
    fun end(views: List<Job>) {
        if (!isAsked) return
        number++
        isAsked = false
        none.value = false
        val asking = cookies.end()
        cookies = SessionCookies()
        profile?.let {
            over(it.name)
            profiles.endPrivate(it, views + asking)
        }
        profile = null
    }
}
