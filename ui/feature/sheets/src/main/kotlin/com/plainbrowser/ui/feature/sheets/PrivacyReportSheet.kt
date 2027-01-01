package com.plainbrowser.ui.feature.sheets

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.plainbrowser.core.browsercore.PrivacyReportSummary
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PlainMenu
import com.plainbrowser.ui.designsystem.SheetContent
import com.plainbrowser.ui.designsystem.SheetPages
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.compose.CardPlace
import com.plainbrowser.ui.designsystem.compose.CardRow
import com.plainbrowser.ui.designsystem.compose.CardTitle
import com.plainbrowser.ui.designsystem.compose.ComposeSheetContent
import com.plainbrowser.ui.designsystem.compose.HostCardTitle
import com.plainbrowser.ui.designsystem.compose.HostText
import com.plainbrowser.ui.designsystem.compose.HostValueLabel
import com.plainbrowser.ui.designsystem.compose.LocalPlainMenu
import com.plainbrowser.ui.designsystem.compose.PaperEmptyState
import com.plainbrowser.ui.designsystem.compose.PlainGlyph
import com.plainbrowser.ui.designsystem.compose.ReadFailed
import com.plainbrowser.ui.designsystem.compose.SheetBack
import com.plainbrowser.ui.designsystem.compose.SheetHeader
import com.plainbrowser.ui.designsystem.compose.SheetHeaderButton
import com.plainbrowser.ui.designsystem.compose.SheetList
import com.plainbrowser.ui.designsystem.compose.ValueLabel
import com.plainbrowser.ui.designsystem.compose.color
import com.plainbrowser.ui.designsystem.isLargestText
import java.text.NumberFormat

/** The Privacy Report of one page, from Site Settings (`PagePrivacyReportView`, FE-015): the trackers that were stopped on it, and the way to the last 30 days. */
fun privacyReportSheet(context: Context, name: String, menu: PlainMenu, page: PageTrackersReport, done: () -> Unit): SheetContent {
    val model = page.days
    lateinit var pages: SheetPages
    fun screen(id: String, content: @Composable (Dp) -> Unit) = ComposeSheetContent(context, id) { foot -> CompositionLocalProvider(LocalPlainMenu provides menu) { content(foot) } }
    val first = screen(name) { foot ->
        PageReportScreen(page, model, foot, done) { if (model != null) pages.push(screen("$name.last30Days") { LastDaysScreen(model, it) { val _ = pages.pop() } }) }
    }
    pages = SheetPages(context, first)
    return pages
}

@Composable internal fun PageReportScreen(page: PageTrackersReport, model: PrivacyReportModel?, foot: Dp, done: () -> Unit, openDays: () -> Unit) {
    DisposableEffect(model) {
        model?.load()
        onDispose { model?.close() }
    }
    Cards("privacyReport", stringResource(Words.string.s_privacy_report_ba5dbbaf), foot, trailing = { SheetHeaderButton(stringResource(Words.string.s_done_11a6767d), isMain = true, id = "sheetDone", action = done) }) {
        item("site") { HostCardTitle(page.site) }
        itemsIndexed(page.rows, { _, row -> row.tracker }, { _, _ -> "tracker" }) { at, row -> CardRow(CardPlace.of(at, page.rows.size), id = "privacyReport.tracker") { TrackerLabel(row) } }
        if (model != null) item("days") { LastDaysRow(model, openDays) }
    }
}

@Composable private fun TrackerLabel(row: PageTrackersReport.Row) = Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, Arrangement.spacedBy(2.dp)) {
    HostText(row.tracker)
    // At the largest text two lines hold a word or two.
    row.others?.let { HostText(it, style = TextStyle.Footnote, color = Palette.inkSecondary, mostLines = if (isLargestText(LocalResources.current)) Int.MAX_VALUE else 2) }
}

@Composable private fun LastDaysRow(model: PrivacyReportModel, open: () -> Unit) {
    val state by model.state.collectAsState()
    Box(Modifier.padding(top = SheetList.gap.dp)) {
        CardRow(CardPlace.Only, id = "privacyReport.last30Days", onClick = open) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Spacing.s.dp), Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { ValueLabel(stringResource(Words.string.s_last_30_days_e9ddf63b), state.summary?.let { trackers(it.trackerCount) }) }
                PlainGlyph(Glyph.Disclosure, GlyphSize.Disclosure, null, color = Palette.textTertiary.color)
            }
        }
    }
}

/** How many trackers on how many sites, then each tracker by its sites and each site by its trackers (`PrivacyReportView`). */
@Composable internal fun LastDaysScreen(model: PrivacyReportModel, foot: Dp, back: () -> Unit) {
    val state by model.state.collectAsState()
    LaunchedEffect(model) { model.load() }
    val summary = state.summary?.takeIf { !it.isEmpty }
    val locale = LocalConfiguration.current.locales[0]
    val number = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    val (trackersTitle, sitesTitle) = stringResource(Words.string.s_trackers_06e77c75) to stringResource(Words.string.s_sites_9d769093)
    Cards("privacyReport.days", stringResource(Words.string.s_last_30_days_e9ddf63b), foot, leading = { SheetBack(stringResource(Words.string.s_back_76900f1b), back) }, instead = {
        val middle = Modifier.align(Alignment.Center).padding(bottom = foot)
        when {
            state.hasFailed -> ReadFailed(stringResource(Words.string.s_plain_couldnt_load_the_privacy_report_a007d54c), Glyph.ContentBlocking, stringResource(Words.string.s_try_again_df0fe9e0), middle, model::load)
            state.summary?.isEmpty == true -> PaperEmptyState(stringResource(Words.string.s_no_trackers_blocked_in_the_last_30_days_d51abfbd), Glyph.ContentBlocking, middle)
        }
    }) {
        if (summary == null) return@Cards
        item("trackerCount") { CardRow(CardPlace.First, oneStop) { ValueLabel(stringResource(Words.string.s_trackers_blocked_7d5f4abe), number.format(summary.trackerCount)) } }
        item("siteCount") { CardRow(CardPlace.Last, oneStop) { ValueLabel(sitesTitle, number.format(summary.siteCount)) } }
        entries("tracker", trackersTitle, summary.trackers) { sites(it) }
        entries("site", sitesTitle, summary.sites) { trackers(it) }
    }
}

/** TalkBack reads a name and its value together. */
private val oneStop = Modifier.semantics(mergeDescendants = true) {}

private fun LazyListScope.entries(kind: String, title: String, all: List<PrivacyReportSummary.Entry>, counted: @Composable (Int) -> String) {
    item("$kind title") { CardTitle(title, Modifier.padding(top = SheetList.gap.dp)) }
    itemsIndexed(all, { _, entry -> "$kind ${entry.name}" }, { _, _ -> "entry" }) { at, entry -> CardRow(CardPlace.of(at, all.size), id = "privacyReport.$kind") { HostValueLabel(entry.name, counted(entry.count)) } }
}

@Composable internal fun trackers(count: Int) = pluralStringResource(Words.plurals.s_trackers_90fe2d67, count, count)
@Composable private fun sites(count: Int) = pluralStringResource(Words.plurals.s_sites_26beed3a, count, count)

/** A screen's header over its list of cards. @param instead what stands in the room under the header when there are none */
@Composable private fun Cards(id: String, title: String, foot: Dp, leading: @Composable () -> Unit = {}, trailing: @Composable () -> Unit = {}, instead: @Composable BoxScope.() -> Unit = {}, content: LazyListScope.() -> Unit) =
    Column(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }.testTag(id)) {
        SheetHeader(title, leading = leading, trailing = trailing)
        Box(Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(SheetList.side.dp, SheetList.top.dp, SheetList.side.dp, SheetList.side.dp + foot), content = content)
            instead()
        }
    }
