package com.plainbrowser.engine.web

/** What [EngineViewEvents] tells of a page that moves, for the window that shows it. Main thread, in the frame of the scroll. */
interface PageScrolls {
    fun scrolled(from: Int, offset: Int, height: Int, width: Int)

    /** @param mayReload whether the page takes a pull, or null: it is asked, and [pullAnswered] says it. */
    fun pulled(mayReload: Boolean?)
    fun pullAnswered(mayReload: Boolean)

    /** Another page takes its place, or was asked for: no answer comes any more, and what waits for one is off. */
    fun pageLeaves()

    /** Its load begins, or is over: also one that never began, and one so short that [EngineTab.state] never said it. */
    fun loads(isOn: Boolean)
}
