package com.plainbrowser.ui.shell

import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.Space
import org.junit.Assert.assertEquals
import org.junit.Test

/** What may lie over a page whose pixels are copied from the window. */
class OverAPageTests {
    @Test fun onlyASpaceItselfDrawsNothing() {
        val kinds = listOf(Space::class.java, View::class.java, FrameLayout::class.java, SurfaceView::class.java, TextureView::class.java)
        assertEquals(listOf(Space::class.java), kinds.filter(PageArea::drawsNothing))
    }
}
