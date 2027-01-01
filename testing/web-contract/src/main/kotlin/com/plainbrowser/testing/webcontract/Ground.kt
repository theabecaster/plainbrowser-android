package com.plainbrowser.testing.webcontract

import android.content.Context
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.engine.web.EngineView
import com.plainbrowser.engine.web.PageParent
import com.plainbrowser.engine.web.PageShown

/** The one pane of a [ContractActivity]. */
class Ground(val activity: ContractActivity) : PageParent {
    override val windowContext: Context get() = activity
    override fun add(page: EngineView, pane: Int, below: Boolean) = activity.ground.addView(page.view)
    override fun move(page: EngineView, pane: Int) = Unit
    override fun remove(page: EngineView) = activity.ground.removeView(page.view)
    override fun cover(pane: Int, tab: EngineTab, comes: Boolean, isDrawn: Boolean) = Unit
    override fun uncover(tab: EngineTab) = Unit
    override fun drawsAnew(page: EngineView) = Unit
    override val mayHoldPrivate get() = false
    override fun showing(page: EngineView) = PageShown.NotYet
}
