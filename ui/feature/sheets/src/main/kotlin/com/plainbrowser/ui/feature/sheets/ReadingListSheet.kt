package com.plainbrowser.ui.feature.sheets

import android.content.Context
import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.MenuItem
import com.plainbrowser.ui.designsystem.MenuSection
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PlainMenu
import com.plainbrowser.ui.designsystem.SheetContent
import com.plainbrowser.ui.designsystem.compose.AskQuestion
import com.plainbrowser.ui.designsystem.compose.CardPlace
import com.plainbrowser.ui.designsystem.compose.CardRow
import com.plainbrowser.ui.designsystem.compose.CardTitle
import com.plainbrowser.ui.designsystem.compose.ComposeSheetContent
import com.plainbrowser.ui.designsystem.compose.LocalPlainMenu
import com.plainbrowser.ui.designsystem.compose.PageRowLabel
import com.plainbrowser.ui.designsystem.compose.PaperEmptyState
import com.plainbrowser.ui.designsystem.compose.Question
import com.plainbrowser.ui.designsystem.compose.ReadFailed
import com.plainbrowser.ui.designsystem.compose.SheetHeader
import com.plainbrowser.ui.designsystem.compose.SheetHeaderButton
import com.plainbrowser.ui.designsystem.compose.SheetList
import com.plainbrowser.ui.designsystem.compose.SheetSearchRow
import com.plainbrowser.ui.designsystem.compose.SwipeAction
import com.plainbrowser.ui.designsystem.compose.SwipeRow
import com.plainbrowser.ui.designsystem.compose.SwipedRows
import com.plainbrowser.ui.designsystem.compose.anchors
import com.plainbrowser.ui.designsystem.compose.rememberMenuAnchor
import com.plainbrowser.ui.designsystem.compose.spec

/** The Reading List sheet (ReadingListView.swift, FE-010): unread pages, then read ones, with a search. A tap opens a page, which is read from then on. */
fun readingListSheet(context: Context, name: String, menu: PlainMenu, model: ReadingListModel, actions: PageListActions, of: ProfileID?): SheetContent =
    ComposeSheetContent(context, name, of) { foot -> CompositionLocalProvider(LocalPlainMenu provides menu) { ReadingListScreen(model, actions, foot) } }

@Composable internal fun ReadingListScreen(model: ReadingListModel, actions: PageListActions, foot: Dp) {
    val state by model.state.collectAsState()
    val typed = rememberTextFieldState()
    DisposableEffect(model) {
        model.load()
        onDispose(model::close)
    }
    LaunchedEffect(model) { snapshotFlow { typed.text.toString() }.collect(model::search) }

    Column(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }.testTag("readingList")) {
        SheetHeader(
            stringResource(Words.string.s_reading_list_227df04f),
            trailing = { SheetHeaderButton(stringResource(Words.string.s_done_11a6767d), isMain = true, id = "sheetDone", action = actions::done) },
        )
        Box(Modifier.weight(1f)) {
            PageList(state, foot, model, actions) {
                item("search") {
                    SheetSearchRow(typed, stringResource(Words.string.s_search_reading_list_7038df7a), stringResource(Words.string.s_clear_83b12c22), Modifier.padding(bottom = SheetList.gap.dp), id = "readingList.search")
                }
            }
            val middle = Modifier.align(Alignment.Center).padding(bottom = foot)
            when {
                state.hasFailed -> ReadFailed(stringResource(Words.string.s_plain_couldnt_load_your_reading_list_9d6c9c00), Glyph.ReadLater, stringResource(Words.string.s_try_again_df0fe9e0), middle, model::load)
                !state.isEmpty -> Unit
                typed.text.isBlank() -> {
                    val pattern = stringResource(Words.string.s_tap_on_a_page_then_read_later_3c3b7830, SIGN)
                    PaperEmptyState(stringResource(Words.string.s_tap_more_on_a_page_then_read_later_0d76a79a), Glyph.ReadLater, middle, shown = Glyph.More to { pattern.replace(SIGN, it) })
                }
                else -> NoHit(typed.text.toString(), middle)
            }
        }
    }

    if (state.couldNotChange) {
        val words = stringResource(Words.string.s_plain_couldnt_change_your_reading_list_t_94f2a6aa)
        val ok = stringResource(Words.string.s_ok_565339bc)
        AskQuestion(remember { Question(words, null, emptyList(), ok, cancelled = model::told) }) { }
    }
}

/** Holds the control's place in the sentence until its symbol stands there. */
private const val SIGN = "\u0001"

@Composable private fun PageList(state: ReadingListState, foot: Dp, model: ReadingListModel, actions: PageListActions, first: LazyListScope.() -> Unit) {
    val list = rememberLazyListState()
    val swiped = remember { SwipedRows() }
    LaunchedEffect(list.isScrollInProgress) { if (list.isScrollInProgress) swiped.close() }
    val place = Motion.reflow
    LazyColumn(Modifier.fillMaxSize().testTag("readingList.list"), list, PaddingValues(SheetList.side.dp, SheetList.top.dp, SheetList.side.dp, SheetList.side.dp + foot)) {
        first()
        fun rows(rows: List<ReadingListRow>) = itemsIndexed(rows, { _, row -> row.id }, { _, _ -> "page" }) { index, row ->
            PageLine(row, rows.getOrNull(index + 1)?.id, CardPlace.of(index, rows.size), swiped, model, actions, Modifier.animateItem(placementSpec = place.spec()))
        }
        rows(state.unread)
        if (state.read.isNotEmpty()) item("read") {
            CardTitle(stringResource(Words.string.s_readinglist_section_read_de550522), Modifier.animateItem(placementSpec = place.spec()).padding(top = if (state.unread.isEmpty()) 0.dp else SheetList.gap.dp))
        }
        rows(state.read)
    }
}

@Composable private fun PageLine(row: ReadingListRow, next: Any?, place: CardPlace, swiped: SwipedRows, model: ReadingListModel, actions: PageListActions, modifier: Modifier) {
    val anchor = rememberMenuAnchor(row.id)
    val open = stringResource(Words.string.s_open_ed077f3d)
    val copy = stringResource(Words.string.s_copy_link_724e78a3)
    val delete = stringResource(Words.string.s_delete_e2d0a549)
    val mark = stringResource(if (row.isRead) Words.string.s_mark_unread_f8f843b2 else Words.string.s_mark_read_99455486)
    val markAs = stringResource(if (row.isRead) Words.string.s_mark_as_unread_1a9220e4 else Words.string.s_mark_as_read_75c4ef28)
    val said = stringResource(if (row.isRead) Words.string.s_readinglist_row_read_5e1c40f5 else Words.string.s_readinglist_row_unread_71c48281)
    val glyph = if (row.isRead) Glyph.ReadLater else Glyph.Copied
    val opens = {
        model.opened(row)
        actions.open(row.url)
    }
    SwipeRow(
        row.id, swiped, place, modifier.anchors(anchor), next, start = SwipeAction(mark, Palette.accentOnPaper, glyph) { model.toggleRead(row) }, end = SwipeAction(delete, Palette.destructive) { model.delete(row) },
    ) {
        CardRow(place, Modifier.semantics { stateDescription = said }, id = "readingListRow", onClick = opens, onLongPress = {
            swiped.close()
            anchor.open(
                listOf(
                    MenuSection(listOf(
                        MenuItem.Action(open, glyph = Glyph.Open, action = opens), MenuItem.Action(markAs, glyph = glyph) { model.toggleRead(row) },
                        MenuItem.Action(copy, glyph = Glyph.CopyLink) { actions.copy(row.url) },
                    )),
                    MenuSection(listOf(MenuItem.Action(delete, glyph = Glyph.Delete, isDestructive = true) { model.delete(row) })),
                ), row.title, ofRow = place,
            )
        }) { PageRowLabel(row.title, row.detail(), titleLines = 2) }
    }
}

/** "nytimes.com · 6 min", the minutes as the language shortens them. */
@Composable private fun ReadingListRow.detail(): String {
    val locale = LocalConfiguration.current.locales[0]
    return if (minutes == null) site else remember(this, locale) { "$site · ${readingTime(minutes, locale)}" }
}

internal fun readingTime(minutes: Int, locale: java.util.Locale): String = MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.SHORT).format(Measure(minutes, MeasureUnit.MINUTE))
