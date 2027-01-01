package com.plainbrowser.ui.shell

import android.content.Context
import com.plainbrowser.core.browsercore.ControlRules
import com.plainbrowser.core.browsercore.PageAppearanceIndicator
import com.plainbrowser.core.browsercore.PageSheetActions
import com.plainbrowser.core.browsercore.PageSheetModel
import com.plainbrowser.core.browsercore.SiteSettingsItem
import com.plainbrowser.ui.designsystem.SheetContent
import com.plainbrowser.ui.designsystem.SheetStop
import kotlinx.coroutines.flow.StateFlow

/** What stands behind More. The shell knows when it opens and what a tap in it does, the feature how it looks. */
interface MoreSheet {
    /** False: there is no More. It is asked with each change, before anything of the sheet is made. */
    fun isThere(model: PageSheetModel) = !model.isEmpty

    /** Whether this build can do [item]: Site Settings is there with the first one. */
    fun has(item: SiteSettingsItem) = item.waitsFor == null

    /** The pill's glyph has the same choices, and comes with their row. */
    fun pageAppearance(rules: ControlRules) = if (has(SiteSettingsItem.Appearance)) rules.pageAppearanceIndicator else PageAppearanceIndicator.Hidden

    val stops get() = listOf(SheetStop.Fitted)

    /** Made at its first opening. [model] is the one of the opening: what changes on the page meanwhile moves no row under a finger. */
    fun content(context: Context, name: String, model: StateFlow<PageSheetModel>, actions: PageSheetActions): SheetContent
}
