package com.plainbrowser.ui.designsystem.compose

import com.plainbrowser.ui.designsystem.TextStyle

/** Where a row of a list stands, in pixels from the list's top. */
internal data class RowPlace(val index: Int, val top: Float, val height: Float) {
    val middle get() = top + height / 2
    val bottom get() = top + height
}

/** How the signs of a row that is edited, its minus and its handle, grow with the text, as on the iPhone. */
internal object EditSigns {
    /** From the largest texts ([isLargest]) on they are drawn in a smaller form, which leaves the words their room. */
    fun scale(body: Float, isLargest: Boolean) = body / TextStyle.Body.sp * if (isLargest) 0.62f else 1f

    /** The smaller form has heavier lines. */
    fun line(body: Float, isLargest: Boolean) = scale(body, isLargest) * if (isLargest) 1.27f else 1f
}

object ReorderRules {
    /** [rows] with the row [held] behind the first of [after] that is there, or on top. Without that row they stay as they are. */
    fun <T, K> behind(rows: List<T>, held: K, after: List<K>, key: (T) -> K): List<T> {
        val row = rows.find { key(it) == held } ?: return rows
        val others = rows - row
        val place = after.firstNotNullOfOrNull { before -> others.indexOfFirst { key(it) == before }.takeIf { it >= 0 } }?.plus(1) ?: 0
        return others.toMutableList().apply { add(place, row) }
    }

    /**
     * The place that the row [held] takes when a finger has it at [top]: past each row whose middle its leading edge has crossed. A swap moves that
     * middle away by the held row's height, so rows of any two heights do not swap to and fro under a finger that rests.
     *
     * @param rows those on the screen, in their order
     */
    internal fun place(rows: List<RowPlace>, held: RowPlace, top: Float): Int {
        val below = rows.filter { it.index > held.index }.takeWhile { top + held.height > it.middle }
        val above = rows.filter { it.index < held.index }.takeLastWhile { top < it.middle }
        return below.lastOrNull()?.index ?: above.firstOrNull()?.index ?: held.index
    }

    /** How far the list scrolls in a frame of [seconds] while a row is held over its edge: the further over, the faster, up to [most] a second. */
    fun scroll(top: Float, height: Float, start: Float, end: Float, seconds: Float, most: Float): Float {
        val over = if (top < start) top - start else if (top + height > end) top + height - end else return 0f
        return (over / (height / 2)).coerceIn(-1f, 1f) * most * seconds
    }
}
