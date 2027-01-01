package com.plainbrowser.ui.designsystem.compose

import android.graphics.RectF
import android.view.View
import android.view.ViewTreeObserver
import android.view.animation.AnimationUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.plainbrowser.ui.designsystem.HeldRow
import com.plainbrowser.ui.designsystem.Menu
import com.plainbrowser.ui.designsystem.MenuItem
import com.plainbrowser.ui.designsystem.MenuSection
import com.plainbrowser.ui.designsystem.PlainMenu
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** The part of a screen that the window's menu opens at, and that takes it along when it goes. */
class MenuAnchor internal constructor(private val menu: PlainMenu?) {
    private var there: LayoutCoordinates? = null
    private var opening: PlainMenu.Opening? = null

    /**
     * @param name what TalkBack calls it
     * @param ofRow the row itself was held, and has this place in its card: it stays to be seen, and the menu stands beside it
     */
    fun open(sections: List<MenuSection>, name: String, ofRow: CardPlace? = null) {
        opening = menu?.open(Menu(sections, hasAccentSigns = ofRow != null), name, isBeside = ofRow != null, rowCorner = if (ofRow == null || ofRow == CardPlace.Middle) HeldRow.CORNER else SheetList.corner, button = ::place)
    }

    /**
     * @param isEnding the window goes, and its question with it: nobody has answered, and the next Activity of the window asks it again
     * @param gone runs once, as the person answers or as the question is off the screen; the answer runs after that, and waits for no motion
     */
    internal fun ask(question: Question, isEnding: () -> Boolean, gone: () -> Unit): PlainMenu.Opening? {
        val menu = menu ?: return null
        lateinit var turns: QuestionTurns
        var hasGone = false
        // Once: whoever asked may ask the next question by then.
        fun ends() {
            if (isEnding()) return
            if (!hasGone) { hasGone = true; gone() }
            turns.gone()
        }
        // The card stays until the turns have the answer, and it is they who close it: whatever closes it without one is the way out.
        turns = QuestionTurns(question) { opening?.close(); ends() }
        val answers = question.answers.map { MenuItem.Action(it.title, id = it.id, isDestructive = it.isDestructive, keepsOpen = true) { turns.choose(it) } }
        return menu.open(Menu.asking(question.title, question.message, answers), question.title, closed = ::ends, button = ::place).also { opening = it }
    }

    val canAsk get() = menu != null

    /** False where nothing of it is in sight. Compose cuts it at its own view, which a sheet that comes up still has below the window. */
    private fun place(at: RectF): Boolean {
        val bounds = there?.takeIf { it.isAttached }?.boundsInWindow()?.takeUnless { it.isEmpty } ?: return false
        val window = menu?.rootView ?: return false
        at.set(bounds.left, bounds.top, bounds.right, bounds.bottom)
        return at.intersects(0f, 0f, window.width.toFloat(), window.height.toFloat())
    }

    /**
     * Goes on once something of it is in sight and stands still, at once where it has its place already. It looks as [view]'s window draws: a sheet that
     * comes up moves it without a layout, and a window at rest costs nothing.
     *
     * @return false: the person did something else in the sheet first, and nothing may come up later
     */
    internal suspend fun untilInSight(view: View): Boolean {
        val last = RectF()
        if (place(last)) return true
        val host = generateSequence(view.parent) { it.parent }.firstOrNull { it is PlainComposeHost } as PlainComposeHost?
        return suspendCancellableCoroutine { waiter ->
            var unhand = { }
            val frames = view.viewTreeObserver
            val now = RectF()
            var since = 0L
            val looks = object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    // A window may be drawn twice in one frame, and nothing has moved by then.
                    val frame = AnimationUtils.currentAnimationTimeMillis()
                    if (!place(now)) last.setEmpty()
                    else if (now == last && frame != since) {
                        ends()
                        waiter.resume(true)
                    } else {
                        if (now != last) since = frame
                        last.set(now)
                        view.postInvalidateOnAnimation()
                    }
                    return true
                }

                /** The window's own, also after the view has left it. */
                fun ends() {
                    unhand()
                    (if (frames.isAlive) frames else view.viewTreeObserver).removeOnPreDrawListener(this)
                }
            }
            host?.onHand {
                looks.ends()
                waiter.resume(false)
            }?.let { unhand = it }
            frames.addOnPreDrawListener(looks)
            waiter.invokeOnCancellation { looks.ends() }
        }
    }

    internal fun stands(there: LayoutCoordinates) {
        this.there = there
        opening?.moves()
    }

    internal fun close() { opening?.close() }
}

/** @param keys what the menu is of: when one changes, the menu goes */
@Composable fun rememberMenuAnchor(vararg keys: Any?): MenuAnchor {
    val menu = LocalPlainMenu.current
    val anchor = remember(menu, *keys) { MenuAnchor(menu) }
    DisposableEffect(anchor) { onDispose(anchor::close) }
    return anchor
}

fun Modifier.anchors(anchor: MenuAnchor) = onGloballyPositioned(anchor::stands)
