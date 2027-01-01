package com.plainbrowser.ui.designsystem.compose

import org.junit.Assert.assertEquals
import org.junit.Test

class HostWrappingTests {
    @Test fun aLineMayEndAnywhereAndNothingIsAdded() {
        assertEquals("a\u200B.\u200Bb", HostWrapping.breakable("a.b"))
        assertEquals("ads.example", HostWrapping.breakable("ads.example").replace("\u200B", ""))
    }

    @Test fun theMiddleGoesAndNoMoreThanNeeded() {
        fun cut(most: Int) = HostWrapping.cut("abcdefghij") { it.length <= most }
        assertEquals("abcdefghij", cut(10))
        assertEquals("abcd…ghij", cut(9))
        assertEquals("abcd…hij", cut(8))
        assertEquals("a…", cut(2))
        assertEquals("where nothing fits the sign alone stands", "…", cut(0))
    }

    /** As the iPhone's last line: what it begins with, and the end of all. */
    @Test fun onlyTheLastLineLosesItsMiddle() {
        fun lines(hosts: String, whole: Int) = HostWrapping.lastLineCut(hosts, whole) { it.count { c -> c != '\u200B' } <= 5 }.replace("\u200B", "")
        assertEquals("abcde\nfg…no", lines("abcdefghijklmno", 5))
        assertEquals("abcde\nfghij", lines("abcdefghij", 5))
        assertEquals("a space at the break is none", "abcd,\nefg", lines("abcd, efg", 6))
        assertEquals("one line in all", "ab…no", lines("abcdefghijklmno", 0))
    }
}
