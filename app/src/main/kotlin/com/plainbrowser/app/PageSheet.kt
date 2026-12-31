package com.plainbrowser.app

import android.content.Context
import com.plainbrowser.core.browsercore.PageSheetActions
import com.plainbrowser.core.browsercore.PageSheetModel
import com.plainbrowser.ui.feature.sheets.pageSheet
import com.plainbrowser.ui.shell.MoreSheet
import kotlinx.coroutines.flow.StateFlow

/** More's sheet, in Compose, for a shell that has none. */
internal object PageSheet : MoreSheet {
    override fun content(context: Context, name: String, model: StateFlow<PageSheetModel>, actions: PageSheetActions) = pageSheet(context, name, model, actions)
}
