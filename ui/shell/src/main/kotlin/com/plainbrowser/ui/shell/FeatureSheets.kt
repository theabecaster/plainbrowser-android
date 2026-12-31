package com.plainbrowser.ui.shell

import android.content.Context
import com.plainbrowser.core.signposts.Signpost
import com.plainbrowser.ui.designsystem.SheetContent

/**
 * The sheets of the features, by name. The name alone is what a window keeps of an open one, so it says nothing of a page, and the sheet comes back on its first page.
 *
 * @return null: this version has no such sheet
 */
fun interface FeatureSheets {
    fun of(name: String): FeatureSheet?
}

/**
 * One of them: History, Settings, a report.
 *
 * @property title what TalkBack says when it comes: a string of :platform:strings
 * @property signpost marks that it was asked for
 * @property content made for each opening; `name` is that of the sheet, and `close` lets it go
 */
class FeatureSheet(val title: Int, val signpost: Signpost, val content: (context: Context, name: String, close: () -> Unit) -> SheetContent)
