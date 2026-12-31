package com.plainbrowser.engine.web

/**
 * One load [N] that takes nothing from the cache. The engine's cache mode is the whole view's, and a page's own request has it only if it stands before the load begins.
 * So it stands from the wish on, and is put back at every end: that of the load, anything else that begins or is asked for, and a load that never begins.
 */
class PageRefresh<N : Any>(private val skipCache: (Boolean) -> Unit) {
    private var isWanted = false
    private var own: N? = null
    private var isOn = false
        set(value) {
            if (field == value) return
            field = value
            skipCache(value)
        }

    fun wanted() {
        own = null
        isWanted = true
        isOn = true
    }

    /** Every newer command, a stop, a form that is not sent again, the end of the process. */
    fun over() {
        isWanted = false
        own = null
        isOn = false
    }

    /** @param isAsked by the app, and as [wanted] asked for it. Another one that comes first has the cache, and this one is still to come. */
    fun started(load: N, isAsked: Boolean) {
        own = if (isWanted && isAsked) load else null
        if (own != null) isWanted = false
        isOn = own != null
    }

    /** It came to nothing. */
    fun ended(load: N) { if (load === own) over() }

    /** The page has all of it. One that has not begun is not that page's. */
    fun allThere() { if (!isWanted) over() }
}
