package com.plainbrowser.ui.designsystem.compose

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.PlainColor
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.TextStyle
import kotlin.math.sign
import kotlinx.coroutines.launch

/** What a row does when it is swiped, or when its button is tapped. TalkBack has it among the row's actions. */
class SwipeAction(val name: String, val ground: PlainColor, val action: () -> Unit)

/** The one row of a list that stands open. */
class SwipedRows {
    internal var open by mutableStateOf<Any?>(null)
    fun close() { open = null }
}

/**
 * A [CardRow] that a finger moves sideways to what lies behind it: a button, and past most of the row the lift does it at once.
 *
 * @param key the row's own in its list
 * @param start behind its leading side, [end] behind its trailing one
 */
@Composable fun SwipeRow(
    key: Any, rows: SwipedRows, place: CardPlace, modifier: Modifier = Modifier, start: SwipeAction? = null, end: SwipeAction? = null, content: @Composable () -> Unit,
) {
    val isMirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
    val at = remember(key) { Animatable(0f) }
    var width by remember { mutableFloatStateOf(0f) }
    var button by remember { mutableFloatStateOf(0f) }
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

    val names = listOfNotNull(start, end)
    Box(
        modifier.fillMaxWidth().clip(cardShape(place)).onSizeChanged { width = it.width.toFloat() }
            .semantics { customActions = names.map { CustomAccessibilityAction(it.name) { it.action(); true } } }
            // Before the row's own gesture, which hears of a lift but not of its time.
            .then(if (names.isEmpty()) Modifier else Modifier.pointerInput(at) {
                awaitPointerEventScope { while (true) eventAt[0] = awaitPointerEvent(PointerEventPass.Initial).changes.maxOf { it.uptimeMillis } }
            }.pointerInput(at, isMirrored) {
                val speed = VelocityTracker()
                val turn = if (isMirrored) -1 else 1
                var place = 0f
                var isHeld = false
                var movedAt = 0L
                fun goes(to: Float) { moves.launch { val _ = at.animateTo(to, settle) } }
                fun goesBack() {
                    rows.close()
                    goes(0f)
                }
                // It tells a lift from a gesture that Android took away: only a lift may act.
                detectHorizontalDragGestures(
                    onDragStart = {
                        speed.resetTracking()
                        place = at.value
                        isHeld = !taken.isWaiting
                        if (isHeld && rows.open != key) rows.open = key
                    },
                    onDragCancel = { if (isHeld) goesBack() },
                    onDragEnd = {
                        // A finger that rested has no speed, whatever its last move had.
                        val now = if (eventAt[0] - movedAt > RESTS) 0f else speed.calculateVelocity().x * turn
                        if (isHeld) when (SwipeRules.rest(place, now, width, button)) {
                            SwipeRest.Closed -> goesBack()
                            SwipeRest.Open -> goes(button * place.sign)
                            SwipeRest.Acts -> (if (place > 0) startNow else endNow)?.let(::act)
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
        if (shown != null) Box(Modifier.matchParentSize().background(shown.ground.color), if (side > 0) Alignment.CenterStart else Alignment.CenterEnd) {
            // The row's own actions say it to TalkBack.
            Box(
                Modifier.fillMaxHeight().widthIn(min = BUTTON.dp).onSizeChanged { button = it.width.toFloat() }.clickable(remember { MutableInteractionSource() }, null) { if (rows.open == key) act(shown) }
                    .clearAndSetSemantics {}.padding(horizontal = Spacing.l.dp),
                Alignment.Center,
            ) { Text(shown.name, style = style(TextStyle.Body, shown.ground).copy(color = Color.White), maxLines = 1, softWrap = false) }
        }
        Box(Modifier.graphicsLayer { translationX = if (isMirrored) -at.value else at.value }) {
            content()
            // An open row takes a tap to close, and not to open its page.
            if (shown != null) Box(Modifier.matchParentSize().clickable(remember { MutableInteractionSource() }, null) { rows.close() }.clearAndSetSemantics {})
        }
    }
}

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

/** The narrowest button behind a row, in dp. */
private const val BUTTON = 74f
