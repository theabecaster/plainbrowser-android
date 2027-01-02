package com.plainbrowser.ui.feature.sheets

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.plainbrowser.core.browsercore.Appearance
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.SearchEngine
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PlainColor
import com.plainbrowser.ui.designsystem.PlainMenu
import com.plainbrowser.ui.designsystem.SheetContent
import com.plainbrowser.ui.designsystem.SheetPages
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.compose.AskQuestion
import com.plainbrowser.ui.designsystem.compose.AskingRow
import com.plainbrowser.ui.designsystem.compose.CardPlace
import com.plainbrowser.ui.designsystem.compose.CardRow
import com.plainbrowser.ui.designsystem.compose.CardTitle
import com.plainbrowser.ui.designsystem.compose.ChoiceRow
import com.plainbrowser.ui.designsystem.compose.ChosenMark
import com.plainbrowser.ui.designsystem.compose.ComposeSheetContent
import com.plainbrowser.ui.designsystem.compose.DisplayName
import com.plainbrowser.ui.designsystem.compose.LeavingRow
import com.plainbrowser.ui.designsystem.compose.LocalPlainMenu
import com.plainbrowser.ui.designsystem.compose.MenuAnchor
import com.plainbrowser.ui.designsystem.compose.PlainTextField
import com.plainbrowser.ui.designsystem.compose.Question
import com.plainbrowser.ui.designsystem.compose.RemovingRow
import com.plainbrowser.ui.designsystem.compose.ScreenRow
import com.plainbrowser.ui.designsystem.compose.SheetBack
import com.plainbrowser.ui.designsystem.compose.SheetHeader
import com.plainbrowser.ui.designsystem.compose.SheetHeaderButton
import com.plainbrowser.ui.designsystem.compose.SheetList
import com.plainbrowser.ui.designsystem.compose.WordRow
import com.plainbrowser.ui.designsystem.compose.color
import com.plainbrowser.ui.designsystem.compose.composeStyle
import com.plainbrowser.ui.designsystem.compose.rememberMenuAnchor
import com.plainbrowser.ui.designsystem.compose.spec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What About says of this build, and where its pages are. */
class AboutPlain(val name: String, val version: String, val build: String, val sourceCode: String, val privacyPolicy: String, val terms: String, val support: String)

interface SettingsActions {
    /** The sheet goes, and the page opens in a tab of its own. */
    fun open(url: String)
    /** Android's question for the default browser, over the sheet. */
    fun askForBrowserRole()
    fun done()
}

/**
 * The Settings sheet (SettingsView.swift, FE-004): one card for each kind of thing, and the screens that its rows lead to. A row is there only once what it sets is in Plain.
 *
 * @param report the last 30 days of the window's profile
 * @param offersBrowser Plain can be made the phone's browser, and is not
 * @param clear null while something that it has to clear cannot be cleared yet
 */
fun settingsSheet(
    context: Context, name: String, menu: PlainMenu, model: SettingsModel, report: PrivacyReportModel, about: AboutPlain, offersBrowser: StateFlow<Boolean>, actions: SettingsActions, clear: ClearModel? = null,
): SheetContent {
    lateinit var pages: SheetPages
    fun screen(id: String, content: @Composable (Dp) -> Unit) = ComposeSheetContent(context, id) { foot -> CompositionLocalProvider(LocalPlainMenu provides menu) { content(foot) } }
    val back = { val _ = pages.pop() }
    val first = screen(name) { foot ->
        SettingsScreen(
            model, report, clear, about, offersBrowser, foot, actions::askForBrowserRole, actions::done,
            openEngines = { pages.push(screen("$name.searchEngine") { SearchEngineScreen(model, back, it) }) },
            openReport = { pages.push(screen("$name.privacyReport") { LastDaysScreen(report, it, back) }) },
            openAbout = { pages.push(screen("$name.about") { AboutScreen(about, actions::open, back, it) }) },
        )
    }
    pages = SheetPages(context, first)
    return pages
}

/** A screen's header over its list of cards. */
@Composable private fun Cards(id: String, title: String, foot: Dp, leading: @Composable () -> Unit = {}, trailing: @Composable () -> Unit = {}, content: LazyListScope.() -> Unit) =
    Column(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }.testTag(id)) {
        SheetHeader(title, leading = leading, trailing = trailing)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(SheetList.side.dp, SheetList.top.dp, SheetList.side.dp, SheetList.side.dp + foot), content = content)
    }

private fun LazyListScope.gap() = item { Spacer(Modifier.height(SheetList.gap.dp)) }

@Composable internal fun SettingsScreen(
    model: SettingsModel, report: PrivacyReportModel, clear: ClearModel?, about: AboutPlain, offersBrowser: StateFlow<Boolean>, foot: Dp, askForBrowserRole: () -> Unit, done: () -> Unit,
    openEngines: () -> Unit, openReport: () -> Unit, openAbout: () -> Unit,
) {
    val state by model.state.collectAsState()
    val offers by offersBrowser.collectAsState()
    val place = Motion.reflow
    DisposableEffect(model) {
        model.load()
        onDispose(model::close)
    }
    val days by report.state.collectAsState()
    DisposableEffect(report) {
        report.load()
        onDispose(report::close)
    }
    val clearing by remember(clear) { clear?.state ?: MutableStateFlow(ClearState()) }.collectAsState()
    /** The count of clears as its question was opened. */
    var askedAt by rememberSaveable { mutableStateOf<Int?>(null) }
    val teller = remember { Any() }
    if (clear != null) {
        LaunchedEffect(clear, clearing) { clear.offers(teller) }
        DisposableEffect(clear) { onDispose { clear.leaves(teller) } }
    }
    val clearRow = rememberMenuAnchor()
    val titles = Appearance.entries.associateWith { it.title() }
    val pages = PAGE_LOOKS.associateWith { it.title() }
    Cards("settings", stringResource(Words.string.s_settings_74a883a0), foot, trailing = { SheetHeaderButton(stringResource(Words.string.s_done_11a6767d), isMain = true, id = "sheetDone", action = done) }) {
        if (offers) item("browser") {
            AskingRow(
                CardPlace.First, stringResource(Words.string.s_set_as_default_browser_6d42e856), Glyph.Open, Modifier.animateItem(placementSpec = place.spec()),
                id = "settings.defaultBrowser", onClick = askForBrowserRole,
            )
        }
        item("engine") {
            ScreenRow(
                if (offers) CardPlace.Last else CardPlace.Only, stringResource(Words.string.s_search_engine_ba690193), if (state.isLoaded) state.settings.searchEngine.name else null, Glyph.Search,
                id = "settings.searchEngine", isEnabled = state.isLoaded, onClick = openEngines,
            )
        }
        gap()
        item("look") {
            ChoiceRow(
                CardPlace.First, stringResource(Words.string.s_appearance_3907fa7f), Glyph.Appearance, Appearance.entries, titles::getValue, state.settings.appearance.takeIf { state.isLoaded },
                id = "settings.appearance", isEnabled = state.isLoaded, choose = model::choose,
            )
        }
        item("pages") {
            ChoiceRow(
                CardPlace.Last, stringResource(Words.string.s_page_appearance_950e8f6a), Glyph.PageAppearance, PAGE_LOOKS, pages::getValue,
                (state.settings.pageAppearance ?: PageAppearance.Off).takeIf { state.isLoaded }, id = "settings.pageAppearance", isEnabled = state.isLoaded, choose = model::choose,
            )
        }
        gap()
        item("data") {
            ScreenRow(
                CardPlace.Only, stringResource(Words.string.s_privacy_report_ba5dbbaf), days.summary?.let { trackers(it.trackerCount) }, Glyph.ContentBlocking, id = "settings.privacyReport", onClick = openReport,
            )
        }
        gap()
        item("app") { ScreenRow(CardPlace.Only, stringResource(Words.string.s_about_4efca0d1), about.version, Glyph.About, id = "settings.about", onClick = openAbout) }
        if (clear != null) {
            gap()
            item("clear") { RemovingRow(CardPlace.Only, stringResource(Words.string.s_clear_history_and_data_4973ea99), clearing.isClearing, clearRow, id = "settings.clear") { askedAt = if (clear.mayAsk(teller)) clear.state.value.count else null } }
        }
    }

    if (clear != null) ClearQuestions(clear, teller, clearing.hasFailed && clearing.teller === teller, askedAt == clearing.count, clearRow) { askedAt = null }
    state.failure?.let { failure ->
        val words = stringResource(if (failure == SettingsFailure.NotRead) Words.string.s_plain_couldnt_read_your_settings_try_aga_5ba20f5b else Words.string.s_plain_couldnt_save_that_change_try_again_16a050a8)
        val ok = stringResource(Words.string.s_ok_565339bc)
        AskQuestion(remember(failure) { Question(words, null, emptyList(), ok, cancelled = model::told) }) { }
    }
}

/** As the sites made them first. */
private val PAGE_LOOKS = listOf(PageAppearance.Off, PageAppearance.Dark, PageAppearance.Light)

@Composable private fun PageAppearance.title() = stringResource(
    when (this) {
        PageAppearance.Off -> Words.string.s_original_88d759ea
        PageAppearance.Dark -> Words.string.s_dark_60acc53f
        PageAppearance.Light -> Words.string.s_light_dbcd5e7b
    },
)

/** The question before Clear History and Data, and what is said when something is left. Not in the row: that one leaves the screen as the list is scrolled. */
@Composable private fun ClearQuestions(model: ClearModel, teller: Any, saysItFailed: Boolean, asks: Boolean, row: MenuAnchor, asked: () -> Unit) {
    if (asks) {
        val title = stringResource(Words.string.s_clear_history_and_data_d30ff5da)
        val words = stringResource(Words.string.s_removes_history_the_downloads_list_cooki_3dc66438)
        val answer = stringResource(Words.string.s_clear_history_and_data_4973ea99)
        val cancel = stringResource(Words.string.s_cancel_19766ed6)
        AskQuestion(remember(model) { Question(title, words, listOf(Question.Answer(answer, isDestructive = true, id = "settings.clearNow", action = { model.start(teller) })), cancel) }, row, gone = asked)
    }
    if (saysItFailed) {
        val words = stringResource(Words.string.s_plain_couldnt_clear_everything_try_again_f47121fd)
        val ok = stringResource(Words.string.s_ok_565339bc)
        AskQuestion(remember(model) { Question(words, null, emptyList(), ok, cancelled = { model.told(teller) }) }) { }
    }
}

@Composable private fun Appearance.title() = stringResource(
    when (this) {
        Appearance.System -> Words.string.s_system_6725e7bb
        Appearance.Light -> Words.string.s_light_dbcd5e7b
        Appearance.Dark -> Words.string.s_dark_60acc53f
    },
)

@Composable internal fun SearchEngineScreen(model: SettingsModel, back: () -> Unit, foot: Dp) {
    val state by model.state.collectAsState()
    // It opens with what was typed, or with the engine of one's own, to be corrected.
    val typed = rememberTextFieldState(state.address)
    val focus = LocalFocusManager.current
    LaunchedEffect(typed) { snapshotFlow { typed.text.toString() }.collect(model::typed) }
    val use = {
        model.useTyped(typed.text.toString())?.let {
            if (typed.text.toString() != it) typed.setTextAndPlaceCursorAtEnd(it)
            focus.clearFocus()
        }
        Unit
    }
    Cards("settings.engines", stringResource(Words.string.s_search_engine_ba690193), foot, leading = { SheetBack(stringResource(Words.string.s_back_76900f1b), back) }) {
        itemsIndexed(state.engines, { _, engine -> engine.id }) { at, engine -> EngineRow(CardPlace.of(at, state.engines.size), engine, engine == state.settings.searchEngine) { model.choose(engine) } }
        gap()
        // Not "custom": the engine of one's own stands in the list above under that name.
        item("address") {
            Column {
                CardTitle(stringResource(Words.string.s_custom_494ca78f))
                CardRow(CardPlace.First) {
                    PlainTextField(
                        typed, composeStyle(TextStyle.Body, Palette.ink), Modifier.fillMaxWidth().testTag("settings.customEngine"),
                        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, KeyboardType.Uri, ImeAction.Done),
                        // Done ends the typing whatever the address is: what it lacks is said below, where the keyboard was.
                        onKeyboardAction = {
                            use()
                            focus.clearFocus()
                        },
                        decorator = { field ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (typed.text.isEmpty()) Text(EXAMPLE, style = composeStyle(TextStyle.Body, Palette.textTertiary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                field()
                            }
                        },
                    )
                }
                WordRow(CardPlace.Last, stringResource(Words.string.s_use_custom_engine_7b064412), isEnabled = typed.text.isNotBlank(), id = "settings.useCustomEngine", onClick = use)
                val problem = state.typedProblem
                Footer(
                    when (problem) {
                        null -> stringResource(Words.string.s_paste_a_search_results_address_with_wher_83a3d19e, SearchEngine.PLACEHOLDER)
                        SearchEngine.TemplateProblem.MissingPlaceholder -> stringResource(Words.string.s_add_where_the_search_words_go_5f9e9b23, SearchEngine.PLACEHOLDER)
                        else -> stringResource(Words.string.s_enter_a_web_address_like_f21f00ff, EXAMPLE)
                    },
                    if (problem == null) Palette.inkHalf else Palette.destructive,
                )
            }
        }
    }
}

/** An address, no words: the same in every language. */
private const val EXAMPLE = "https://example.com/search?q=" + SearchEngine.PLACEHOLDER

@Composable private fun EngineRow(place: CardPlace, engine: SearchEngine, isChosen: Boolean, choose: () -> Unit) =
    CardRow(place, Modifier.semantics { selected = isChosen }, id = "settings.engine.${engine.id}", onClick = choose) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Said(engine.name, TextStyle.Body, Palette.ink)
                if (engine.isCustom) Said(stringResource(Words.string.s_custom_494ca78f), TextStyle.Footnote, Palette.inkHalf)
            }
            if (isChosen) ChosenMark()
        }
    }

@Composable internal fun AboutScreen(about: AboutPlain, open: (String) -> Unit, back: () -> Unit, foot: Dp) = Cards(
    "settings.aboutPlain", stringResource(Words.string.s_about_4efca0d1), foot, leading = { SheetBack(stringResource(Words.string.s_back_76900f1b), back) },
) {
    item("name") {
        Column(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 20.dp).semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
            DisplayName(about.name)
            Spacer(Modifier.height(5.dp))
            Said(stringResource(Words.string.s_version_bdbae54d, about.version, about.build), TextStyle.Subheadline, Palette.inkHalf)
        }
    }
    gap()
    val links = listOf(
        Triple(Words.string.s_source_code_bc47da66, about.sourceCode, "aboutSource"), Triple(Words.string.s_privacy_policy_506ff394, about.privacyPolicy, "aboutPrivacy"),
        Triple(Words.string.s_terms_of_use_12a0015f, about.terms, "aboutTerms"), Triple(Words.string.s_support_be91940b, about.support, "aboutSupport"),
    )
    itemsIndexed(links, { _, link -> link.third }) { at, (title, url, id) -> LeavingRow(CardPlace.of(at, links.size), stringResource(title), id) { open(url) } }
    item("licence") { Footer(stringResource(Words.string.s_plain_is_free_software_under_the_gnu_aff_fa352591)) }
}

@Composable private fun Said(words: String, style: TextStyle, color: PlainColor) = Text(words, style = composeStyle(style, color))

@Composable private fun Footer(words: String, color: PlainColor = Palette.inkHalf) =
    Box(Modifier.padding(start = SheetList.inset.dp, end = SheetList.inset.dp, top = 8.dp)) { Said(words, TextStyle.Footnote, color) }
