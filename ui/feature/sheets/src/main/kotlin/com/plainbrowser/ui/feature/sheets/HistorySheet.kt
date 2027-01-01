package com.plainbrowser.ui.feature.sheets

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.MenuItem
import com.plainbrowser.ui.designsystem.MenuSection
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PlainMenu
import com.plainbrowser.ui.designsystem.SheetContent
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.compose.AskQuestion
import com.plainbrowser.ui.designsystem.compose.CardPlace
import com.plainbrowser.ui.designsystem.compose.CardRow
import com.plainbrowser.ui.designsystem.compose.CardTitle
import com.plainbrowser.ui.designsystem.compose.ComposeSheetContent
import com.plainbrowser.ui.designsystem.compose.LocalListWidth
import com.plainbrowser.ui.designsystem.compose.LocalPlainMenu
import com.plainbrowser.ui.designsystem.compose.NothingFound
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
import com.plainbrowser.ui.designsystem.compose.TimedRowLabel
import com.plainbrowser.ui.designsystem.compose.anchors
import com.plainbrowser.ui.designsystem.compose.rememberMenuAnchor
import com.plainbrowser.ui.designsystem.compose.spec
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** What a screen of pages leads to. */
interface PageListActions {
    /** The sheet goes, and the page comes in the tab. */
    fun open(url: String)
    fun copy(url: String)
    fun done()
}

/** The History sheet (HistoryView.swift, FE-008): the visits by day, with a search; a tap opens a page, a swipe or its menu deletes it. */
fun historySheet(context: Context, name: String, menu: PlainMenu, model: HistoryModel, actions: PageListActions, of: ProfileID?): SheetContent =
    ComposeSheetContent(context, name, of) { foot -> CompositionLocalProvider(LocalPlainMenu provides menu) { HistoryScreen(model, actions, foot) } }

@Composable internal fun HistoryScreen(model: HistoryModel, actions: PageListActions, foot: Dp) {
    val state by model.state.collectAsState()
    val typed = rememberTextFieldState()
    DisposableEffect(model) {
        model.load()
        onDispose(model::close)
    }
    FollowsClock(model::clockMoved)
    LaunchedEffect(model) { snapshotFlow { typed.text.toString() }.collect(model::search) }
    // The field goes with the last visit, and its text must not hold on out of sight.
    LaunchedEffect(state.hasHistory) { if (!state.hasHistory) typed.clearText() }

    Column(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }.testTag("history")) {
        SheetHeader(
            stringResource(Words.string.s_history_0e769600),
            leading = { if (!state.isEmptyHistory) ClearButton(model::clear) },
            trailing = { SheetHeaderButton(stringResource(Words.string.s_done_11a6767d), isMain = true, id = "sheetDone", action = actions::done) },
        )
        BoxWithConstraints(Modifier.weight(1f)) {
            CompositionLocalProvider(LocalListWidth provides maxWidth.value) {
                VisitList(state, foot, model, actions) {
                    if (!state.isEmptyHistory) item("search") {
                        SheetSearchRow(typed, stringResource(Words.string.s_search_49c266ba), stringResource(Words.string.s_clear_83b12c22), Modifier.padding(bottom = SheetList.gap.dp), id = "history.search")
                    }
                }
            }
            val middle = Modifier.align(Alignment.Center).padding(bottom = foot)
            when {
                state.hasFailed -> ReadFailed(stringResource(Words.string.s_plain_couldnt_load_your_history_75bd107d), Glyph.Waiting, stringResource(Words.string.s_try_again_df0fe9e0), middle, model::load)
                !state.isLoaded || state.days.isNotEmpty() -> Unit
                !state.hasHistory || typed.text.isBlank() -> PaperEmptyState(stringResource(Words.string.s_pages_you_visit_show_up_here_0fb0d3e5), Glyph.Waiting, middle)
                else -> NoHit(typed.text.toString(), middle)
            }
        }
    }

    if (state.couldNotChange) AskQuestion(failure(model::told)) { }
}

/** In place of a list's rows, as soon as nothing in it holds what was [typed]. */
@Composable internal fun NoHit(typed: String, modifier: Modifier) =
    NothingFound(stringResource(Words.string.s_search_nothing_ade25c50, typed), stringResource(Words.string.s_search_nothing_advice_9b7cd01e), modifier)

/** While the window can be seen: every minute, as soon as the clock or its zone is set, and as it comes back. */
@Composable private fun FollowsClock(moved: () -> Unit) {
    val context = LocalContext.current
    val now by rememberUpdatedState(moved)
    LifecycleStartEffect(context) {
        val hears = object : BroadcastReceiver() { override fun onReceive(context: Context, intent: Intent) = now() }
        val what = IntentFilter(Intent.ACTION_TIME_TICK).apply { for (name in listOf(Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)) addAction(name) }
        val _ = context.registerReceiver(hears, what, Context.RECEIVER_NOT_EXPORTED)
        now()
        onStopOrDispose { context.unregisterReceiver(hears) }
    }
}

@Composable private fun ClearButton(clear: (HistoryClearRange) -> Unit) {
    var asked by remember { mutableStateOf<HistoryClearRange?>(null) }
    val anchor = rememberMenuAnchor()
    val name = stringResource(Words.string.s_clear_281a59ab)
    val hour = stringResource(Words.string.s_last_hour_fb4408ad)
    val today = stringResource(Words.string.s_today_2b065c7c)
    val all = stringResource(Words.string.s_all_history_dc3602b8)
    Box(Modifier.anchors(anchor)) {
        SheetHeaderButton(name, id = "history.clear") {
            anchor.open(
                listOf(MenuSection(listOf(
                    MenuItem.Action(hour, id = "history.clear.lastHour") { asked = HistoryClearRange.LastHour },
                    MenuItem.Action(today, id = "history.clear.today") { asked = HistoryClearRange.Today },
                    MenuItem.Action(all, id = "history.clear.all", isDestructive = true) { asked = HistoryClearRange.All },
                ))), name,
            )
        }
    }
    asked?.let { AskQuestion(clearQuestion(it, clear), anchor) { asked = null } }
}

@Composable private fun clearQuestion(range: HistoryClearRange, clear: (HistoryClearRange) -> Unit): Question {
    val (title, yes) = when (range) {
        HistoryClearRange.LastHour -> Words.string.s_clear_the_last_hour_of_history_b0f4e8b8 to Words.string.s_clear_last_hour_9c656992
        HistoryClearRange.Today -> Words.string.s_clear_todays_history_3089024b to Words.string.s_clear_today_6c9c6e8d
        HistoryClearRange.All -> Words.string.s_clear_all_history_c1da0839 to Words.string.s_clear_all_history_79c5787e
    }
    val words = stringResource(title)
    val answer = stringResource(yes)
    val cancel = stringResource(Words.string.s_cancel_19766ed6)
    return remember(range) { Question(words, null, listOf(Question.Answer(answer, isDestructive = true, id = "history.clear.confirm") { clear(range) }), cancel) }
}

@Composable private fun failure(told: () -> Unit): Question {
    val words = stringResource(Words.string.s_plain_couldnt_change_your_history_try_ag_a9220e26)
    val ok = stringResource(Words.string.s_ok_565339bc)
    return remember { Question(words, null, emptyList(), ok, cancelled = told) }
}

@Composable private fun VisitList(state: HistoryState, foot: Dp, model: HistoryModel, actions: PageListActions, first: LazyListScope.() -> Unit) {
    val list = rememberLazyListState()
    val swiped = remember { SwipedRows() }
    LaunchedEffect(list.isScrollInProgress) { if (list.isScrollInProgress) swiped.close() }
    val place = Motion.reflow
    LazyColumn(Modifier.fillMaxSize().testTag("history.list"), list, PaddingValues(SheetList.side.dp, SheetList.top.dp, SheetList.side.dp, SheetList.side.dp + foot)) {
        first()
        state.days.forEachIndexed { at, day ->
            item("day ${day.date}", "day") { CardTitle(dayName(day.date, state.today), Modifier.animateItem(placementSpec = place.spec()).padding(top = if (at == 0) 0.dp else SheetList.gap.dp)) }
            itemsIndexed(day.rows, { _, row -> row.id }, { _, _ -> "visit" }) { index, row ->
                VisitLine(row, day.rows.getOrNull(index + 1)?.id, state.zone, CardPlace.of(index, day.rows.size), swiped, model, actions, Modifier.animateItem(placementSpec = place.spec()))
            }
        }
    }
}

@Composable private fun VisitLine(row: VisitRow, next: Long?, zone: ZoneId, place: CardPlace, swiped: SwipedRows, model: HistoryModel, actions: PageListActions, modifier: Modifier) {
    val context = LocalContext.current
    val anchor = rememberMenuAnchor(row.id)
    val open = stringResource(Words.string.s_open_ed077f3d)
    val copy = stringResource(Words.string.s_copy_link_724e78a3)
    val delete = stringResource(Words.string.s_delete_e2d0a549)
    val time = remember(row.at, zone, LocalConfiguration.current) { DateFormat.getTimeFormat(context).apply { timeZone = TimeZone.getTimeZone(zone) }.format(Date(row.at.toEpochMilliseconds())) }
    LaunchedEffect(row.id) { model.appeared(row) }
    val opens = {
        Signposter.event(Signposts.historyOpen)
        actions.open(row.url)
    }
    SwipeRow(row.id, swiped, place, modifier.anchors(anchor), next, end = SwipeAction(delete, Palette.destructive) { model.delete(row) }) {
        CardRow(place, id = "historyRow", onClick = opens, onLongPress = {
            swiped.close()
            anchor.open(
                listOf(
                    MenuSection(listOf(MenuItem.Action(open, glyph = Glyph.Open, action = opens), MenuItem.Action(copy, glyph = Glyph.CopyLink) { actions.copy(row.url) })),
                    MenuSection(listOf(MenuItem.Action(delete, glyph = Glyph.Delete, isDestructive = true) { model.delete(row) })),
                ), row.title, ofRow = place,
            )
        }) { TimedRowLabel(row.title, row.address, time) }
    }
}

/** "Today", "Yesterday", or the day as the language writes it, with its year unless it is this one. */
@Composable private fun dayName(day: LocalDate, today: LocalDate): String = when (day) {
    today -> stringResource(Words.string.s_today_2b065c7c)
    today.minusDays(1) -> stringResource(Words.string.s_yesterday_56618125)
    else -> {
        val locale = LocalConfiguration.current.locales[0]
        remember(day, today.year, locale) { dayFormat(locale, day.year == today.year).format(day) }
    }
}

private fun dayFormat(locale: Locale, isThisYear: Boolean) = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, if (isThisYear) "EEEEMMMMd" else "EEEEMMMMdy"), locale)
