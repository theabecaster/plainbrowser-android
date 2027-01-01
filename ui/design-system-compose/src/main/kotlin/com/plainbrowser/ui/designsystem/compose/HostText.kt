package com.plainbrowser.ui.designsystem.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle as TextLook
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PlainColor
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.isLargestText

internal object HostWrapping {
    /** A line may end between any two characters, and none gains a hyphen, which would name another host. */
    fun breakable(host: String) = host.toList().joinToString("\u200B")

    /** [hosts], or as much of its beginning and its end as [fits]: a host is known by its end. */
    fun cut(hosts: String, fits: (String) -> Boolean): String {
        if (fits(hosts)) return hosts
        fun kept(count: Int) = hosts.take(count - count / 2) + "…" + hosts.takeLast(count / 2)
        var least = 0
        var most = hosts.length - 1
        while (least < most) {
            val middle = (least + most + 1) / 2
            if (fits(kept(middle))) least = middle else most = middle - 1
        }
        return kept(least)
    }

    /** As lines to show: the first [whole] characters stay, and the line after them has the beginning and the end of the rest. */
    fun lastLineCut(hosts: String, whole: Int, fits: (String) -> Boolean): String {
        val rest = breakable(cut(hosts.drop(whole).trimStart()) { fits(breakable(it)) })
        return if (whole == 0) rest else breakable(hosts.take(whole).trimEnd()) + "\n" + rest
    }
}

/** A host's name, or several. TalkBack reads it as it is. @param mostLines of what needs more the last one loses its middle */
@Composable fun HostText(host: String, modifier: Modifier = Modifier, style: TextStyle = TextStyle.Body, color: PlainColor = Palette.ink, mostLines: Int = Int.MAX_VALUE) {
    val look = style(style, color).asHigh()
    val spoken = modifier.clearAndSetSemantics { text = AnnotatedString(host) }
    if (mostLines == Int.MAX_VALUE) return Text(HostWrapping.breakable(host), spoken, style = look)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(spoken) {
        val width = constraints.maxWidth
        val shown = remember(host, width, look, measurer) {
            fun lines(text: String) = measurer.measure(text, look, constraints = Constraints(maxWidth = width))
            val all = HostWrapping.breakable(host)
            val whole = lines(all)
            // Every second character of it is a place for a break.
            if (whole.lineCount <= mostLines) all else HostWrapping.lastLineCut(host, if (mostLines == 1) 0 else (whole.getLineEnd(mostLines - 2) + 1) / 2) { lines(it).lineCount <= 1 }
        }
        Text(shown, style = look, maxLines = mostLines)
    }
}

/** A host and what is counted of it, one thing for TalkBack: side by side where both fit into one line, else one under the other, as always at the largest text. */
@Composable fun HostValueLabel(host: String, value: String) {
    val (name, count) = style(TextStyle.Body, Palette.ink).asHigh() to style(TextStyle.Body, Palette.inkHalf).asHigh().copy(fontFeatureSettings = "tnum")
    val counted = @Composable { Text(value, style = count) }
    val isLargest = isLargestText(LocalResources.current)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        val room = constraints.maxWidth - with(LocalDensity.current) { Spacing.m.dp.roundToPx() }
        val isStacked = isLargest || remember(host, value, room, name, count, measurer) {
            fun width(text: String, look: TextLook) = measurer.measure(text, look, softWrap = false, maxLines = 1).size.width
            width(HostWrapping.breakable(host), name) + width(value, count) > room
        }
        if (isStacked) Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp)) {
            HostText(host)
            counted()
        } else Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Spacing.m.dp)) {
            HostText(host, Modifier.weight(1f).alignByBaseline())
            Box(Modifier.alignByBaseline()) { counted() }
        }
    }
}

/** [CardTitle] for a card that is named by a host. */
@Composable fun HostCardTitle(host: String) = CardTitle(HostWrapping.breakable(host), Modifier.clearAndSetSemantics {
    text = AnnotatedString(host)
    heading()
})
