package com.plainbrowser.ui.feature.sheets

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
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
import com.plainbrowser.ui.designsystem.compose.ComposeSheetContent
import com.plainbrowser.ui.designsystem.compose.LocalPlainMenu
import com.plainbrowser.ui.designsystem.compose.MinusMark
import com.plainbrowser.ui.designsystem.compose.PageRowLabel
import com.plainbrowser.ui.designsystem.compose.PaperEmptyState
import com.plainbrowser.ui.designsystem.compose.Question
import com.plainbrowser.ui.designsystem.compose.ReadFailed
import com.plainbrowser.ui.designsystem.compose.Reorder
import com.plainbrowser.ui.designsystem.compose.ReorderHandle
import com.plainbrowser.ui.designsystem.compose.ReorderRules
import com.plainbrowser.ui.designsystem.compose.RowDraft
import com.plainbrowser.ui.designsystem.compose.SheetHeader
import com.plainbrowser.ui.designsystem.compose.SheetHeaderButton
import com.plainbrowser.ui.designsystem.compose.SheetList
import com.plainbrowser.ui.designsystem.compose.SwipeAction
import com.plainbrowser.ui.designsystem.compose.SwipeRow
import com.plainbrowser.ui.designsystem.compose.SwipedRows
import com.plainbrowser.ui.designsystem.compose.anchors
import com.plainbrowser.ui.designsystem.compose.minusWidth
import com.plainbrowser.ui.designsystem.compose.rememberMenuAnchor
import com.plainbrowser.ui.designsystem.compose.rememberReorder
import com.plainbrowser.ui.designsystem.compose.rememberRowDraft
import com.plainbrowser.ui.designsystem.compose.reorders
import com.plainbrowser.ui.designsystem.compose.spec

/** The Favorites sheet (FavoritesEditor.swift, FE-009): a tap opens a page; Edit shows what deletes and moves a row, and a tap renames it. */
fun favoritesSheet(context: Context, name: String, menu: PlainMenu, model: FavoritesModel, actions: PageListActions, of: ProfileID?): SheetContent =
    ComposeSheetContent(context, name, of) { foot -> CompositionLocalProvider(LocalPlainMenu provides menu) { FavoritesScreen(model, actions, foot) } }

@Composable internal fun FavoritesScreen(model: FavoritesModel, actions: PageListActions, foot: Dp) {
    val state by model.state.collectAsState()
    var isEditing by remember { mutableStateOf(false) }
    var renamed by rememberRowDraft()
    DisposableEffect(model) {
        model.load()
        onDispose(model::close)
    }
    LaunchedEffect(state.rows.isEmpty()) { if (state.rows.isEmpty()) isEditing = false }

    Column(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }.testTag("favorites")) {
        SheetHeader(
            stringResource(Words.string.s_favorites_7a1f2a83),
            leading = { if (!isEditing && state.rows.isNotEmpty()) SheetHeaderButton(stringResource(Words.string.s_edit_464c4ffd), id = "favorites.edit") { isEditing = true } },
            // While editing it ends that, and not the sheet.
            trailing = { SheetHeaderButton(stringResource(Words.string.s_done_11a6767d), isMain = true, id = "sheetDone") { if (isEditing) isEditing = false else actions.done() } },
        )
        Box(Modifier.weight(1f)) {
            FavoriteList(state.rows, isEditing, foot, model, actions) { renamed = RowDraft(it.id, it.name) }
            val middle = Modifier.align(Alignment.Center).padding(bottom = foot)
            when {
                state.hasFailed -> ReadFailed(stringResource(Words.string.s_plain_couldnt_load_your_favorites_f7ba4162), Glyph.Favorite, stringResource(Words.string.s_try_again_df0fe9e0), middle, model::load)
                state.isEmpty -> {
                    val pattern = stringResource(Words.string.s_tap_on_a_page_then_favorite_df1d6946, SIGN)
                    PaperEmptyState(stringResource(Words.string.s_tap_more_on_a_page_then_favorite_295dbd31), Glyph.Favorite, middle, shown = Glyph.More to { pattern.replace(SIGN, it) })
                }
            }
        }
    }

    renamed?.let { draft ->
        val row = state.rows.find { it.id == draft.id }
        // After Android has made the window anew the list is read first, and the row may have gone.
        if (row != null) AskQuestion(renameQuestion(draft) { model.rename(row, it) }) { renamed = null }
        else LaunchedEffect(state.isLoaded, state.hasFailed) { if (state.isLoaded && !state.hasFailed) renamed = null }
    }
    if (state.couldNotChange) {
        val words = stringResource(Words.string.s_plain_couldnt_change_your_favorites_try_9b5f1f52)
        val ok = stringResource(Words.string.s_ok_565339bc)
        AskQuestion(remember { Question(words, null, emptyList(), ok, cancelled = model::told) }) { }
    }
}

/** Holds the control's place in the sentence until its symbol stands there. */
private const val SIGN = "\u0001"

@Composable private fun renameQuestion(draft: RowDraft, rename: (String) -> Unit): Question {
    val title = stringResource(Words.string.s_rename_favorite_22072e8c)
    val name = stringResource(Words.string.s_name_dcd1d522)
    val yes = stringResource(Words.string.s_rename_3064d79a)
    val cancel = stringResource(Words.string.s_cancel_19766ed6)
    return remember(draft) { Question(title, null, listOf(Question.Answer(yes, id = "favorites.rename") { rename("${draft.text.text}") }), cancel, Question.Field(name, draft.text)) }
}

/**
 * @property after the rows above its place, the nearest first
 * @property over the list that it was dropped in
 */
private data class Moving(val id: Long, val after: List<Long>, val over: List<FavoriteRow>? = null)

@Composable private fun FavoriteList(rows: List<FavoriteRow>, isEditing: Boolean, foot: Dp, model: FavoritesModel, actions: PageListActions, rename: (FavoriteRow) -> Unit) {
    val list = rememberLazyListState()
    val swiped = remember { SwipedRows() }
    LaunchedEffect(list.isScrollInProgress, isEditing) { swiped.close() }
    var moving by remember { mutableStateOf<Moving?>(null) }
    /** As the finger has them, also in a list that is read anew under it. After the drop, until the list has the move itself. */
    val order = remember(rows, moving) { moving?.takeIf { it.over == null || it.over === rows }?.let { ReorderRules.behind(rows, it.id, it.after, FavoriteRow::id) } ?: rows }
    val reorder = rememberReorder(
        list,
        moved = { key, to -> moving = Moving(key as Long, order.map { it.id }.minus(key).let { it.take(to.coerceIn(0, it.size)) }.asReversed()) },
        dropped = { key ->
            moving?.takeIf { it.id == key && it.over == null }?.let {
                moving = it.copy(over = rows)
                model.move(it.id, it.after)
            }
        },
        left = { moving = null },
    )
    val place = Motion.reflow
    LazyColumn(Modifier.fillMaxSize().testTag("favorites.list"), list, PaddingValues(SheetList.side.dp, SheetList.top.dp, SheetList.side.dp, SheetList.side.dp + foot)) {
        itemsIndexed(order, { _, row -> row.id }) { index, row ->
            FavoriteLine(
                row, order.getOrNull(index + 1)?.id, index, order.size, isEditing, swiped, reorder, model, actions, { rename(row) },
                Modifier.reorders(row.id, reorder, Modifier.animateItem(placementSpec = place.spec())),
            )
        }
    }
}

@Composable private fun FavoriteLine(
    row: FavoriteRow, next: Long?, index: Int, count: Int, isEditing: Boolean, swiped: SwipedRows, reorder: Reorder, model: FavoritesModel, actions: PageListActions, rename: () -> Unit, modifier: Modifier,
) {
    val anchor = rememberMenuAnchor(row.id)
    val open = stringResource(Words.string.s_open_ed077f3d)
    val renames = stringResource(Words.string.s_rename_3064d79a)
    val copy = stringResource(Words.string.s_copy_link_724e78a3)
    val delete = stringResource(Words.string.s_delete_e2d0a549)
    val up = stringResource(Words.string.s_list_moveup_c574d154)
    val down = stringResource(Words.string.s_list_movedown_3ee20720)
    val place = CardPlace.of(index, count)
    val moves = if (!isEditing) emptyList() else listOfNotNull(
        CustomAccessibilityAction(up) { model.move(row, index - 1); true }.takeIf { index > 0 },
        CustomAccessibilityAction(down) { model.move(row, index + 1); true }.takeIf { index < count - 1 },
    )
    SwipeRow(
        row.id, swiped, place, modifier.anchors(anchor), next, start = SwipeAction(renames, Palette.accentOnPaper, Glyph.Edit, rename), end = SwipeAction(delete, Palette.destructive) { model.delete(row) }, isSwiped = !isEditing,
    ) {
        CardRow(place, Modifier.semantics { if (moves.isNotEmpty()) customActions = moves }, lineFrom = SheetList.inset + if (isEditing) minusWidth() + BESIDE else 0f, id = "favoriteRow", onClick = { if (isEditing) rename() else actions.open(row.url) }, onLongPress = {
            swiped.close()
            anchor.open(
                listOf(
                    MenuSection(listOf(
                        MenuItem.Action(open, glyph = Glyph.Open) { actions.open(row.url) }, MenuItem.Action(renames, glyph = Glyph.Edit, action = rename),
                        MenuItem.Action(copy, glyph = Glyph.CopyLink) { actions.copy(row.url) },
                    )),
                    MenuSection(listOf(MenuItem.Action(delete, glyph = Glyph.Delete, isDestructive = true) { model.delete(row) })),
                ), row.name, ofRow = place,
            )
        }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val comes = Motion.reflow
                AnimatedVisibility(isEditing, enter = fadeIn(comes.spec()) + expandHorizontally(comes.spec(), Alignment.Start), exit = fadeOut(comes.spec()) + shrinkHorizontally(comes.spec(), Alignment.Start)) {
                    // TalkBack deletes by the row's actions.
                    MinusMark(Modifier.clearAndSetSemantics {}.clickable(remember { MutableInteractionSource() }, null) { swiped.show(row.id) }.padding(end = BESIDE.dp))
                }
                PageRowLabel(row.name, row.address, Modifier.weight(1f))
                AnimatedVisibility(isEditing, enter = fadeIn(comes.spec()), exit = fadeOut(comes.spec())) { ReorderHandle(row.id, reorder) }
            }
        }
    }
}

/** Between the minus and the words, in dp. */
private const val BESIDE = 18f
