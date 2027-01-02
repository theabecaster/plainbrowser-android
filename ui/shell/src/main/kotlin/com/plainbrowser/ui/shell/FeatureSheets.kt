package com.plainbrowser.ui.shell

import android.content.Context
import com.plainbrowser.core.signposts.Signpost
import com.plainbrowser.ui.designsystem.PlainMenu
import com.plainbrowser.ui.designsystem.SheetContent

/**
 * The sheets of the features, by name. The name alone is what a window keeps of an open one, so it says nothing of a page, and the sheet comes back on its first page.
 *
 * @return null: this version has no such sheet, or the page has nothing for it
 */
fun interface FeatureSheets {
    fun of(name: String): FeatureSheet?
}

/** What the page sheet opens by its row. */
const val HISTORY_SHEET = "history"
const val DOWNLOADS_SHEET = "downloads"
const val FAVORITES_SHEET = "favorites"
const val READING_LIST_SHEET = "readingList"
const val SETTINGS_SHEET = "settings"

/** The Privacy Report of the page that is there, from its row in Site Settings. */
const val PRIVACY_REPORT_SHEET = "privacyReport"

/**
 * One of them: History, Settings, a report.
 *
 * @property title what TalkBack says when it comes: a string of :platform:strings
 * @property signpost marks that it was asked for
 * @property content made for each opening
 */
class FeatureSheet(val title: Int, val signpost: Signpost, val content: (context: Context, place: SheetPlace) -> SheetContent)

/**
 * What the window gives to the content of a feature's sheet.
 *
 * @property name the sheet's own
 * @property menu the window's one menu, which lies over the sheet
 */
class SheetPlace internal constructor(val name: String, val menu: PlainMenu, private val leave: ((() -> Unit)?) -> Unit) {
    /** @param then runs once the sheet has gone, and not when something else is opened meanwhile: a page that was tapped, another sheet */
    fun close(then: (() -> Unit)? = null) = leave(then)
}
