package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.FixedChoices
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Where a toast's words and button stand on its paper, and how big that is, in pixels (`layoutPaper` in DesignSystem/Toast.swift). First [plan], which
 * gives the words their room, then [place] with the size they took.
 */
internal class ToastLayout(private val density: Float) {
    private var room = 0f
    private var hasText = false
    private var hasButton = false
    private var stacks = false
    private var chrome = 0f
    private var ownButtonWidth = 0f
    private var ownButtonHeight = 0f

    /** The most that the words may take across. */
    var textRoom = 0f; private set
    var width = 0f; private set
    var height = 0f; private set
    var corner = 0f; private set
    var textLeft = 0f; private set
    var textHeight = 0f; private set
    var buttonLeft = 0f; private set
    var buttonTop = 0f; private set
    var buttonWidth = 0f; private set
    var buttonHeight = 0f; private set
    /** How far past the paper a finger still meets the button, above and below. */
    var reach = 0f; private set
    /** The same to each side, for a button that is a glyph alone. */
    var reachAcross = 0f; private set
    /** What the button is wider than its glyph and words need, on each of its sides: they stand together in its middle, the glyph beside the words. */
    var aside = 0f; private set

    /** The words begin at the side only where a button stands beside them. */
    val isCentered get() = !isBeside
    private val isBeside get() = hasText && hasButton && !stacks

    /**
     * @param textWidth of the words on one line
     * @param stacks whether the text is of the largest sizes. A button that leaves the words too little room stands under them at every size.
     */
    fun plan(room: Float, hasText: Boolean, textWidth: Float, buttonWidth: Float, buttonHeight: Float, hasButton: Boolean, stacks: Boolean) {
        this.room = room
        this.hasText = hasText
        this.hasButton = hasButton
        ownButtonWidth = minOf(ceil(buttonWidth), room)
        ownButtonHeight = maxOf(Metrics.controlSize * density, ceil(buttonHeight))
        val side = Spacing.l * density
        val beside = room - side - Spacing.xs * 2 * density - ownButtonWidth
        this.stacks = hasText && hasButton && (stacks || beside < minOf(ceil(textWidth), LEAST_WORDS * density))
        chrome = side + if (isBeside) Spacing.xs * 2 * density + ownButtonWidth else side
        textRoom = maxOf(1f, floor(room - chrome))
    }

    fun place(textWidth: Float, textHeight: Float, isFromTheRight: Boolean) {
        val words = ceil(textWidth)
        this.textHeight = maxOf(Metrics.controlSize * density, ceil(textHeight) + Spacing.s * 2 * density)
        width = when {
            !hasText -> ownButtonWidth
            stacks -> maxOf(words + chrome, ownButtonWidth)
            else -> words + chrome
        }
        height = when {
            !hasText -> ownButtonHeight
            stacks -> this.textHeight + ownButtonHeight - Spacing.s * density
            isBeside -> maxOf(this.textHeight, ownButtonHeight)
            else -> this.textHeight
        }
        corner = minOf(height, (Metrics.controlSize + Spacing.s) * density) / 2
        if (!stacks) this.textHeight = height
        val side = Spacing.l * density
        val edge = Spacing.xs * density
        textLeft = when {
            !isBeside -> (width - words) / 2
            isFromTheRight -> width - side - words
            else -> side
        }
        buttonHeight = if (stacks) ownButtonHeight else height
        buttonWidth = if (isBeside) ownButtonWidth else width
        buttonTop = height - buttonHeight
        buttonLeft = if (!isBeside) 0f else if (isFromTheRight) edge else width - edge - ownButtonWidth
        reach = maxOf(0f, (Metrics.tapTarget * density - buttonHeight) / 2)
        reachAcross = maxOf(0f, (Metrics.tapTarget * density - buttonWidth) / 2)
        aside = (buttonWidth - ownButtonWidth) / 2 + reachAcross
    }

    companion object {
        /** In dp. Words that need more than this get at least this beside a button. */
        private const val LEAST_WORDS = 88f

        /** What a glyph's box of [side] pixels leaves empty on each side of its ink, which an SF Symbol does not have: 4 of Material's 24. */
        fun bearing(side: Int) = (side * 4f / 24).roundToInt()

        /** The paper's most width over a place [across] pixels wide: that less the margins, and no more than a line one can read. */
        fun room(across: Float, density: Float) = (across - Spacing.l * 2 * density).coerceIn(0f, FixedChoices.toastWidth.toFloat() * density)

        /** Past two lines of [line] a sentence gives way to its shorter form. */
        fun isTooLong(height: Float, line: Float) = height > line * 2 + 1
    }
}

/** A finger that sends a toast away: down, and further down than across. */
internal object ToastSwipe {
    /** In dp. Enough to be meant, and little enough to end above the edge of the screen, whose own gestures begin there. */
    private const val FAR = 24f

    fun isAway(across: Float, down: Float, density: Float) = down >= FAR * density && down > abs(across)
}

/**
 * Whether body text of 15 sp that is drawn [textPixels] high is of the largest sizes: beside a button its words had a word a line. They begin where the
 * iPhone's accessibility sizes do, with 25 for 15.
 */
internal fun isLargestText(textPixels: Float, density: Float) = textPixels / density >= LARGEST_FROM

private const val LARGEST_FROM = 25f
