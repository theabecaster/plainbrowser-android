package com.plainbrowser.ui.designsystem.compose

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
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
 * @property asks it brings a question. The row goes back first: the question's glass keeps what lay behind it as it came
 */
class SwipeAction(val name: String, val ground: PlainColor, val glyph: Glyph? = null, val asks: Boolean = false, val action: () -> Unit)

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
    /** One that has left the list is not open when it comes back. */
    fun keep(keys: Collection<Any>) { if (open?.let { it !in keys } == true) close() }
    /** Opens a row to the button behind its end, without a finger on it. */
    fun show(key: Any) {
        open = key
        shown = key
    }
}

/**
 * A [CardRow] that a finger moves sideways to what lies behind it: a button, and past a part of the row ([SwipeRules]) the lift does it at once.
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
    var high by remember { mutableIntStateOf(0) }
    /** The width of the button that was laid out last, and its side: that of the other one says nothing. */
    var button by remember { mutableFloatStateOf(0f) }
    var buttonSide by remember { mutableFloatStateOf(0f) }
    suspend fun buttonAt(side: Float): Float {
        while ((button == 0f || buttonSide != side) && rows.open == key) withFrameNanos { }
        return button
    }
    val moves = rememberCoroutineScope()
    val settleSpec = remember { Motion.content.spec(0.5f) }
    /** 1 shows [start], -1 [end]. The row's place itself is read while drawing alone. */
    val side by remember(at) { derivedStateOf { at.value.sign } }
    val shown = if (side > 0) start else if (side < 0) end else null
    val startNow by rememberUpdatedState(start)
    val endNow by rememberUpdatedState(end)

    /** A finger is on the row, and has not let it go yet. */
    var isPulled by remember(key) { mutableStateOf(false) }
    val comesAt = with(LocalDensity.current) { SwipeRules.COMES_AT.dp.toPx() }
    /** How much of the button is there. It comes in its own time, and not with the finger's way. */
    val there = remember(key) { Animatable(0f) }
    val isThere by remember(at, comesAt) { derivedStateOf { rows.open == key && (!isPulled || abs(at.value) >= comesAt) } }
    LaunchedEffect(there, isThere) { val _ = there.animateTo(if (isThere) 1f else 0f, Motion.content.spec(0.01f)) }

    /** The word of the button at the end goes to the row's side: now the lift deletes. */
    val isPastTheEnd by remember(at) { derivedStateOf { at.value < 0 && SwipeRules.isPast(at.value, width, if (buttonSide < 0) button else 0f) } }

    val taken = remember(key) { TakenAction() }
    val heard = remember { arrayOfNulls<PointerEvent>(1) }
    // The list may take the row away while it still moves, or before it began to.
    DisposableEffect(taken) { onDispose(taken::run) }

    fun act(action: SwipeAction) {
        if (taken.isWaiting) return
        taken.take(action.action)
        moves.launch {
            // Whatever ends the motion, a scroll or the end of the row: the action was asked for.
            try {
                val _ = at.animateTo(if (action.asks) 0f else width * at.value.sign, settleSpec)
            } finally {
                taken.run()
                // A row that stays goes back to its place.
                if (rows.open == key) rows.close()
            }
        }
    }

    fun goesBack() {
        rows.close()
        moves.launch { val _ = at.animateTo(0f, settleSpec) }
    }

    LaunchedEffect(at, rows.open) { if (rows.open != key && at.value != 0f) { val _ = at.animateTo(0f, settleSpec) } }

    LaunchedEffect(at, rows.shown) {
        if (rows.shown != key) return@LaunchedEffect
        // Not in this effect: what it takes back here starts it anew, and that would end the wait.
        rows.shown = null
        moves.launch {
            // The button is made as the row leaves its place, and is as wide as its word.
            button = 0f
            at.snapTo(-1f)
            val wide = buttonAt(-1f)
            if (rows.open == key) { val _ = at.animateTo(-wide, settleSpec) }
        }
    }

    val names = listOfNotNull(start, end)
    Box(
        modifier.fillMaxWidth().onSizeChanged {
            // The pull was made on a row of another width: where its lines lie now, the finger never went.
            if (isPulled && it.width.toFloat() != width) {
                isPulled = false
                goesBack()
            }
            width = it.width.toFloat()
            high = it.height
        }.semantics { customActions = names.map { CustomAccessibilityAction(it.name) { it.action(); true } } }
            // Before the row's own gesture, which hears of a lift but not of its time and place.
            .then(if (!isSwiped || names.isEmpty()) Modifier else Modifier.pointerInput(at) {
                awaitPointerEventScope { while (true) heard[0] = awaitPointerEvent(PointerEventPass.Initial) }
            }.pointerInput(at, isMirrored) {
                val speed = VelocityTracker()
                val turn = if (isMirrored) -1 else 1
                var pulled = 0f
                var place = 0f
                var wasShut = true
                var movedAt = 0L
                var rests: Job? = null
                fun goes(finger: PointerInputChange, by: Float) {
                    pulled += by * turn
                    for (past in finger.historical) speed.addPosition(past.uptimeMillis, Offset(pulled + (past.position.x - finger.position.x) * turn, 0f))
                    speed.addPosition(finger.uptimeMillis, Offset(pulled, 0f))
                    place = SwipeRules.held(pulled, width, if (buttonSide > 0) button else 0f, density, startNow != null, endNow != null)
                    val now = place
                    moves.launch { at.snapTo(now) }
                }
                // It tells a lift from a gesture that Android took away: only a lift may act.
                detectHorizontalDragGestures(
                    onDragStart = {
                        speed.resetTracking()
                        rests?.cancel()
                        if (at.value == 0f) button = 0f
                        place = at.value
                        pulled = place
                        wasShut = rows.open != key
                        isPulled = !taken.isWaiting
                        if (isPulled && rows.open != key) rows.open = key
                    },
                    onDragCancel = {
                        if (isPulled) goesBack()
                        isPulled = false
                    },
                    onDragEnd = {
                        val lift = heard[0]?.changes?.lastOrNull { it.changedToUpIgnoreConsumed() }
                        val by = lift?.run { position.x - previousPosition.x } ?: 0f
                        if (isPulled && lift != null && by != 0f) goes(lift, by)
                        // A finger that rested has no speed, whatever its last move had.
                        val now = if (lift != null && lift.uptimeMillis - movedAt > RESTS) 0f else speed.calculateVelocity().x
                        val end = place
                        val across = width
                        val wasPulled = isPulled
                        isPulled = false
                        when {
                            !wasPulled -> Unit
                            end == 0f -> goesBack()
                            // The button that it goes to may not be laid out yet, after a quick finger.
                            else -> rests = moves.launch {
                                val wide = buttonAt(end.sign)
                                if (rows.open != key) return@launch
                                if (width != across) return@launch goesBack()
                                when (if (wasShut) SwipeRules.rest(end, now, width, wide, SwipeRules.OPENS_FROM * density) else SwipeRules.rest(end, now, width, wide)) {
                                    SwipeRest.Acts -> (if (end > 0) startNow else endNow)?.let(::act)
                                    SwipeRest.Open -> { val _ = at.animateTo(wide * end.sign, settleSpec) }
                                    SwipeRest.Closed -> goesBack()
                                }
                            }
                        }
                    },
                ) { finger, by ->
                    movedAt = finger.uptimeMillis
                    if (isPulled) goes(finger, by)
                }
            }),
    ) {
        if (shown != null) Box(Modifier.matchParentSize(), if (side > 0) Alignment.CenterStart else Alignment.CenterEnd) {
            val here = side
            SwipeButton(
                shown, with(LocalDensity.current) { high.toDp() }, isPastTheEnd,
                Modifier.fillMaxHeight().graphicsLayer {
                    alpha = there.value.coerceIn(0f, 1f)
                    scaleX = there.value
                    scaleY = there.value
                }.layout { measured, room ->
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

/**
 * The iPhone's: it lies on the sheet's paper, with a gap to the card's side and to the row. Its words grow less than the row's, and its sign does not.
 *
 * @param high the row's height
 * @param isAtFront a word without a sign stands at the row's side, and not in the middle
 */
@Composable private fun SwipeButton(action: SwipeAction, high: Dp, isAtFront: Boolean, modifier: Modifier) {
    val front by animateFloatAsState(if (isAtFront) 1f else 0f, Motion.quick.spec())
    val density = LocalDensity.current
    val inside = modifier.padding(horizontal = GAP.dp, vertical = UPRIGHT.dp)
    CompositionLocalProvider(LocalDensity provides remember(density) { headerDensity(density, WORD_MOST, TextStyle.Footnote.sp) }) {
        val glyph = action.glyph
        if (glyph == null) Box(inside, Alignment.Center, propagateMinConstraints = true) {
            val box = (high - (2 * UPRIGHT).dp).coerceAtMost(HIGHEST.dp)
            val inset = INSET.dp + ((box - INSET_FROM.dp) / 2).coerceAtLeast(0.dp)
            Box(Modifier.wrapContentHeight().height(box).clip(RoundedCornerShape(CORNER.dp)).background(action.ground.color).padding(horizontal = inset), BiasAlignment(-front, 0f)) {
                Text(action.name, Modifier.offset(x = ((AT_FRONT - INSET) * front).dp), style = style(TextStyle.Footnote, action.ground).copy(color = Color.White), maxLines = 1, softWrap = false)
            }
        }
        // Dark on the accent, by day and by night.
        val sign = if (LocalLook.current.isPrivate) Palette.coalDeep else Palette.galleryModeInk
        if (glyph != null) Column(inside, Arrangement.spacedBy(UNDER.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Box(
                Modifier.weight(1f, fill = false).heightIn(max = CAPSULE_HIGHEST.dp).fillMaxHeight().fillMaxWidth().widthIn(min = CAPSULE_WIDTH.dp).clip(CircleShape).background(action.ground.color),
                Alignment.Center,
            ) { PlainGlyph(glyph, GlyphSize.Swiped, null, color = sign.color) }
            Text(action.name, style = style(TextStyle.Footnote, Palette.textSecondary).asHigh(), maxLines = 1, softWrap = false)
        }
    }
}

/** In dp, from the iPhone's pictures: a button to the card's side and to the row, and to the row's upper and lower edge. */
private const val GAP = 10f
private const val UPRIGHT = 4f
private const val CORNER = 16f
/** Beside the word, in a box of [INSET_FROM] or less. A higher one has half of what it is higher on each side more. */
private const val INSET = 12.5f
private const val INSET_FROM = 60f
/** From the button's edge to a word at its front. */
private const val AT_FRONT = 17f
private const val HIGHEST = 80f
private const val CAPSULE_WIDTH = 60f
private const val CAPSULE_HIGHEST = 50f
private const val UNDER = 4f
/** As large as the button's words grow with the phone's text size. */
internal const val WORD_MOST = 16.5f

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
