package com.plainbrowser.ui.designsystem.compose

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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.plainbrowser.ui.designsystem.BorderedButton
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.TextStyle

/**
 * A question with its answers, in the order they stand (FeatureUI/Passport/AccessibleQuestion.swift). [cancel] stands last, and is the answer of whoever
 * pulls the sheet down or goes back.
 */
class Question(val title: String, val message: String?, val answers: List<Answer>, val cancel: String, val cancelled: () -> Unit = {}) {
    class Answer(val title: String, val isDestructive: Boolean = false, val id: String? = null, val action: () -> Unit)

    companion object {
        private const val SHEET_FROM = 1.5f

        /** From this text size on a dialog has no room for its words and answers, and the question is a sheet that scrolls. Asked once, as it comes up. */
        fun isSheet(fontScale: Float) = fontScale >= SHEET_FROM
    }
}

/** One answer for one question: the first one counts, and it happens once the sheet is gone, so what it opens never meets the sheet. */
class QuestionTurns(private val question: Question, private val leave: () -> Unit) {
    private var answer: (() -> Unit)? = null
    private var isOver = false

    fun choose(answer: Question.Answer) = settle(answer.action)
    fun cancel() = settle(question.cancelled)

    private fun settle(with: () -> Unit) {
        if (answer != null || isOver) return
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

/**
 * [question] over the sheet that asks it, in a window of its own, which scrolls at the largest text.
 *
 * @param gone takes it off the screen; the answer runs after that
 */
@Composable fun AskQuestion(question: Question, gone: () -> Unit) {
    val turns = remember(question) {
        lateinit var turns: QuestionTurns
        turns = QuestionTurns(question) {
            gone()
            turns.gone()
        }
        turns
    }
    PlainDialog(turns::cancel) {
        QuestionContent(question, turns, Modifier.widthIn(max = 360.dp).clip(RoundedCornerShape(SheetList.corner.dp)).background(Palette.paperCard.color))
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
