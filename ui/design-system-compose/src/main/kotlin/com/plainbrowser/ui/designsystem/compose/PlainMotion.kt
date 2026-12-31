package com.plainbrowser.ui.designsystem.compose

import android.view.View
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalView
import com.plainbrowser.ui.designsystem.Curve
import com.plainbrowser.ui.designsystem.DisplayClock
import com.plainbrowser.ui.designsystem.FrameClock
import com.plainbrowser.ui.designsystem.MotionPolicy
import com.plainbrowser.ui.designsystem.MotionStage
import com.plainbrowser.ui.designsystem.Spring
import com.plainbrowser.ui.designsystem.SpringDriver
import com.plainbrowser.ui.designsystem.ViewStage
import com.plainbrowser.ui.designsystem.followReduceMotion
import com.plainbrowser.ui.designsystem.moveOrCrossfade
import kotlin.time.Duration

// Plain's motion in Compose: the numbers of `Motion` and nothing of Material's. A move that a finger takes hold of, or that several parts follow,
// runs on a SpringDriver and [rememberMotionStage]; a change of a screen that is seldom seen may use Compose's own animations with [spec].

/** This spring for Compose's own animations. [visibleFrom]: the difference that still shows, half a dp for a place; Compose's own guess otherwise. */
fun <T> Spring.spec(visibleFrom: T? = null): SpringSpec<T> = spring(dampingRatio = damping.toFloat(), stiffness = stiffness.toFloat(), visibilityThreshold = visibleFrom)

/** A change along this curve for Compose's own animations. */
fun <T> Curve.spec(duration: Duration, delay: Duration = Duration.ZERO): TweenSpec<T> =
    tween(duration.inWholeMilliseconds.toInt(), delay.inWholeMilliseconds.toInt(), Easing { at(it.toDouble()).toFloat() })

/**
 * Makes a change of state that moves things. Where the person asked for less movement, Compose's own animations jump to their end, and this shows
 * the change as a crossfade of the screen it stands in, as `crossfadesUnderReduceMotion` on the iPhone. Call it where the state is changed, in the tap.
 */
@Composable fun rememberMove(): ((() -> Unit) -> Unit) {
    val view = LocalView.current
    return remember(view) { { change -> view.moveOrCrossfade(change) } }
}

/** Whether the person asked for less movement, also when that changes while the screen is open: for a loop, which stands still then. */
@Composable fun rememberReducesMotion(): Boolean {
    val view = LocalView.current
    var reduces by remember(view) { mutableStateOf(MotionPolicy.reduces) }
    DisposableEffect(view) {
        val end = view.followReduceMotion { reduces = it }
        onDispose { end() }
    }
    return reduces
}

/** What a [SpringDriver] moves in Compose: one part of the screen, the one with [movesOn]. */
@Composable fun rememberMotionStage(clock: FrameClock = DisplayClock): ComposeStage {
    val view = LocalView.current
    val layer = rememberGraphicsLayer()
    val stage = remember(view, layer, clock) { ComposeStage(view.parent as? View ?: view, layer, clock) }
    DisposableEffect(stage) {
        stage.isThere = true
        onDispose { stage.isThere = false }
    }
    return stage
}

/**
 * The driver sets the values in `onFrame`, as it does those of a View, and a frame costs the same: a property of a layer is written, and no object is made. No
 * state changes, so nothing is composed, laid out or drawn again.
 *
 * Compose finds what a finger touches by the layer of the usual kind, and not by this one. So at rest the values stand in a usual one; a state says when a
 * motion begins and ends, and nothing in between. While it moves, touches go where the part is laid out. And at rest each new value is a change of
 * state. So what a finger holds or catches is a View, not Compose (docs/decisions.md, 2026-12-28).
 */
class ComposeStage internal constructor(private val host: View, internal val layer: GraphicsLayer, override val clock: FrameClock) : MotionStage {
    // The view around Compose's own: Compose sets the rate of its own view itself.
    private val views = ViewStage(host, host, clock = clock)
    private var running = 0
    private var atRest by mutableIntStateOf(0)
    internal var isThere = true
    /** Whether a motion runs on it. */
    var isMoving by mutableStateOf(false)
        private set

    /** In pixels. */
    var translationX = 0f
        set(value) { field = value; if (running > 0) layer.translationX = value else settle() }
    var translationY = 0f
        set(value) { field = value; if (running > 0) layer.translationY = value else settle() }
    /** Of both sides, about the middle. */
    var scale = 1f
        set(value) {
            field = value
            if (running > 0) {
                layer.scaleX = value
                layer.scaleY = value
            } else settle()
        }
    var rotation = 0f
        set(value) { field = value; if (running > 0) layer.rotationZ = value else settle() }
    var alpha = 1f
        set(value) { field = value; if (running > 0) layer.alpha = value else settle() }

    override val isShown get() = isThere && views.isShown
    override val reducesMotion get() = views.reducesMotion

    override fun began() {
        views.began()
        if (running++ > 0) return
        setLayer(translationX, translationY, scale, rotation, alpha)
        isMoving = true
        // Now, and not after this frame: for a frame both layers would move the part, or none.
        Snapshot.sendApplyNotifications()
        host.invalidate()
    }

    override fun ended() {
        views.ended()
        if (--running > 0) return
        setLayer(0f, 0f, 1f, 0f, 1f)
        isMoving = false
        settle()
    }

    /** The layer has its new values, and Android is told to show them. Drawing the host again is one command, and counts as its vote. */
    override fun framed() { if (running > 0) host.invalidate() }

    private fun settle() {
        atRest++
        Snapshot.sendApplyNotifications()
    }

    private fun setLayer(x: Float, y: Float, scale: Float, rotation: Float, alpha: Float) {
        layer.translationX = x
        layer.translationY = y
        layer.scaleX = scale
        layer.scaleY = scale
        layer.rotationZ = rotation
        layer.alpha = alpha
    }

    internal fun GraphicsLayerScope.rest() {
        if (isMoving || atRest < 0) return
        translationX = this@ComposeStage.translationX
        translationY = this@ComposeStage.translationY
        scaleX = scale
        scaleY = scale
        rotationZ = rotation
        alpha = this@ComposeStage.alpha
    }
}

/** On the part that moves on [stage], and on one part alone. */
fun Modifier.movesOn(stage: ComposeStage): Modifier = graphicsLayer { with(stage) { rest() } }.layout { content, constraints ->
    val placed = content.measure(constraints)
    layout(placed.width, placed.height) { placed.placeWithLayer(0, 0, stage.layer) }
}
