package com.plainbrowser.ui.feature.sheets

import android.content.Context
import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.TextStyle as ComposeTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.MenuItem
import com.plainbrowser.ui.designsystem.MenuSection
import com.plainbrowser.ui.designsystem.Metrics
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PlainColor
import com.plainbrowser.ui.designsystem.PlainMenu
import com.plainbrowser.ui.designsystem.SheetContent
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.compose.AskQuestion
import com.plainbrowser.ui.designsystem.compose.CardPlace
import com.plainbrowser.ui.designsystem.compose.CardRow
import com.plainbrowser.ui.designsystem.compose.ComposeSheetContent
import com.plainbrowser.ui.designsystem.compose.LocalPlainMenu
import com.plainbrowser.ui.designsystem.compose.PaperEmptyState
import com.plainbrowser.ui.designsystem.compose.PlainGlyph
import com.plainbrowser.ui.designsystem.compose.Question
import com.plainbrowser.ui.designsystem.compose.SheetHeader
import com.plainbrowser.ui.designsystem.compose.SheetHeaderButton
import com.plainbrowser.ui.designsystem.compose.SheetList
import com.plainbrowser.ui.designsystem.compose.SwipeAction
import com.plainbrowser.ui.designsystem.compose.SwipeRow
import com.plainbrowser.ui.designsystem.compose.SwipedRows
import com.plainbrowser.ui.designsystem.compose.anchors
import com.plainbrowser.ui.designsystem.compose.asHigh
import com.plainbrowser.ui.designsystem.compose.color
import com.plainbrowser.ui.designsystem.compose.dims
import com.plainbrowser.ui.designsystem.compose.rememberMenuAnchor
import com.plainbrowser.ui.designsystem.compose.hinted
import com.plainbrowser.ui.designsystem.compose.spec
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * One row of the Downloads list.
 *
 * @property size null while nobody knows it
 * @property canOpen false when nobody could say which file it is: then it is no button, and cannot be shared
 * @property canDeleteFile false when nobody could say which file is its own
 * @property type what the phone takes a finished file for
 */
data class DownloadLine(
    val id: UUID, val name: String, val state: State, val bytes: Long = 0, val size: Long? = null, val canOpen: Boolean = false, val canDeleteFile: Boolean = false, val canRetry: Boolean = false, val type: String? = null,
) {
    enum class State { Running, Finished, Failed, Cancelled, OnlyInPage }

    override fun toString() = "DownloadLine($state)"
}

/** The list that the screen shows, and what the person does to it: the same one for every window. */
interface DownloadList {
    /** The oldest first. Null until it has been read. */
    val lines: Flow<List<DownloadLine>?>
    /** The screen has come: rows go whose file is no longer there. */
    suspend fun look()
    fun clear()
    fun cancel(id: UUID)
    fun retry(id: UUID)
    fun deleteFile(id: UUID)
}

/** What the screen leads to. */
interface DownloadActions {
    /** False: the phone has no app for such a file. Both look for it on the disk first. */
    suspend fun open(id: UUID): Boolean
    suspend fun share(id: UUID)
    fun showInFiles()
    fun done()
}

private fun Context.fileSize(bytes: Long): String {
    val locale = resources.configuration.locales[0]
    return FileSize.text(bytes, locale) { MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.WIDE).format(Measure(it, MeasureUnit.BYTE)) }
}

/** "3 MB of 10 MB", while a file comes. */
fun Context.downloadProgress(bytes: Long, size: Long?): String = when {
    bytes <= 0 -> getString(Words.string.s_starting_bbe5fc3b)
    size != null && size > 0 -> getString(Words.string.s_of_88e3976c, fileSize(bytes), fileSize(size))
    else -> fileSize(bytes)
}

private fun Context.status(line: DownloadLine): String = when (line.state) {
    DownloadLine.State.Running -> downloadProgress(line.bytes, line.size)
    DownloadLine.State.Finished -> if (line.bytes > 0) fileSize(line.bytes) else getString(Words.string.s_downloaded_f0b0738f)
    DownloadLine.State.Failed -> getString(Words.string.s_failed_031a8f0f)
    DownloadLine.State.Cancelled -> getString(Words.string.s_cancelled_d353a99e)
    DownloadLine.State.OnlyInPage -> getString(Words.string.s_downloads_onlyinpage_d60dd113)
}

internal object DownloadLook {
    fun glyph(line: DownloadLine): Glyph = when (line.state) {
        DownloadLine.State.Running -> Glyph.Downloads
        DownloadLine.State.Cancelled -> Glyph.Cancelled
        DownloadLine.State.Failed, DownloadLine.State.OnlyInPage -> Glyph.DidNotCome
        DownloadLine.State.Finished -> {
            val ending = line.name.substringAfterLast('.', "").lowercase()
            val kind = line.type.orEmpty()
            when {
                ending in ARCHIVES -> Glyph.ArchiveFile
                kind == "application/pdf" -> Glyph.PdfFile
                kind.startsWith("image/") -> Glyph.Photo
                kind.startsWith("video/") -> Glyph.FilmFile
                kind.startsWith("audio/") -> Glyph.AudioFile
                else -> Glyph.File
            }
        }
    }

    /** From 0 to 1. Nothing while the size is unknown. */
    fun part(line: DownloadLine): Float = line.size?.takeIf { it > 0 }?.let { (line.bytes.toDouble() / it).coerceIn(0.0, 1.0).toFloat() } ?: 0f

    /** Types of archives have no common beginning. */
    private val ARCHIVES = setOf("zip", "gz", "tgz", "tar", "bz2", "tbz", "xz", "txz", "7z", "rar", "zst")
}

/** The Downloads sheet (Downloads.swift, FE-012), the newest first: a tap opens a file; its menu shares it and deletes it. */
fun downloadsSheet(context: Context, name: String, menu: PlainMenu, list: DownloadList, actions: DownloadActions): SheetContent =
    ComposeSheetContent(context, name) { foot -> CompositionLocalProvider(LocalPlainMenu provides menu) { DownloadsScreen(list, actions, foot) } }

@Composable internal fun DownloadsScreen(list: DownloadList, actions: DownloadActions, foot: Dp) {
    val known by remember(list) { list.lines }.collectAsState(null)
    val lines = known?.asReversed()
    /** The file that was tapped has no app. */
    var hasNoApp by remember { mutableStateOf(false) }
    LaunchedEffect(list) { list.look() }
    val scope = rememberCoroutineScope()
    val way = remember { Way() }
    val open = { line: DownloadLine ->
        way.go(scope) {
            Signposter.event(Signposts.downloadPreview)
            if (!actions.open(line.id)) hasNoApp = true
        }
    }
    val share = { line: DownloadLine -> way.go(scope) { actions.share(line.id) } }

    Column(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }.testTag("downloads")) {
        SheetHeader(
            stringResource(Words.string.s_downloads_d5fdc1af),
            leading = {
                if (lines?.any { it.state != DownloadLine.State.Running } == true)
                    SheetHeaderButton(stringResource(Words.string.s_clear_83b12c22), id = "downloads.clear", spoken = stringResource(Words.string.s_clear_list_a2a6ef65), hint = stringResource(Words.string.s_removes_the_rows_the_files_stay_in_files_a2c92d0c), action = list::clear)
            },
            trailing = { SheetHeaderButton(stringResource(Words.string.s_done_11a6767d), isMain = true, id = "sheetDone", action = actions::done) },
        )
        Box(Modifier.weight(1f)) {
            if (lines != null) {
                Lines(lines, foot, list, open, share, actions)
                if (lines.isEmpty()) PaperEmptyState(stringResource(Words.string.s_files_you_download_show_up_here_92a4be59), Glyph.Downloads, Modifier.align(Alignment.Center).padding(bottom = foot))
            }
        }
    }

    if (hasNoApp) AskQuestion(noApp()) { hasNoApp = false }
}

/** One file at a time: a second tap while the first one is looked for opens nothing twice. */
private class Way {
    private var job: Job? = null
    fun go(scope: CoroutineScope, where: suspend () -> Unit) { if (job?.isActive != true) job = scope.launch { where() } }
}

@Composable private fun deleteQuestion(line: DownloadLine, delete: () -> Unit): Question {
    val title = stringResource(Words.string.s_delete_cff1e1fd, line.name)
    val message = stringResource(Words.string.s_the_file_is_removed_from_files_046e6907)
    val yes = stringResource(Words.string.s_delete_file_e1e5fe20)
    val cancel = stringResource(Words.string.s_cancel_19766ed6)
    return remember(line.id) { Question(title, message, listOf(Question.Answer(yes, isDestructive = true, id = "downloads.delete.confirm", delete)), cancel) }
}

@Composable private fun noApp(): Question {
    val words = stringResource(Words.string.s_downloads_noapp_99fb9c5f)
    val ok = stringResource(Words.string.s_ok_565339bc)
    return remember { Question(words, null, emptyList(), ok) }
}

@Composable private fun Lines(lines: List<DownloadLine>, foot: Dp, list: DownloadList, open: (DownloadLine) -> Unit, share: (DownloadLine) -> Unit, actions: DownloadActions) {
    val rows = rememberLazyListState()
    val swiped = remember { SwipedRows() }
    LaunchedEffect(rows.isScrollInProgress) { if (rows.isScrollInProgress) swiped.close() }
    /** The row that Delete File asks about. */
    var deletes by remember { mutableStateOf<UUID?>(null) }
    // A row that comes back does not ask again.
    LaunchedEffect(lines) {
        if (deletes != null && lines.none { it.id == deletes }) deletes = null
        swiped.keep(lines.map { it.id })
    }
    val place = Motion.reflow
    val showInFiles = {
        Signposter.event(Signposts.downloadShowInFiles)
        actions.showInFiles()
    }
    LazyColumn(Modifier.fillMaxSize().testTag("downloads.list"), rows, PaddingValues(SheetList.side.dp, SheetList.top.dp, SheetList.side.dp, SheetList.side.dp + foot)) {
        itemsIndexed(lines, { _, line -> line.id }, { _, _ -> "file" }) { at, line ->
            FileLine(
                line, lines.getOrNull(at + 1)?.id, CardPlace.of(at, lines.size), swiped, list, { open(line) }, { share(line) }, showInFiles,
                asks = deletes == line.id, { if (it) deletes = line.id else if (deletes == line.id) deletes = null }, Modifier.animateItem(placementSpec = place.spec()),
            )
        }
        if (lines.isNotEmpty()) item("showInFiles") {
            CardRow(CardPlace.Only, Modifier.animateItem(placementSpec = place.spec()).padding(top = SheetList.gap.dp).hinted(stringResource(Words.string.s_opens_the_downloads_folder_in_the_files_4f74f106)), id = "downloads.showInFiles", onClick = showInFiles) {
                FileRow(Glyph.Files, Palette.accentOnPaper) { Text(stringResource(Words.string.s_show_in_files_db665c44), style = words(TextStyle.Body, Palette.accentOnPaper)) }
            }
        }
    }
}

/** One file. [asks]: the question about Delete File points at it, and goes with it. */
@Composable private fun FileLine(
    line: DownloadLine, next: UUID?, place: CardPlace, swiped: SwipedRows, list: DownloadList, open: () -> Unit, share: () -> Unit, showInFiles: () -> Unit, asks: Boolean, ask: (Boolean) -> Unit, modifier: Modifier,
) {
    val isFile = line.state == DownloadLine.State.Finished
    val isRunning = line.state == DownloadLine.State.Running
    // Another state has another menu.
    val anchor = rememberMenuAnchor(line.id, line.state, line.canRetry)
    val deleteFile = stringResource(Words.string.s_delete_file_e1e5fe20)
    val delete = { ask(true) }
    val cancelDownload = stringResource(Words.string.s_cancel_download_c0c05b34)
    val retryDownload = stringResource(Words.string.s_retry_download_5e714709)
    val sections = when {
        isFile -> listOfNotNull(
            MenuSection(listOfNotNull(
                if (line.canOpen) MenuItem.Action(stringResource(Words.string.s_open_ed077f3d), glyph = Glyph.ShowItems, action = open) else null,
                MenuItem.Action(stringResource(Words.string.s_show_in_files_db665c44), glyph = Glyph.Files, action = showInFiles),
                if (line.canOpen) MenuItem.Action(stringResource(Words.string.s_share_29887a5f), glyph = Glyph.Share, action = share) else null,
            )),
            if (line.canDeleteFile) MenuSection(listOf(MenuItem.Action(deleteFile, glyph = Glyph.Delete, isDestructive = true, action = delete))) else null,
        )
        isRunning -> listOf(MenuSection(listOf(MenuItem.Action(cancelDownload, glyph = Glyph.Close, isDestructive = true) { list.cancel(line.id) })))
        line.canRetry -> listOf(MenuSection(listOf(MenuItem.Action(stringResource(Words.string.s_retry_942087cc), glyph = Glyph.Retry) { list.retry(line.id) })))
        else -> emptyList()
    }
    val opensMenu = {
        swiped.close()
        anchor.open(sections, line.name, ofRow = place)
    }
    SwipeRow(line.id, swiped, place, modifier.anchors(anchor), next, end = if (isFile && line.canDeleteFile) SwipeAction(deleteFile, Palette.destructive, action = delete) else null) {
        CardRow(
            place, if (isFile && line.canOpen || sections.isEmpty()) Modifier else Modifier.held(opensMenu), lineFrom = SheetList.inset + column() + Spacing.m, id = "downloadRow",
            onLongPress = if (isFile && line.canOpen) opensMenu else null, onClick = if (isFile && line.canOpen) open else null,
        ) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Spacing.m.dp), Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { FileWords(line, if (isFile && line.canOpen || sections.isEmpty()) null else opensMenu) }
                if (isRunning) EndButton(cancelDownload, Glyph.Dismiss, Palette.inkSecondary, "downloads.cancel") { list.cancel(line.id) }
                else if (line.canRetry) EndButton(retryDownload, Glyph.RetryDownload, Palette.accentOnPaper, "downloads.retry") { list.retry(line.id) }
            }
        }
    }
    if (asks) AskQuestion(deleteQuestion(line) { list.deleteFile(line.id) }, anchor) { ask(false) }
}

/** The menu of a row that a tap does nothing to: such a row is no button, and TalkBack finds the menu on its words. */
@Composable private fun Modifier.held(act: () -> Unit): Modifier {
    val now by rememberUpdatedState(act)
    val haptics = LocalHapticFeedback.current
    return pointerInput(Unit) {
        detectTapGestures(onLongPress = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            now()
        })
    }
}

@Composable private fun FileWords(line: DownloadLine, opensMenu: (() -> Unit)?) {
    val context = LocalContext.current
    val isFile = line.state == DownloadLine.State.Finished
    val isRunning = line.state == DownloadLine.State.Running
    val glyph = remember(line.state, line.name, line.type) { DownloadLook.glyph(line) }
    Box(Modifier.semantics(mergeDescendants = true) { if (opensMenu != null) onLongClick { opensMenu(); true } }) {
        FileRow(glyph, if (isFile) Palette.accentOnPaper else Palette.inkSecondary) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // The end of a name says what the file is.
                Text(line.name, style = words(TextStyle.Body, if (isFile || isRunning) Palette.ink else Palette.inkHalf).asHigh(), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                if (isRunning) ProgressLine(DownloadLook.part(line))
                Text(context.status(line), style = words(TextStyle.Footnote, Palette.inkHalf).asHigh().copy(fontFeatureSettings = "tnum"))
            }
        }
    }
}

/** Only to be seen: TalkBack would say each step, and the words under it say more. */
@Composable private fun ProgressLine(part: Float) = Box(
    Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Palette.paperHairline.color),
) { Box(Modifier.fillMaxHeight().fillMaxWidth(part).clip(CircleShape).background(Palette.accentOnPaper.color)) }

/** A file's symbol is larger than that of other rows, and Show in Files begins in the same line. */
@Composable private fun FileRow(glyph: Glyph, color: PlainColor, content: @Composable () -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Spacing.m.dp), Alignment.CenterVertically) {
    Box(Modifier.width(column().dp), Alignment.Center) { PlainGlyph(glyph, GlyphSize.File, null, color = color.color) }
    Box(Modifier.weight(1f)) { content() }
}

/** In dp; it grows with the text. */
@Composable private fun column(): Float = LocalContext.current.let { context -> with(LocalDensity.current) { maxOf(COLUMN.sp.toDp().value, GlyphSize.File.pixels(context).toDp().value) } }
private const val COLUMN = 32f

private const val END = 44f

/** Takes [side] dp of its row and is touched in all of its own size, so a button makes no row higher. */
private fun Modifier.standsIn(side: Float) = layout { measurable, limits ->
    val own = measurable.measure(limits.copy(minWidth = 0, minHeight = 0))
    val taken = side.dp.roundToPx()
    layout(taken, taken) { own.place((taken - own.width) / 2, (taken - own.height) / 2) }
}

@Composable private fun EndButton(name: String, glyph: Glyph, color: PlainColor, id: String, act: () -> Unit) {
    val touches = remember { MutableInteractionSource() }
    val isFocused by touches.collectIsFocusedAsState()
    val context = LocalContext.current
    // It grows with the words, as the file's symbol does.
    val sign = with(LocalDensity.current) { GlyphSize.File.pixels(context).toDp().value }
    Box(
        Modifier.standsIn(maxOf(END, sign)).testTag(id).clickable(touches, null, role = Role.Button, onClick = act).semantics { contentDescription = name }.size(maxOf(Metrics.tapTarget, sign).dp)
            .then(if (isFocused) Modifier.background(Palette.pressed.color, CircleShape) else Modifier).dims(touches),
        Alignment.Center,
    ) { PlainGlyph(glyph, GlyphSize.File, null, color = color.color) }
}

@Composable private fun words(style: TextStyle, color: PlainColor) = ComposeTextStyle(color = color.color, fontSize = style.sp.sp, fontWeight = FontWeight(style.weight))
