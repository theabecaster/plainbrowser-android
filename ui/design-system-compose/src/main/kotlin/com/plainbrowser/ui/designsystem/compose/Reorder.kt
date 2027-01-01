package com.plainbrowser.ui.designsystem.compose

import androidx.compose.animation.core.animate
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.plainbrowser.ui.designsystem.Metrics
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.isLargestText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The row of a list that a finger has by its [ReorderHandle], and where it is. */
class Reorder internal constructor(private val list: LazyListState, private val scope: CoroutineScope, private val most: Float, private val moved: (Any, Int) -> Unit, private val dropped: (Any) -> Unit, private val left: () -> Unit) {
    /** The held row's key. It stays a moment longer, until the row lies in its place. */
    internal var held by mutableStateOf<Any?>(null)
        private set
    /** Its top in the list's own pixels. */
    private var top by mutableFloatStateOf(0f)
    private var works: Job? = null
    /** The row that a finger is on. A second finger on another handle moves nothing. */
    private var finger: Any? = null

    private fun row(key: Any?) = list.layoutInfo.visibleItemsInfo.find { it.key == key }
    /** How far the row is drawn from where the list has it. */
    internal fun off(key: Any): Float = if (key != held) 0f else row(key)?.let { top - it.offset } ?: 0f

    internal fun begin(key: Any) {
        if (finger != null) return
        val row = row(key) ?: return
        works?.cancel()
        finger = key
        held = key
        top = row.offset.toFloat()
        works = scope.launch {
            var last = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                val info = list.layoutInfo
                val height = row(key)?.size ?: break
                val by = ReorderRules.scroll(top, height.toFloat(), 0f, (info.viewportEndOffset - info.afterContentPadding).toFloat(), (now - last) / 1e9f, most)
                last = now
                if (by != 0f && list.scrollBy(by) != 0f) settle(key)
            }
        }
    }

    internal fun drag(key: Any, by: Float) {
        if (key != finger) return
        top += by
        settle(key)
    }

    private fun settle(key: Any) {
        val rows = list.layoutInfo.visibleItemsInfo.map { RowPlace(it.index, it.offset.toFloat(), it.size.toFloat()) }
        val mine = row(key)?.let { mine -> rows.first { it.index == mine.index } } ?: return
        val to = ReorderRules.place(rows, mine, top)
        if (to == mine.index) return
        // The list keeps its first row in sight, and would scroll along with it.
        if (list.firstVisibleItemIndex == mine.index || list.firstVisibleItemIndex == to) list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        moved(key, to)
    }

    /** @param isLifted false: Android took the finger away, and the row goes back to where it was */
    internal fun end(key: Any, isLifted: Boolean) {
        if (key != finger) return
        finger = null
        works?.cancel()
        if (isLifted) dropped(key) else left()
        works = scope.launch {
            animate(off(key), 0f, animationSpec = Motion.reflow.spec(0.5f)) { off, _ -> row(key)?.let { top = it.offset + off } }
            held = null
        }
    }
}

/**
 * @param moved the held row takes this place among the rows on the screen
 * @param dropped the finger has let go: that place is the row's now
 * @param left nobody let go: the rows stand again as before
 */
@Composable fun rememberReorder(list: LazyListState, moved: (Any, Int) -> Unit, dropped: (Any) -> Unit, left: () -> Unit): Reorder {
    val scope = rememberCoroutineScope()
    val movedNow by rememberUpdatedState(moved)
    val droppedNow by rememberUpdatedState(dropped)
    val leftNow by rememberUpdatedState(left)
    val most = with(LocalDensity.current) { 900.dp.toPx() }
    return remember(list, scope, most) { Reorder(list, scope, most, { key, to -> movedNow(key, to) }, { droppedNow(it) }, { leftNow() }) }
}

/** Draws the row where the finger has it, over the others. [others]: how these make room. */
@Composable fun Modifier.reorders(key: Any, reorder: Reorder, others: Modifier): Modifier =
    if (reorder.held == key) zIndex(1f).graphicsLayer { translationY = reorder.off(key) } else then(others)

/** Three lines at the row's end that a finger moves it by. TalkBack moves the row by its actions. */
@Composable fun ReorderHandle(key: Any, reorder: Reorder, modifier: Modifier = Modifier) {
    val color = Palette.textTertiary.color
    val body = bodyText()
    val isLargest = isLargestText(LocalResources.current)
    val scale = EditSigns.scale(body, isLargest)
    val thickness = 1.4f * EditSigns.line(body, isLargest)
    // A handle that goes under its finger, with its row or with the editing, hears no end.
    DisposableEffect(key, reorder) { onDispose { reorder.end(key, isLifted = false) } }
    /** Compose tells a drag's end alike for a lift and for a gesture that Android took away: only the latter's last event comes consumed. */
    val isTaken = remember(key) { booleanArrayOf(false) }
    Box(
        // A finger has all of it, and the row is no higher for it.
        modifier.layout { part, limits ->
            val whole = part.measure(limits)
            val height = minOf(whole.height, (LINES * scale).dp.roundToPx())
            layout(whole.width, height) { whole.place(0, (height - whole.height) / 2) }
        }.size(Metrics.tapTarget.dp).pointerInput(isTaken) {
            awaitPointerEventScope { while (true) isTaken[0] = awaitPointerEvent(PointerEventPass.Initial).changes.all { !it.pressed && it.isConsumed } }
        }.draggable(
            rememberDraggableState { reorder.drag(key, it) }, Orientation.Vertical, startDragImmediately = true,
            onDragStarted = { reorder.begin(key) }, onDragStopped = { reorder.end(key, isLifted = !isTaken[0]) },
        ).clearAndSetSemantics {},
        Alignment.CenterEnd,
    ) {
        Canvas(Modifier.size((21.6f * scale).dp, (LINES * scale).dp)) {
            val thick = thickness.dp.toPx()
            for (line in 0..2) {
                val y = thick / 2 + line * (size.height - thick) / 2
                drawLine(color, Offset(thick / 2, y), Offset(size.width - thick / 2, y), thick, StrokeCap.Round)
            }
        }
    }
}

@Composable private fun bodyText() = with(LocalDensity.current) { TextStyle.Body.sp.sp.toDp().value }

/** How wide [MinusMark] is, in dp: it grows with the text. */
@Composable fun minusWidth(): Float = 22 * EditSigns.scale(bodyText(), isLargestText(LocalResources.current))

/** The red minus before a row that is being edited. */
@Composable fun MinusMark(modifier: Modifier = Modifier) {
    val ground = Palette.destructive.color
    Canvas(modifier.size(minusWidth().dp)) {
        drawCircle(ground)
        val thick = size.width * 0.08f
        drawLine(Color.White, Offset(size.width * 0.27f, size.height / 2), Offset(size.width * 0.73f, size.height / 2), thick, StrokeCap.Round)
    }
}

/** How high the handle's three lines are together at the usual text size, in dp. */
private const val LINES = 11
