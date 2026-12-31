package com.plainbrowser.spike.engine

import android.content.Context
import android.view.View

/** What probe 9 needs of an engine beyond the seam's first form. Of this spike alone; everything on the main thread. */
interface StateEngine {
    fun tab(context: Context, isPrivate: Boolean, events: StateEvents): StateTab
}

interface StateTab {
    val view: View

    /** [restore]: a script to run in the next page before the page's own, or null. It stays until [forget]. */
    fun load(address: String, restore: String?)
    fun forget()
    fun move(by: Int)

    /** The engine's own word whether [move] leads anywhere, for the record. Null: it has none for this. */
    fun canMove(by: Int): Boolean?

    /** Of the engine's list only the page on screen stays. [StateEvents.has] tells it. */
    fun emptyHistory()

    /** To the page that said hello last. */
    fun say(asked: String)

    /** The engine's own word for the address of the tab, for the record. */
    fun address(): String

    /** The engine's own bytes for this tab, as text that a file can hold, and what is in them besides. Null: it gives none. */
    fun bytes(done: (String?, String) -> Unit)

    /** False: the engine refuses them at once. True says only that it took them. */
    fun restoreBytes(text: String): Boolean

    /** What the person is made to answer when a page would send its form again. */
    var sendsForm: Boolean
    fun close()
}

interface StateEvents {
    /** A real navigation of the main frame, and not a move inside a page. [navigation] is its name until its end. */
    fun began(navigation: Any, address: String)
    fun committed(navigation: Any, address: String)

    /** It ended another way: failed, stopped or a download. */
    fun ended(navigation: Any, how: String)

    /** The engine's list, whole. The engine does not know the kinds. */
    fun has(entries: List<TabList.Entry>, index: Int)

    /** This page of the main frame is asked for with a POST. */
    fun posted(address: String)

    /** The engine asks whether a form is sent again. It is answered by [StateTab.sendsForm]. */
    fun askedForForm()
    fun heard(told: String)
}
