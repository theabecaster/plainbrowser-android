package com.plainbrowser.ui.designsystem

import org.junit.Assert.assertEquals
import org.junit.Test

/** Written out from the pinned Tokens.swift and Apple's text styles at the usual size. */
class TokensTests {
    @Test fun `type sizes`() = assertEquals(
        listOf(34f to 400, 28f to 400, 22f to 400, 20f to 400, 17f to 600, 17f to 400, 16f to 400, 15f to 400, 13f to 400, 12f to 400, 11f to 400),
        TextStyle.entries.map { it.sp to it.weight },
    )

    @Test fun `spaces, corners and sizes`() {
        assertEquals(listOf(2f, 4f, 8f, 12f, 16f, 24f), listOf(Spacing.xxs, Spacing.xs, Spacing.s, Spacing.m, Spacing.l, Spacing.xl))
        assertEquals(listOf(1, 1, 1, 1, 2, 2, 2), listOf(1f, 1.5f, 2f, 2.625f, 3f, 3.5f, 4f).map(Edge::pixels))
        assertEquals(listOf(6f, 8f, 10f), listOf(Radius.small, Radius.medium, Radius.large))
        assertEquals(listOf(48f, 44f, 52f, 52f), listOf(Metrics.tapTarget, Metrics.controlSize, Metrics.rowHeight, Metrics.favoriteTile))
        assertEquals(listOf(0.5f, 1f, 1.5f), listOf(TabPlateEdge.hairline, TabPlateEdge.otherPane, TabPlateEdge.onScreen))
    }
}
