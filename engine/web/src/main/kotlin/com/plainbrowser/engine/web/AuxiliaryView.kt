package com.plainbrowser.engine.web

import android.view.View
import com.plainbrowser.engine.web.scripts.ScriptHost

/** Where a pane keeps the view of a page that is no tab's, as the reader's: one for each pane. [EnginePool] owns the view until the pane releases it. */
class AuxiliarySlot

/**
 * A view for a page that Plain makes itself, or for a look at a link. It never becomes a tab, and tells nothing of its page. The step of each
 * feature brings its own way to load one, and says there what goes over the network (docs/data-safety/native-calls.txt). Main thread.
 */
interface AuxiliaryView {
    val view: View

    /** With the worlds of its kind, and with no script in them. */
    val scripts: ScriptHost

    /** The page behind a link, for a look at it: `ScriptView.PREVIEW` alone. It asks nobody anything, opens no window and no other app, and loads down no file. */
    fun preview(address: String)

    /** For the window that shows it, before it goes in. Null: in none. */
    fun hostIn(parent: PageParent?)

    /**
     * Ends its load at once, and the view itself as soon as it is in no window: the pane may let it fade out first.
     *
     * @param ended the engine has let go of the view. At once or later, and once
     */
    fun close(ended: () -> Unit = {})
}
