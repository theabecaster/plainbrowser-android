package com.plainbrowser.ui.designsystem.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PlainColor
import kotlinx.coroutines.delay

/** Something runs, and nobody knows for how long (`ProgressView`): eight spokes, of which the dark one goes round. TalkBack says it in its own words. */
@Composable fun TurningSign(modifier: Modifier = Modifier, color: PlainColor = Palette.textSecondary) {
    var step by remember { mutableIntStateOf(0) }
    // In steps and not in frames: between two of them the screen rests. It turns also without motion, for it is all that says that something runs.
    LaunchedEffect(Unit) {
        while (true) {
            delay(TurningSpokes.STEP_MILLIS)
            step = (step + 1) % TurningSpokes.STEPS
        }
    }
    val ink = color.color
    Box(
        modifier.size(TurningSpokes.SIZE.dp).progressSemantics().drawBehind {
            val thick = size.width * TurningSpokes.THICK
            val from = Offset(center.x, thick / 2)
            val to = Offset(center.x, size.height * TurningSpokes.LENGTH - thick / 2)
            // Read as it is drawn, so a step lays nothing out.
            for (spoke in 0 until TurningSpokes.COUNT) rotate(360f / TurningSpokes.COUNT * spoke) { drawLine(ink, from, to, thick, StrokeCap.Round, alpha = TurningSpokes.WHOLE * TurningSpokes.strength(spoke, step)) }
        },
    )
}

/** The iPhone's sign, measured: its sizes as parts of its width. */
internal object TurningSpokes {
    const val COUNT = 8
    const val SIZE = 20f
    const val LENGTH = 0.333f
    const val THICK = 0.125f
    /** The strongest spoke, as a part of the colour's own strength. */
    const val WHOLE = 0.85f
    /** One turn: two for each spoke. */
    const val STEPS = 2 * COUNT
    const val STEP_MILLIS = 50L
    private const val FADES = 1f / 12
    private const val FAINTEST = 0.32f

    /** A spoke is whole for its own two steps, then fades with each one, and rests until its next turn. */
    fun strength(spoke: Int, step: Int): Float {
        val since = Math.floorMod(step - 2 * spoke, STEPS)
        return maxOf(FAINTEST, 1f - FADES * maxOf(0, since - 1))
    }
}
