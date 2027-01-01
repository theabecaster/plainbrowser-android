package com.plainbrowser.ui.shell

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import com.plainbrowser.ui.designsystem.Edge
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.SearchGround
import com.plainbrowser.ui.designsystem.addSheetHead

/** The search card's surface. It is drawn in its shape and cuts nothing: what lies on the card keeps clear of the corners by itself. */
internal class SearchPaper(density: Float) {
    private val corner = CORNER * density
    private val ground = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = Edge.pixels(density).toFloat()
    }
    private var hasEdge = false
    private val shape = Path()
    private val line = Path()

    /** @param isOverLight a page with a light ground lies under it */
    fun color(look: Look, isOverLight: Boolean = false) {
        ground.color = (if (isOverLight) SearchGround.cardOverLight else SearchGround.card)[look]
        // Over a black page only a line tells the black sheet from it.
        edge.color = Palette.cardEdge[look]
        hasEdge = look.isPrivate
    }

    fun fit(width: Float, height: Float) {
        shape.rewind()
        shape.addSheetHead(0f, 0f, width, height, corner)
        val inset = edge.strokeWidth / 2
        line.rewind()
        // Its lower side lies below what shows.
        line.addSheetHead(inset, inset, width - inset, height + edge.strokeWidth, corner - inset)
    }

    fun draw(canvas: Canvas) = canvas.drawPath(shape, ground)

    /** Over what lies on the card. */
    fun drawEdge(canvas: Canvas) { if (hasEdge) canvas.drawPath(line, edge) }

    private companion object {
        /** In dp (`SearchSheet.sheetRadius`). */
        const val CORNER = 32f
    }
}
