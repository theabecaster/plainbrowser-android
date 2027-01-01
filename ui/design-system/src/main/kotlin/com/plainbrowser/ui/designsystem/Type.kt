package com.plainbrowser.ui.designsystem

import android.graphics.Typeface
import android.util.TypedValue
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * The type sizes: the iPhone's text styles at its usual setting, one point to one sp, in the phone's own sans (docs/plan/03, 2.5 item 6). Android's
 * font size, which runs to 200%, scales them.
 */
enum class TextStyle(val sp: Float, val weight: Int = REGULAR) {
    LargeTitle(34f),
    Title1(28f),
    Title2(22f),
    Title3(20f),
    Headline(17f, SEMIBOLD),
    Body(17f),
    Callout(16f),
    Subheadline(15f),
    Footnote(13f),
    Caption1(12f),
    Caption2(11f),
}

private const val REGULAR = 400
private const val MEDIUM = 500
private const val SEMIBOLD = 600

/** Android keeps the faces it has made, so this is cheap to ask again. */
val TextStyle.typeface: Typeface get() = Typeface.create(Typeface.DEFAULT, weight, false)

/** Without the room Android adds above and below a line for old fonts: Compose adds none either, so a line is as high in both. */
fun TextView.setTextStyle(style: TextStyle) {
    includeFontPadding = false
    setTextSize(TypedValue.COMPLEX_UNIT_SP, style.sp)
    typeface = style.typeface
}

/** For words on a card of the menus' glass: their lines are as far apart as in the iPhone's alerts. */
internal fun TextView.setCardStyle(style: TextStyle) {
    setTextStyle(style)
    lineHeight = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, if (style == TextStyle.Subheadline) 20f else 22f, resources.displayMetrics).roundToInt()
}

/** An answer on such a card. Only the main one, in the accent's colour, is as strong as a title. */
internal fun TextView.setAnswerStyle(isMain: Boolean = false) {
    setCardStyle(TextStyle.Headline)
    if (!isMain) typeface = Typeface.create(Typeface.DEFAULT, MEDIUM, false)
}
