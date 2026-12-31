package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.LinkMenuItem.*
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** WebEngineTests/LinkMenuRulesTests of the iPhone. */
class LinkMenuRulesTests {
    private val web = PressedElement("https://example.com/page", null)
    private val picture = "https://example.com/a.png"
    private fun sections(element: PressedElement, pane: Boolean = false, windows: Boolean = false, private: Boolean = false) = LinkMenuRules.sections(element, pane, windows, private)

    @Test fun aWebLink() {
        assertEquals(listOf(listOf(OpenInNewTab, OpenInPrivateTab, OpenInBackground), listOf(CopyLink, Share), listOf(DownloadFile)), sections(web))
        assertEquals(listOf(OpenInNewTab, OpenInBackground), sections(web, private = true).first(), "its new tab is private already")
        assertEquals(listOf(OpenInNewTab, OpenInPrivateTab, OpenInBackground, OpenInOtherPane), sections(web, pane = true).first())
        assertEquals(listOf(OpenInNewTab, OpenInPrivateTab, OpenInBackground, OpenInOtherPane, OpenInNewWindow), sections(web, pane = true, windows = true).first())
    }

    @Test fun aPictureComesLast() {
        assertEquals(listOf(SaveImage, CopyImage), sections(web.copy(image = picture)).last())
        assertEquals(4, sections(web.copy(image = picture)).size)
        assertEquals(listOf(listOf(SaveImage, CopyImage)), sections(PressedElement(null, picture), pane = true, windows = true))
        assertTrue(sections(PressedElement(null, null), pane = true).isEmpty())
    }

    @Test fun otherLinksAreOnlyCopiedOrShared() {
        for (link in listOf("mailto:a@example.com", "market://details?id=a", "intent:#Intent;end")) {
            assertEquals(listOf(listOf(CopyLink, Share)), sections(PressedElement(link, null), pane = true, windows = true), link)
            assertFalse(LinkMenuRules.hasPreview(PressedElement(link, null)), link)
        }
        assertTrue(LinkMenuRules.hasPreview(web))
        assertFalse(LinkMenuRules.hasPreview(PressedElement(null, picture)))
    }

    @Test fun thePreviewLeavesRoomForTheMenu() {
        for ((width, height) in listOf(402.0 to 778.0, 466.0 to 638.0, 375.0 to 647.0)) for ((rows, sections) in listOf(5 to 3, 7 to 4)) for (row in listOf(LinkMenuRules.ROW_HEIGHT, 64.0, 110.0)) {
            val menu = rows * row + (sections - 1) * 12
            val size = LinkMenuRules.previewSize(width, height, rows, sections, row, isMenuBeside = false)
            val case = "$width x $height, $rows of $row"
            if (size == null) assertTrue(height - 5 * 16 - menu < FixedChoices.linkPreviewMinimumHeight, case)
            else {
                assertTrue(16 + size.height + 16 + menu <= height, case)
                assertTrue(size.width <= width - 32 && size.height >= FixedChoices.linkPreviewMinimumHeight && size.height <= size.width * 1.3 + 1, case)
            }
        }
        assertNotNull(LinkMenuRules.previewSize(402.0, 778.0, 5, 3, LinkMenuRules.ROW_HEIGHT, isMenuBeside = false), "the usual case")
        assertNull(LinkMenuRules.previewSize(402.0, 778.0, 7, 4, 110.0, isMenuBeside = false), "the largest text")
    }

    @Test fun theMenuBesideThePreview() {
        assertEquals(LinkMenuRules.PreviewSize(437.0, 349.0), LinkMenuRules.previewSize(874.0, 381.0, 5, 3, LinkMenuRules.ROW_HEIGHT, isMenuBeside = true))
        assertNotNull(LinkMenuRules.previewSize(874.0, 152.0, 5, 3, 48.0, isMenuBeside = true))
        assertNull(LinkMenuRules.previewSize(874.0, 151.0, 5, 3, 48.0, isMenuBeside = true))
    }

    @Test fun onlyPicturesThatCanBeFetched() {
        for (good in listOf(picture, "HTTP://a.example/b", "data:image/png;base64,AAAA")) assertEquals(good, LinkMenuRules.fetchableImage(good))
        for (bad in listOf("blob:https://example.com/123", "file:///a.png", "content://a/b", "a.png", "", null)) assertNull(LinkMenuRules.fetchableImage(bad), bad)
    }

    @Test fun nothingOfTheAddressIsInALog() = assertFalse("example" in web.copy(image = picture).toString())
}
