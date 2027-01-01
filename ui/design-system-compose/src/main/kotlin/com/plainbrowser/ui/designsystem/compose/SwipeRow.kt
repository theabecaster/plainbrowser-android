package com.plainbrowser.ui.designsystem.compose

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PlainColor
import com.plainbrowser.ui.designsystem.TextStyle
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * What a row does when it is swiped, or when its button is tapped. TalkBack has it among the row's actions.
 *
 * @property glyph stands on the button, and the name under it
 */
class SwipeAction(val name: String, val ground: PlainColor, val glyph: Glyph? = null, val action: () -> Unit)

/** What a [CardRow] is told by the [SwipeRow] it lies in, which has the card's corners: they stay where they are while the row moves. */
internal enum class SwipedPart {
    InItsCard,
    /** It or the row under it stands open: no line between them. */
    Apart,
}

internal val LocalSwipedPart = compositionLocalOf<SwipedPart?> { null }

/** The one row of a list that stands open. */
class SwipedRows {
    internal var open by mutableStateOf<Any?>(null)
    internal var shown by mutableStateOf<Any?>(null)
    fun close() {
        open = null
        shown = null
    }
    /** Opens a row to the button behind its end, without a finger on it. */
    fun show(key: Any) {
        open = key
        shown = key
    }
}

/**
 * A [CardRow] that a finger moves sideways to what lies behind it: a button, and past most of the row the lift does it at once.
 *
 * @param key the row's own in its list
 * @param next the key of the row under it in the same card, which takes the line between them away while it stands open
 * @param start behind its leading side, [end] behind its trailing one
 * @param isSwiped false: no finger moves it, and only [SwipedRows.show] opens it
 */
@Composable fun SwipeRow(
    key: Any, rows: SwipedRows, place: CardPlace, modifier: Modifier = Modifier, next: Any? = null, start: SwipeAction? = null, end: SwipeAction? = null,
    isSwiped: Boolean = true, content: @Composable () -> Unit,
) {
    val isMirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
    val at = remember(key) { Animatable(0f) }
    var width by remember { mutableFloatStateOf(0f) }
    /** The width of the button that was laid out last, and its side: that of the other one says nothing. */
    var button by remember { mutableFloatStateOf(0f) }
    var buttonSide by remember { mutableFloatStateOf(0f) }
    suspend fun buttonAt(side: Float): Float {
        while ((button == 0f || buttonSide != side) && rows.open == key) withFrameNanos { }
        return button
    }
    val moves = rememberCoroutineScope()
    val settle = remember { Motion.content.spec(0.5f) }
    /** 1 shows [start], -1 [end]. The row's place itself is read while drawing alone. */
    val side by remember(at) { derivedStateOf { at.value.sign } }
    val shown = if (side > 0) start else if (side < 0) end else null
    val startNow by rememberUpdatedState(start)
    val endNow by rememberUpdatedState(end)

    val taken = remember(key) { TakenAction() }
    val eventAt = remember { longArrayOf(0) }
    // The list may take the row away while it still moves, or before it began to.
    DisposableEffect(taken) { onDispose(taken::run) }

    fun act(action: SwipeAction) {
        if (taken.isWaiting) return
        taken.take(action.action)
        moves.launch {
            // Whatever ends the motion, a scroll or the end of the row: the action was asked for.
            try {
                val _ = at.animateTo(width * at.value.sign, settle)
            } finally {
                taken.run()
                // A row that stays goes back to its place.
                if (rows.open == key) rows.close()
            }
        }
    }

    LaunchedEffect(at, rows.open) { if (rows.open != key && at.value != 0f) { val _ = at.animateTo(0f, settle) } }

    LaunchedEffect(at, rows.shown) {
        if (rows.shown != key) return@LaunchedEffect
        // Not in this effect: what it takes back here starts it anew, and that would end the wait.
        rows.shown = null
        moves.launch {
            // The button is made as the row leaves its place, and is as wide as its word.
            button = 0f
            at.snapTo(-1f)
            val wide = buttonAt(-1f)
            if (rows.open == key) { val _ = at.animateTo(-wide, settle) }
        }
    }

    val names = listOfNotNull(start, end)
    Box(
        modifier.fillMaxWidth().onSizeChanged { width = it.width.toFloat() }
            .semantics { customActions = names.map { CustomAccessibilityAction(it.name) { it.action(); true } } }
            // Before the row's own gesture, which hears of a lift but not of its time.
            .then(if (!isSwiped || names.isEmpty()) Modifier else Modifier.pointerInput(at) {
                awaitPointerEventScope { while (true) eventAt[0] = awaitPointerEvent(PointerEventPass.Initial).changes.maxOf { it.uptimeMillis } }
            }.pointerInput(at, isMirrored) {
                val speed = VelocityTracker()
                val turn = if (isMirrored) -1 else 1
                var place = 0f
                var isHeld = false
                var movedAt = 0L
                var rests: Job? = null
                fun goesBack() {
                    rows.close()
                    moves.launch { val _ = at.animateTo(0f, settle) }
                }
                // It tells a lift from a gesture that Android took away: only a lift may act.
                detectHorizontalDragGestures(
                    onDragStart = {
                        speed.resetTracking()
                        rests?.cancel()
                        if (at.value == 0f) button = 0f
                        place = at.value
                        isHeld = !taken.isWaiting
                        if (isHeld && rows.open != key) rows.open = key
                    },
                    onDragCancel = { if (isHeld) goesBack() },
                    onDragEnd = {
                        // A finger that rested has no speed, whatever its last move had.
                        val now = if (eventAt[0] - movedAt > RESTS) 0f else speed.calculateVelocity().x * turn
                        val end = place
                        when {
                            !isHeld -> Unit
                            end == 0f -> goesBack()
                            SwipeRules.acts(end, now, width) -> (if (end > 0) startNow else endNow)?.let(::act)
                            // The button that it goes to may not be laid out yet, after a quick finger.
                            else -> rests = moves.launch {
                                val wide = buttonAt(end.sign)
                                if (rows.open != key) return@launch
                                if (SwipeRules.rest(end, now, width, wide) == SwipeRest.Open) { val _ = at.animateTo(wide * end.sign, settle) } else goesBack()
                            }
                        }
                    },
                ) { finger, by ->
                    speed.addPointerInputChange(finger)
                    movedAt = finger.uptimeMillis
                    if (isHeld) {
                        place = SwipeRules.held(place + by * turn, width, startNow != null, endNow != null)
                        val now = place
                        moves.launch { at.snapTo(now) }
                    }
                }
            }),
    ) {
        if (shown != null) Box(Modifier.matchParentSize(), if (side > 0) Alignment.CenterStart else Alignment.CenterEnd) {
            val here = side
            SwipeButton(
                shown,
                Modifier.fillMaxHeight().layout { measured, room ->
                    val own = measured.maxIntrinsicWidth(room.maxHeight).coerceAtMost(room.maxWidth)
                    button = own.toFloat()
                    buttonSide = here
                    // A row that is pulled on takes the button's inner side along.
                    val wide = abs(at.value).roundToInt().coerceIn(own, room.maxWidth)
                    val placed = measured.measure(room.copy(minWidth = wide, maxWidth = wide))
                    layout(wide, placed.height) { placed.place(0, 0) }
                }.clickable(remember { MutableInteractionSource() }, null, role = Role.Button) { if (rows.open == key) act(shown) },
            )
        }
        Box(Modifier.clip(cardShape(place))) {
            Box(Modifier.graphicsLayer { translationX = if (isMirrored) -at.value else at.value }.then(if (shown == null) Modifier else Modifier.shutsOnATap(rows))) {
                val part = if (rows.open != null && (rows.open == key || rows.open == next)) SwipedPart.Apart else SwipedPart.InItsCard
                CompositionLocalProvider(LocalSwipedPart provides part, content)
            }
        }
    }
}

/**
 * An open row takes a tap to close, and not to open its page. It hears the finger before its content does: a surface over the row would take the row from
 * TalkBack, Switch Access and Voice Access.
 */
private fun Modifier.shutsOnATap(rows: SwipedRows) = pointerInput(rows) {
    awaitEachGesture {
        awaitFirstDown(pass = PointerEventPass.Initial).consume()
        // In the same pass: in the next one it would meet this very touch, find it consumed, and take that for the end of the tap.
        waitForUpOrCancellation(PointerEventPass.Initial)?.let {
            it.consume()
            rows.close()
        }
    }
}

/** The iPhone's: it lies on the sheet's paper, with a gap to the card's side and to the row. */
@Composable private fun SwipeButton(action: SwipeAction, modifier: Modifier) {
    val glyph = action.glyph
    if (glyph == null) {
        Box(
            modifier.padding(horizontal = GAP.dp, vertical = UPRIGHT.dp).clip(RoundedCornerShape(CORNER.dp)).background(action.ground.color).padding(horizontal = INSET.dp),
            Alignment.Center,
        ) { Text(action.name, style = style(TextStyle.Footnote, action.ground).copy(color = Color.White), maxLines = 1, softWrap = false) }
        return
    }
    Column(modifier.padding(horizontal = GAP.dp, vertical = UPRIGHT.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().widthIn(min = CAPSULE_WIDTH.dp).heightIn(min = CAPSULE_HEIGHT.dp).clip(CircleShape).background(action.ground.color), Alignment.Center) {
            PlainGlyph(glyph, GlyphSize.Row, null, color = Palette.ink.color)
        }
        Text(action.name, Modifier.padding(top = UNDER.dp), style = style(TextStyle.Footnote, Palette.textSecondary).asHigh(), maxLines = 1, softWrap = false)
    }
}

/** In dp, from the iPhone's pictures: a button to the card's side and to the row, and to the row's upper and lower edge. */
private const val GAP = 10f
private const val UPRIGHT = 4f
private const val CORNER = 16f
private const val INSET = 12.5f
private const val CAPSULE_WIDTH = 60f
private const val CAPSULE_HEIGHT = 40f
private const val UNDER = 4f

/** What was asked of a row, from the lift or the tap until it has run: once. */
internal class TakenAction {
    private var action: (() -> Unit)? = null
    val isWaiting get() = action != null
    fun take(action: () -> Unit) { this.action = action }
    fun run() {
        val run = action ?: return
        action = null
        run()
    }
}

/** After so many milliseconds without a move a finger rests, as for Android's own lists. */
private const val RESTS = 40L
