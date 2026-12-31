package com.plainbrowser.spike.sheet

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.compose.PlainGlyph
import com.plainbrowser.ui.designsystem.compose.color
import com.plainbrowser.ui.designsystem.setTextStyle

private val glyphs = listOf(Glyph.Notifications, Glyph.Passport, Glyph.CopyLink, Glyph.Address, Glyph.Card, Glyph.ContentBlocking, Glyph.Translate, Glyph.Reader)

/** A header, a field and rows with a symbol, two lines and a value: 200 of them, or 6 for a sheet as high as its content. */
@Composable fun SheetContent(isTall: Boolean, foot: State<Int>?, isInViews: Boolean, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(62.dp).padding(horizontal = 16.dp), Alignment.Center) {
            Text("A sheet", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text("Done", Modifier.align(Alignment.CenterEnd), Palette.accentOnPaper.color, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        val rows = if (isTall) 200 else 6
        val below = foot?.let { with(LocalDensity.current) { it.value.toDp() } } ?: 0.dp
        val list = if (isInViews) Modifier.nestedScroll(rememberNestedScrollInteropConnection()) else Modifier
        LazyColumn(list.fillMaxWidth(), contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 34.dp + below)) {
            item { Field() }
            items(rows) { Item(it, isLast = it == rows - 1) }
        }
    }
}

@Composable private fun Field() {
    val view = LocalView.current
    val state = rememberTextFieldState()
    Box(
        Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(RoundedCornerShape(50)).background(Palette.ink.color.copy(alpha = 0.07f)).heightIn(min = 40.dp).padding(horizontal = 12.dp)
            .onGloballyPositioned { places ->
                // The sheet moves its view with no word to the content, so the place on the screen is asked for when it is needed.
                fieldPlace = {
                    val at = IntArray(2).also(view::getLocationOnScreen)
                    val inside = if (places.isAttached) places.boundsInRoot().center else Offset.Zero
                    "field x=${(at[0] + inside.x).toInt()} y=${(at[1] + inside.y).toInt()}"
                }
            },
        Alignment.CenterStart,
    ) { BasicTextField(state, Modifier.fillMaxWidth(), textStyle = androidx.compose.ui.text.TextStyle(fontSize = 17.sp, color = Palette.ink.color)) }
}

/** Where the field is on the screen, for the driver's finger. */
var fieldPlace: () -> String = { "field x=0 y=0" }

@Composable private fun Item(at: Int, isLast: Boolean) {
    val shape = when { at == 0 -> RoundedCornerShape(26.dp, 26.dp, 0.dp, 0.dp); isLast -> RoundedCornerShape(0.dp, 0.dp, 26.dp, 26.dp); else -> RoundedCornerShape(0.dp) }
    val first = if (at == 0) Modifier.drawWithContent { drawContent(); Meter.drewContent() } else Modifier
    Row(first.fillMaxWidth().clip(shape).background(Palette.paperCard.color).padding(horizontal = 20.dp, vertical = 8.dp).heightIn(min = 44.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        PlainGlyph(glyphs[at % glyphs.size], GlyphSize.Row, null, Modifier.width(28.dp), Palette.accentOnPaper.color)
        Column(Modifier.weight(1f)) {
            Text("Row $at of the list", fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("example.com/a/page/$at", color = Palette.inkSecondary.color, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text("${at % 24}:15", color = Palette.inkSecondary.color, fontSize = 13.sp)
    }
}

/** What the hidden composition at idle has: the same kinds of parts, other content. */
@Composable fun OtherContent() = SheetContent(isTall = false, foot = null, isInViews = true)

/** The same page in Views: what the page sheet would be, if Compose is too late. */
fun viewContent(context: Context, isTall: Boolean): View {
    val look = Look.of(context)
    val density = context.resources.displayMetrics.density
    fun px(dp: Int) = (dp * density).toInt()
    fun text(words: String, style: TextStyle, color: Int) = TextView(context).apply { text = words; setTextStyle(style); setTextColor(color); maxLines = 1 }
    val rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(px(16), px(16), px(16), px(34)) }
    rows.addView(EditText(context), LinearLayout.LayoutParams(-1, px(48)))
    for (at in 0 until if (isTall) 14 else 6) rows.addView(LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Palette.paperCard[look])
        setPadding(px(20), px(8), px(20), px(8))
        minimumHeight = px(60)
        addView(android.widget.ImageView(context).apply { setImageDrawable(glyphs[at % glyphs.size].load(context, GlyphSize.Row)); setColorFilter(Palette.accentOnPaper[look]) }, LinearLayout.LayoutParams(px(28), px(24)))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(text("Row $at of the list", TextStyle.Body, Palette.ink[look]))
            addView(text("example.com/a/page/$at", TextStyle.Footnote, Palette.inkSecondary[look]))
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = px(12) })
        addView(text("${at % 24}:15", TextStyle.Footnote, Palette.inkSecondary[look]))
    })
    return LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(object : TextView(context) {
            override fun onDraw(canvas: android.graphics.Canvas) { super.onDraw(canvas); Meter.drewContent() }
        }.apply { text = "A sheet"; setTextStyle(TextStyle.Headline); setTextColor(Palette.ink[look]); gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, px(62)))
        addView(ScrollView(context).apply { addView(rows) })
    }
}
