package com.plainbrowser.ui.designsystem.compose

import android.text.InputType
import android.view.ViewTreeObserver
import android.widget.EditText
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.plainbrowser.ui.designsystem.BorderedButton
import com.plainbrowser.ui.designsystem.CardDialog
import com.plainbrowser.ui.designsystem.CardField
import com.plainbrowser.ui.designsystem.MenuPresence
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PlainMenu
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.comesWith
import kotlinx.coroutines.awaitCancellation

/**
 * A question with its answers, in the order they stand (FeatureUI/Passport/AccessibleQuestion.swift). [cancel] stands last, and is the answer of whoever
 * pulls the sheet down or goes back.
 *
 * @property field a line of text that the first answer takes, with its name: the keyboard's Done gives that answer. Only in the middle of the window
 */
class Question(val title: String, val message: String?, val answers: List<Answer>, val cancel: String, val field: Field? = null, val cancelled: () -> Unit = {}) {
    class Field(val name: String, val text: TypedText)

    class Answer(val title: String, val isDestructive: Boolean = false, val id: String? = null, val action: () -> Unit)

    companion object {
        private const val SHEET_FROM = 1.5f

        /** From this text size on a dialog has no room for its words and answers, and the question is a sheet that scrolls. Asked once, as it comes up. */
        fun isSheet(fontScale: Float) = fontScale >= SHEET_FROM
    }
}

/** What stands in a question's line of text, with the caret: the line's own while it is on the screen, for a window that goes keeps it before its line is taken down. */
class TypedText(words: String, start: Int = words.length, end: Int = words.length) {
    private var line: EditText? = null
    private var kept = Triple(words, start, end)
    internal val now get() = line?.run { Triple("$text", selectionStart, selectionEnd) } ?: kept
    val words get() = now.first

    internal fun goesInto(line: EditText) {
        val (words, start, end) = now
        // Android cuts what is in one line to 5,000 characters, and the answer would take the rest away.
        line.filters = emptyArray()
        line.setText(words)
        line.setSelection(start.coerceIn(0, line.length()), end.coerceIn(0, line.length()))
        this.line = line
    }

    internal fun leaves(line: EditText) {
        if (this.line !== line) return
        kept = now
        this.line = null
    }
}

/** What is being typed in a question about the row [id] of a list. */
class RowDraft private constructor(val id: Long, val text: TypedText) {
    constructor(id: Long, text: String) : this(id, TypedText(text))

    internal companion object {
        /** The row with its text: one without the other could put the words of one row into the question about the next. */
        val saver = Saver<RowDraft?, Any>(
            save = { draft -> draft?.run { text.now.let { (words, start, end) -> arrayListOf<Any>(id, words, start, end) } } },
            restore = { kept -> (kept as? List<*>)?.let { (id, text, start, end) -> RowDraft(id as Long, TypedText(text as String, start as Int, end as Int)) } },
        )
    }
}

/** The question that a sheet asks about one of its rows, null while there is none. It is there again in a window that Android has made anew. */
@Composable fun rememberRowDraft(): MutableState<RowDraft?> = rememberSaveable(stateSaver = RowDraft.saver) { mutableStateOf(null) }

/** One answer for one question: the first one counts, and it happens once [leave] has let the question go, so what it opens never meets it. */
class QuestionTurns(private val question: Question, private val leave: () -> Unit) {
    private var answer: (() -> Unit)? = null
    private var isOver = false
    internal val isSettled get() = answer != null || isOver

    fun choose(answer: Question.Answer) = settle(answer.action)
    fun cancel() = settle(question.cancelled)

    private fun settle(with: () -> Unit) {
        if (isSettled) return
        answer = with
        leave()
    }

    /** The sheet is gone, by an answer or by a finger. */
    fun gone() {
        if (isOver) return
        isOver = true
        (answer ?: question.cancelled)()
    }
}

/**
 * What a question says in its own sheet: the words, which scroll where they need more than there is, and under them the answers, which stay in sight. Where
 * even they need more, in a low window at the largest text, they scroll too, and a part of the words is still seen. As high as both, so the sheet that
 * holds it is fitted to it.
 */
@Composable fun QuestionContent(question: Question, turns: QuestionTurns, modifier: Modifier = Modifier) = Layout(
    modifier = modifier.fillMaxWidth().testTag("plainQuestion"),
    contents = listOf(
        {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(start = Spacing.xl.dp, end = Spacing.xl.dp, top = Spacing.xl.dp, bottom = Spacing.l.dp),
                Arrangement.spacedBy(Spacing.m.dp),
            ) {
                Text(question.title, Modifier.semantics { heading() }, style = style(TextStyle.Title2, Palette.ink).copy(fontWeight = FontWeight.Bold))
                question.message?.let { Text(it, style = style(TextStyle.Body, Palette.inkSecondary)) }
            }
        },
        {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(start = Spacing.xl.dp, end = Spacing.xl.dp, top = Spacing.m.dp, bottom = Spacing.l.dp),
                Arrangement.spacedBy(Spacing.s.dp),
            ) {
                for (answer in question.answers) AnswerButton(answer.title, answer.isDestructive, answer.id) { turns.choose(answer) }
                AnswerButton(question.cancel, isDestructive = false, id = null, turns::cancel)
            }
        },
    ),
) { (words, answers), constraints ->
    val width = constraints.maxWidth
    fun needs(part: List<Measurable>) = part.first().maxIntrinsicHeight(width)
    val (first, second) = QuestionPlace.heights(needs(words), needs(answers), if (constraints.hasBoundedHeight) constraints.maxHeight else null)
    val upper = words.first().measure(Constraints.fixed(width, first))
    val lower = answers.first().measure(Constraints.fixed(width, second))
    layout(width, first + second) {
        upper.place(0, 0)
        lower.place(0, first)
    }
}

/** [question] in Plain's own sheet, in a window of its own, which scrolls at the largest text. */
@Composable private fun AskInSheet(question: Question, gone: () -> Unit) {
    val turns = remember(question) { question.turns(gone) }
    PlainDialog(turns::cancel) {
        QuestionContent(question, turns, Modifier.semantics { testTagsAsResourceId = true }.widthIn(max = 360.dp).clip(RoundedCornerShape(SheetList.corner.dp)).background(Palette.paperCard.color))
    }
}

/** [gone] takes the question off the screen; the answer runs right after that. */
private fun Question.turns(gone: () -> Unit): QuestionTurns {
    lateinit var turns: QuestionTurns
    turns = QuestionTurns(this) {
        gone()
        turns.gone()
    }
    return turns
}

/**
 * [question] in the middle of the window, as the iPhone's `alert`: its first answer, and beside it the way out, which Back is too. A window made anew shows it
 * again, with what was typed.
 *
 * @param gone the question is over; the answer runs right after that, while the card still goes
 */
@Composable fun AskQuestion(question: Question, gone: () -> Unit) {
    val isGone by rememberUpdatedState(gone)
    val view = LocalView.current
    val context = LocalContext.current
    val menu = LocalPlainMenu.current
    DisposableEffect(question) {
        val window = view.rootView
        val turns = question.turns { isGone() }
        val line = question.field?.let { field -> CardField(context, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, field.name).also { it.id = android.R.id.edit; field.text.goesInto(it) } }
        val answer = question.answers.firstOrNull()
        val dialog = CardDialog(
            context, window,
            CardDialog.Asks(
                question.title, question.message, yes = answer?.title ?: question.cancel, no = if (answer == null) null else question.cancel, isYesMain = false, isOfASheet = true, isDestructive = answer?.isDestructive == true,
                fields = listOfNotNull(line),
            ) { answer?.let(turns::choose) },
        )
        // It is heard after an answer too, and then nothing is left to cancel.
        dialog.answered = turns::cancel
        val follows = ViewTreeObserver.OnGlobalLayoutListener { dialog.clearPart = menu?.clearPart }
        follows.onGlobalLayout()
        window.viewTreeObserver.addOnGlobalLayoutListener(follows)
        // Where Android has taken the window, nobody has answered: the next one asks again.
        val _ = dialog.comesWith(listOfNotNull(line))
        onDispose {
            window.viewTreeObserver.removeOnGlobalLayoutListener(follows)
            line?.let { question.field?.text?.leaves(it) }
            // One that has its answer goes by itself, with its motion.
            if (!turns.isSettled) dialog.dismiss()
        }
    }
}

/**
 * [question] on a small card that points at what asked it (`confirmationDialog`), over it where there is room. Nothing behind it grows dark, and it has no
 * Cancel: a touch beside it and Back are the way out. With larger text it grows, and scrolls where the window ends.
 *
 * In a window made anew it waits until that is in sight. It ends without an answer if the person does something else in the sheet first, or whoever asks takes it away.
 *
 * @param at where it points: the row's own content or the button
 * @param changesForm it is the other form from [Question.isSheet] on: only where the iPhone's is an `AccessibleQuestion`
 * @param gone the question is over; the answer runs right after that, while the card still goes
 */
@Composable fun AskQuestion(question: Question, at: MenuAnchor, changesForm: Boolean = false, gone: () -> Unit) {
    val fontScale = LocalDensity.current.fontScale
    val isSheet = remember(question, at) { changesForm && Question.isSheet(fontScale) }
    if (isSheet) return AskInSheet(question, gone)
    if (!at.canAsk) return AskQuestion(question, gone)
    val isGone by rememberUpdatedState(gone)
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(question, at) {
        fun isEnding() = lifecycle.currentState == Lifecycle.State.DESTROYED
        var isAsked = false
        var card: PlainMenu.Opening? = null
        try {
            if (!at.untilInSight(view)) return@LaunchedEffect
            // A menu that led here goes first: both are the window's one card.
            MenuPresence.untilClosed()
            isAsked = true
            card = at.ask(question, ::isEnding) { isGone() }
            awaitCancellation()
        } finally {
            card?.close()
            if (!isAsked && !isEnding()) {
                isGone()
                question.cancelled()
            }
        }
    }
}

/** How a question's room is shared, in pixels. */
internal object QuestionPlace {
    /** The answers get what they need, as long as a third is left for the words, or all that those need. [room]: null where there is no end to it. */
    fun heights(words: Int, answers: Int, room: Int?): Pair<Int, Int> {
        if (room == null || words + answers <= room) return words to answers
        val second = minOf(answers, room - minOf(words, room / 3))
        return room - second to second
    }
}

/** The iPhone's bordered button: the words in a colour on a capsule of the same colour, thinned. */
@Composable private fun AnswerButton(words: String, isDestructive: Boolean, id: String?, onClick: () -> Unit) {
    val touches = remember { MutableInteractionSource() }
    Box(
        Modifier.fillMaxWidth().then(if (id != null) Modifier.testTag(id) else Modifier).clickable(touches, null, role = Role.Button, onClick = onClick).dims(touches)
            .background((if (isDestructive) Palette.destructive else Palette.ink).color.copy(alpha = BorderedButton.GROUND), RoundedCornerShape(50)).heightIn(min = 50.dp).padding(horizontal = Spacing.l.dp, vertical = 10.dp),
        Alignment.Center,
    ) { Text(words, style = style(TextStyle.Headline, if (isDestructive) BorderedButton.destructive else Palette.ink), textAlign = TextAlign.Center) }
}
