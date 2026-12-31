package com.plainbrowser.app

import android.content.Context
import com.plainbrowser.core.browsercore.PageSheetActions
import com.plainbrowser.core.browsercore.PageSheetModel
import com.plainbrowser.ui.designsystem.SheetStop
import com.plainbrowser.ui.feature.sheets.fieldSheet
import com.plainbrowser.ui.shell.MoreSheet
import kotlinx.coroutines.flow.StateFlow

/** One field behind More, without a page too: for tests of what a window does with a sheet and with what is typed in it. */
internal const val FIELD_SHEET = "-PlainFieldSheet"

internal fun moreOfBuild(real: MoreSheet): MoreSheet = if (TestLaunch.options.has(FIELD_SHEET)) FieldSheet else real

private object FieldSheet : MoreSheet {
    override fun isThere(model: PageSheetModel) = true
    override val stops = listOf(SheetStop.Medium, SheetStop.Large)
    override fun content(context: Context, name: String, model: StateFlow<PageSheetModel>, actions: PageSheetActions) = fieldSheet(context, name)
}
