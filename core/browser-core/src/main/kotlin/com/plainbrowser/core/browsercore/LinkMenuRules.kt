package com.plainbrowser.core.browsercore

import kotlin.math.min
import kotlin.math.round

/** One line of the menu that a long press on a link or a picture opens. */
enum class LinkMenuItem(val title: Localized) {
    OpenInNewTab(Localized("Open in New Tab")),
    OpenInPrivateTab(Localized("Open in Private Tab")),
    OpenInBackground(Localized("Open in Background")),
    OpenInOtherPane(Localized("Open in Other Pane")),
    OpenInNewWindow(Localized("Open in New Window")),
    CopyLink(Localized("Copy Link")),
    Share(Localized("Share")),
    DownloadFile(Localized("Download File")),
    SaveImage(Localized("Save Image")),
    CopyImage(Localized("Copy Image")),
}

/** What a long press landed on. */
data class PressedElement(val link: String?, val image: String?) {
    /** Where somebody was is nobody's business in a log. */
    override fun toString() = "PressedElement(${if (link == null) "no link" else "link"}, ${if (image == null) "no image" else "image"})"
}

/** The iPhone's `LinkMenuRules` (docs/plan/02, WE-040). Saving a picture needs no permission on Android, so nothing here asks whether Plain may. */
object LinkMenuRules {
    /**
     * @param hasOtherPane a second pane is on the screen
     * @param hasWindows the phone takes another window of Plain now
     * @param isPrivate the page is private: its new tab is private already
     */
    fun sections(element: PressedElement, hasOtherPane: Boolean, hasWindows: Boolean, isPrivate: Boolean): List<List<LinkMenuItem>> = buildList {
        if (element.link != null) {
            val isWeb = hasPreview(element)
            if (isWeb) add(
                listOfNotNull(
                    LinkMenuItem.OpenInNewTab, LinkMenuItem.OpenInPrivateTab.takeIf { !isPrivate }, LinkMenuItem.OpenInBackground,
                    LinkMenuItem.OpenInOtherPane.takeIf { hasOtherPane }, LinkMenuItem.OpenInNewWindow.takeIf { hasWindows },
                )
            )
            add(listOf(LinkMenuItem.CopyLink, LinkMenuItem.Share))
            if (isWeb) add(listOf(LinkMenuItem.DownloadFile))
        }
        if (element.image != null) add(listOf(LinkMenuItem.SaveImage, LinkMenuItem.CopyImage))
    }

    /** Mail and the links of other apps have nothing to show. */
    fun hasPreview(element: PressedElement): Boolean = element.link != null && OutsideLinks.kind(element.link) == OutsideLinks.Kind.Web

    data class PreviewSize(val width: Double, val height: Double)

    /**
     * So large that the whole menu has room beside or under it. Null when nothing useful is left: the menu stands alone. All in dp.
     *
     * @param height without the bars of the system
     * @param isMenuBeside the window is low
     */
    fun previewSize(width: Double, height: Double, rows: Int, sections: Int, rowHeight: Double, isMenuBeside: Boolean): PreviewSize? {
        val margin = FixedChoices.linkPreviewMargin
        val usable = height - 2 * margin
        if (isMenuBeside) return PreviewSize(round(width / 2), round(usable)).takeIf { usable >= FixedChoices.linkPreviewMinimumHeight }
        val across = width - 2 * margin
        val menu = rows * rowHeight + maxOf(0, sections - 1) * SECTION_GAP + 2 * margin
        val room = usable - menu - margin
        if (room < FixedChoices.linkPreviewMinimumHeight) return null
        return PreviewSize(round(across), round(min(room, across * FixedChoices.linkPreviewMaximumAspect)))
    }

    /** At the usual size of text, with room to spare. */
    const val ROW_HEIGHT = 48.0
    private const val SECTION_GAP = 12.0

    /** The address of a picture that can be fetched outside the page: not a `blob:`, which only the page knows. */
    fun fetchableImage(address: String?): String? = address?.takeIf { it.substringBefore(':', "").lowercase() in setOf("http", "https", "data") }
}
