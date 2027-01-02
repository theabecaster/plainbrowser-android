package com.plainbrowser.ui.designsystem.compose

import android.app.UiAutomation
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.testing.phone.PhoneShell
import com.plainbrowser.ui.designsystem.CardDialog
import com.plainbrowser.ui.designsystem.CardDialog.Asks
import com.plainbrowser.ui.designsystem.CardField
import com.plainbrowser.ui.designsystem.GlassForTests
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.MotionPolicy
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.withPrivateLook
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** What a page says and asks, on a card of glass. Its pictures go into the app's folder `parts`. */
@RunWith(AndroidJUnit4::class)
class CardDialogOnThePhoneTest {
    @get:Rule val byDay = PhoneByDay()
    @get:Rule val motion = PhoneInMotion()
    @get:Rule val copies = WindowCopies()

    @Before fun glass() = onMain { GlassForTests.set(isOpaque = false) }
    @After fun asThePhoneHasIt() = onMain { GlassForTests.set(isOpaque = null) }

    private class Stage(val activity: ComponentActivity, val dialog: CardDialog, val done: MutableList<String>) {
        val density get() = activity.resources.displayMetrics.density
        fun part(id: Int) = dialog.findViewById<View>(id)!!
        val title get() = part(android.R.id.title) as TextView
        val message get() = part(android.R.id.message) as TextView
        val yes get() = part(android.R.id.button1) as TextView
        val no get() = part(android.R.id.button2) as TextView
        /** The answers' part, and over it the words with the fields: both scroll in a low window. */
        val foot get() = yes.parent.parent as ScrollView
        val card get() = foot.parent as ViewGroup
        val roll get() = card.getChildAt(0) as ScrollView
        val paper get() = card.parent as View
        val stands get() = dialog.isShowing && paper.alpha == 1f && paper.scaleX == 1f && paper.translationY == 0f && yes.height > 0
    }

    private fun View.place() = RectF().also { val at = IntArray(2); getLocationOnScreen(at); it.set(at[0].toFloat(), at[1].toFloat(), at[0] + width * 1f, at[1] + height * 1f) }

    private fun asking(fontScale: Float = 1f, isPrivate: Boolean = false, ground: Int = 0xFFFFFFFF.toInt(), make: Context.(MutableList<String>) -> Asks, test: (Stage) -> Unit) = inWindow { activity ->
        val stage = onMain {
            activity.window.setDecorFitsSystemWindows(false)
            val large = activity.createConfigurationContext(Configuration(activity.resources.configuration).also { it.fontScale = fontScale })
            // The phone may have another text size of its own.
            val context = (if (fontScale == activity.resources.configuration.fontScale) activity else object : ContextThemeWrapper(activity, 0) { override fun getResources() = large.resources }).withPrivateLook(isPrivate)
            val page = FrameLayout(context).apply { setBackgroundColor(ground) }
            activity.setContentView(page)
            page
        }
        frames(5)
        val done = mutableListOf<String>()
        val dialog = onMain { CardDialog(stage.context, stage, stage.context.make(done)).apply { setOnDismissListener { done += "gone" }; show() } }
        try { test(Stage(activity, dialog, done)) } finally { onMain { dialog.dismiss() } }
    }

    private fun says(done: MutableList<String>, title: String? = "localhost:59443", message: String? = "Leave without saving?", no: String? = "Cancel") =
        Asks(title, message, "OK", no, isTitleAnAddress = true, onNo = { done += "no" }) { done += "yes" }

    private fun Stage.stands() = eventually("it stands", true) { stands }

    @Test fun itHasTheIPhonesPlaceAndMeasures() = asking(make = { says(it) }) { stage ->
        stage.stands()
        onMain {
            val dp = stage.density
            val (title, message, no, yes) = listOf(stage.title, stage.message, stage.no, stage.yes).map { it.place() }
            val wide = minOf(320f, stage.activity.window.decorView.width / dp - 32)
            assertEquals("as wide as the iPhone's, or as the window lets it", wide, (yes.right - no.left) / dp + 32, 1f)
            assertEquals("beside the words", 30f, (title.left - no.left) / dp + 16, 0.5f)
            assertEquals("capsules", Math.round((wide - 40) / 2).toFloat().let { listOf(it, 48f, it, 48f) }, listOf(no.width(), no.height(), yes.width(), yes.height()).map { Math.round(it / dp).toFloat() })
            assertEquals("the main answer is the stronger one", listOf(500, 600), listOf(stage.no, stage.yes).map { it.typeface.weight })
            assertEquals("between them", 8f, (yes.left - no.right) / dp, 0.5f)
            assertEquals("the answers' row", no.top, yes.top, 0f)
            assertEquals("a card of one line each is the iPhone's 152 high", 152f, (yes.bottom - title.top) / dp + 22.7f + 16, 1f)
            assertTrue("under the title", message.top > title.bottom)
            val bars = stage.activity.window.decorView.rootWindowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val middle = (bars.top + stage.activity.window.decorView.height - bars.bottom) / 2f
            assertEquals("in the middle of what the bars leave", middle, (title.top - 22.7f * dp + yes.bottom + 16 * dp) / 2, dp)
        }
    }

    /** As the iPhone's Rename Favorite: 20 from the title to the field and from the field to the answers. */
    @Test fun aSheetsQuestionHasItsTitleInTheMiddleAndItsTintForTheAnswers() {
        for (isPrivate in listOf(false, true)) asking(isPrivate = isPrivate, make = {
            Asks("Rename Favorite", null, "Rename", "Cancel", isYesMain = false, isOfASheet = true, fields = listOf(CardField(this, InputType.TYPE_CLASS_TEXT, "Name").apply { setText("Birds") })) {}
        }) { stage ->
            stage.stands()
            onMain {
                val title = stage.part(android.R.id.message) as TextView
                val words = title.layout.run { title.place().left + title.totalPaddingLeft + (getLineLeft(0) + getLineRight(0)) / 2 }
                assertEquals("private $isPrivate", (stage.no.place().left + stage.yes.place().right) / 2, words, stage.density)
                assertEquals("in the letters of the text", 400, title.typeface.weight)
                val tint = Palette.accentOnPaper[Look.of(stage.yes.context)]
                assertEquals(listOf(tint, tint), listOf(stage.no, stage.yes).map { it.currentTextColor })
                val dp = stage.density
                assertEquals("under the field", 20.4f, (stage.yes.place().top - stage.field.place().bottom) / dp, 1f)
                assertEquals("both rows", 116.3f, (stage.yes.place().bottom - stage.field.place().top) / dp, 1f)
            }
        }
    }

    @Test fun aTitleOfTwoLinesBeginsAtTheSide() = asking(make = { Asks("Plain couldn\u2019t change your favorites. Try again.", null, "OK", isOfASheet = true) {} }) { stage ->
        stage.stands()
        onMain {
            val title = stage.part(android.R.id.message) as TextView
            assertEquals(2, title.layout.lineCount)
            assertEquals(listOf(0f, 0f), List(2, title.layout::getLineLeft))
            assertEquals("down to the answer", 20.3f, (stage.yes.place().top - title.place().bottom) / stage.density, 1f)
        }
    }

    @Test fun anAnswerIsSaidOnceAndThenItGoes() {
        for (isYes in listOf(true, false)) asking(make = { says(it) }) { stage ->
            stage.stands()
            val said = listOf(if (isYes) "yes" else "no", "heard")
            onMain {
                stage.dialog.answered = { stage.done += "heard" }
                val (one, other) = if (isYes) stage.yes to stage.no else stage.no to stage.yes
                one.performClick()
                one.performClick()
                other.performClick()
                assertTrue("it goes with its motion", stage.dialog.isShowing)
                assertEquals("and carries nothing", said, stage.done.toList())
            }
            eventually("it is gone", false) { stage.dialog.isShowing }
            eventually("once", said + "gone") { stage.done.toList() }
        }
    }

    @Test fun backIsNoAnswerAndATouchBesideItIsNothing() = asking(make = { says(it) }) { stage ->
        stage.stands()
        val _ = shell("input tap 30 ${onMain { (stage.title.place().top - 100 * stage.density).toInt() }}")
        frames(40)
        assertTrue("it still asks", onMain { stage.stands })
        onMain {
            stage.dialog.answered = { stage.done += "heard" }
            stage.dialog.cancel()
            assertEquals("that is known at once", listOf("heard"), stage.done.toList())
        }
        eventually("no answer", listOf("heard", "gone")) { stage.done.toList() }
    }

    /** What a frame shows: how large the card is, and how much of it is there. */
    private class Frame(val at: Long, val scale: Float, val ink: Float)

    private fun Stage.framesUntil(isOver: Stage.() -> Boolean): List<Frame> {
        val seen = mutableListOf<Frame>()
        val end = SystemClock.uptimeMillis() + 3000
        while (!onMain { paper.run { seen += Frame(SystemClock.uptimeMillis(), scaleX, alpha) }; isOver() }) {
            assertTrue("it comes to rest", SystemClock.uptimeMillis() < end)
            frames(1)
        }
        return seen
    }

    /** As in a film of the iPhone: larger and unseen at first, smaller and there on one spring with no bounce, and it goes in its own size. */
    @Test fun itComesFromLargerAndGoesInItsOwnSize() {
        for (time in 1..3) asking(make = { says(it) }) { stage ->
            val coming = stage.framesUntil { stands }
            val said = coming.joinToString { "${it.at - coming[0].at}: ${it.scale} ${it.ink}" }
            note("question comes: $said")
            assertTrue("it is seen on its way: $said", coming.any { it.ink in 0.05f..0.95f })
            for ((one, next) in coming.zipWithNext()) assertTrue("no bounce: $said", next.scale <= one.scale && next.ink >= one.ink && next.scale >= 1f)
            for (frame in coming) assertEquals("one spring: $said", 1.2f - 0.2f * frame.ink, frame.scale, 0.002f)
            SystemClock.sleep(700) // it rests, for the film
            onMain { stage.no.performClick() }
            val going = stage.framesUntil { !dialog.isShowing }
            note("question goes: ${going.joinToString { "${it.at - going[0].at}: ${it.scale} ${it.ink}" }}")
            for (frame in going) assertEquals("its own size", 1f, frame.scale, 0f)
            SystemClock.sleep(500) // it rests, for the film
        }
    }

    /** A window that ends takes the card along that is on its way out, and leaves a question alone that has no answer: whoever asked sees to that. */
    @Test fun itGoesWithItsWindowOnceItIsAnswered() {
        for (isAnswered in listOf(true, false)) asking(make = { says(it) }) { stage ->
            stage.stands()
            onMain {
                if (isAnswered) stage.yes.performClick()
                stage.activity.setContentView(FrameLayout(stage.activity))
                assertEquals(!isAnswered, stage.dialog.isShowing)
            }
        }
    }

    /** One picture for an opening, and one for a change of the phone's look, which changes the card's and its dimming at once. */
    @Test fun itsGlassAsksForOnePicture() {
        copies.hold()
        // In the phone's own text size: the context of another one hears nothing of the night.
        asking(fontScale = instrumentation.targetContext.resources.configuration.fontScale, make = { says(it) }) { stage ->
            stage.stands()
            frames(10)
            assertEquals(1, copies.count)
            copies.letGo()
            eventually("the picture", true) { GlassForTests.behind(stage.dialog) != null }
            setNight("yes")
            eventually("one more", 2) { copies.count }
            frames(20)
            assertEquals(2, copies.count)
            copies.letGo()
            eventually("the next picture", true) { GlassForTests.behind(stage.dialog) != null }
            onMain { stage.dialog.dismiss() }
            eventually("nothing is left of them", true) { copies.areGone() }
        }
    }

    @Test fun withoutASurfaceItIsOpaque() = inWindow { activity ->
        val page = onMain { FrameLayout(activity).also(activity::setContentView) }
        frames(5)
        activity.losesItsSurface()
        onMain {
            val dialog = CardDialog(activity, page, says(mutableListOf())).apply { show() }
            assertEquals(listOf(true, null, true), listOf(dialog.isShowing, GlassForTests.behind(dialog), copies.areGone()))
            dialog.dismiss()
        }
    }

    /** Android throws once the window is ready and its picture on the way. */
    @Test fun whereItCannotBeShownNothingOfItStays() {
        copies.hold()
        inWindow { activity ->
            val page = onMain { FrameLayout(activity).also(activity::setContentView) }
            frames(5)
            val dialog = onMain { CardDialog(ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_DeviceDefault), page, says(mutableListOf())) }
            assertFalse(onMain { dialog.comes() })
            assertEquals("its picture was on the way", 1, copies.count)
            copies.letGo()
            eventually("and is not kept", true) { copies.areGone() }
            // Android's own `isShowing` stays true after a throw.
            assertEquals(listOf(false, null), onMain { listOf(dialog.window!!.decorView.isAttachedToWindow, GlassForTests.behind(dialog)) })
        }
    }

    /** The other way in which Android says it. */
    @Test fun withoutADisplayItIsNotShown() = inWindow { activity ->
        val page = onMain {
            object : FrameLayout(activity) {
                override fun addOnLayoutChangeListener(listener: OnLayoutChangeListener) = throw WindowManager.InvalidDisplayException("gone")
            }.also(activity::setContentView)
        }
        frames(5)
        val dialog = onMain { CardDialog(activity, page, says(mutableListOf())) }
        assertEquals(listOf(false, false), onMain { listOf(dialog.comes(), dialog.isShowing) })
    }

    /** No picture of a window that has not its new size yet, and one as soon as it has. */
    @Test fun itsPictureWaitsForTheWindowUnderIt() {
        copies.hold()
        inWindow { activity ->
            val page = onMain { FrameLayout(activity).also(activity::setContentView) }
            frames(5)
            val dialog = onMain { CardDialog(activity, page, says(mutableListOf())).apply { show() } }
            try {
                eventually("the first", 1) { copies.count }
                frames(10)
                onMain { page.layoutParams = page.layoutParams.apply { height = 300 } }
                eventually("the old size is gone", 300) { page.height }
                frames(20)
                copies.letGo()
                frames(10)
                assertEquals("none of another size", listOf(1, null, true), listOf(copies.count, onMain { GlassForTests.behind(dialog) }, copies.areGone()))
                onMain {
                    page.setBackgroundColor(Color.BLUE)
                    page.layoutParams = page.layoutParams.apply { height = FrameLayout.LayoutParams.MATCH_PARENT }
                }
                eventually("one of the new size", 2) { copies.count }
                copies.letGo()
                eventually("it is there", true) { GlassForTests.behind(dialog) != null }
                val seen = onMain { GlassForTests.behind(dialog)!!.run { getPixel(width / 2, height / 2) } }
                assertTrue("of a frame in that size: %08X".format(seen), Color.blue(seen) > Color.red(seen) + 40)
            } finally { onMain { dialog.dismiss() } }
        }
    }

    /** The first frame in another place begins where the card was. */
    @Test fun itRisesFromWhereItWas() = asking(make = { says(it) }) { stage ->
        stage.stands()
        var first: Float? = null
        val before = onMain {
            val decor = stage.dialog.window!!.decorView
            decor.viewTreeObserver.addOnPreDrawListener { if (first == null && stage.card.top != 0 && stage.paper.translationY != 0f) first = stage.card.place().top; true }
            val top = stage.card.place().top
            stage.card.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (first == null) first = stage.card.place().top }
            stage.dialog.clearPart = Rect(0, 0, decor.width, decor.height / 2)
            top
        }
        eventually("it is laid out", true) { first != null }
        stage.stands()
        assertEquals(before, first!!, 1f)
        assertTrue("and it rose", onMain { stage.card.place().top } < before - 20 * stage.density)
    }

    /** Beside a fold it stands in the middle of the clear half, and goes to the other one though the window stays as large. */
    @Test fun besideAFoldItStandsInTheClearHalf() = asking(make = { says(it) }) { stage ->
        stage.stands()
        val (wide, high) = onMain { stage.activity.window.decorView.run { width to height } }
        for (half in listOf(Rect(0, 0, wide, high / 2), Rect(0, high / 2, wide, high), Rect(wide / 2, 0, wide, high), Rect(0, 0, wide / 2, high))) {
            onMain { stage.dialog.clearPart = half }
            stage.stands()
            val card = onMain { stage.card.place() }
            assertTrue("$card in $half", RectF(half).contains(card))
            if (half.width() < wide) assertEquals("in its middle", half.exactCenterX(), card.centerX(), 1f)
        }
    }

    private val asks = "127.0.0.1 asks you to sign in, and your password would go out in the clear, so anybody on the way could read it."

    private val asksShortly = "127.0.0.1 asks you to sign in, and your password would be sent unencrypted."

    private fun Context.signsIn(asks: String = this@CardDialogOnThePhoneTest.asks) = Asks("Sign In", asks, "Sign In", "Cancel", isOneWhole = true, fields = List(2) { EditText(this) }) {}

    /** Every letter of the line that says who asks. The empty part over them may be out of sight. */
    private fun TextView.saysWhoAsks(): Boolean {
        val seen = Rect()
        val letters = Rect().also { paint.getTextBounds("$text", 0, layout.getLineEnd(0), it) }
        return getLocalVisibleRect(seen) && seen.top <= layout.getLineBaseline(0) + letters.top && seen.bottom >= layout.getLineBottom(0)
    }

    /** All of its line with the caret. */
    private fun EditText.isSeen(): Boolean {
        val seen = Rect()
        val line = layout.getLineForOffset(maxOf(0, selectionEnd))
        return getLocalVisibleRect(seen) && seen.top <= totalPaddingTop + layout.getLineTop(line) && seen.bottom >= totalPaddingTop + layout.getLineBottom(line)
    }

    /** In a low window the warning stands at the top of the card as it comes, with who asks in its first line, and both answers are whole over the keyboard. */
    private fun Stage.keepsItsWarning(where: String) {
        val window = { dialog.window!!.decorView }
        eventually("$where: the keyboard", true) { window().rootWindowInsets.isVisible(WindowInsets.Type.ime()) }
        assertFalse("$where: the keyboard covers the whole window", onMain { activity.getSystemService(InputMethodManager::class.java).isFullscreenMode })
        stands()
        frames(20)
        onMain {
            val seen = Rect()
            val keyboard = window().run { height - rootWindowInsets.getInsets(WindowInsets.Type.ime()).bottom }
            val sizes = "the card ${card.height}, the words' part ${roll.height}, the answers' ${foot.height}, over $keyboard"
            assertTrue("$where: its words are seen, $sizes", message.getGlobalVisibleRect(seen))
            assertTrue("$where: the line that says who asks, $seen, $sizes", message.saysWhoAsks())
            if (roll.canScrollVertically(1)) assertFalse("$where: the title is rolled out", title.getGlobalVisibleRect(seen))
            assertEquals("$where: no part of the words scrolls alone", message.height, (message.parent as View).height)
            for (answer in listOf(no, yes)) {
                assertTrue("$where: ${answer.text}", answer.getGlobalVisibleRect(seen))
                assertEquals("$where: all of ${answer.text}, $sizes", answer.height, seen.height())
                assertTrue("$where: over the keyboard, $seen over $keyboard", seen.bottom <= keyboard)
            }
            val free = window().rootWindowInsets.getInsets(WindowInsets.Type.displayCutout()).top
            assertTrue("$where: under the camera", card.place().top >= free + 3 * density)
            val from = roll.scrollY
            roll.scrollTo(0, 0)
            assertTrue("$where: the title comes back", title.getGlobalVisibleRect(seen))
            roll.scrollTo(0, 100_000)
            val last = fields.last()
            assertTrue("$where: down to the last field", last.getGlobalVisibleRect(seen) && seen.height() >= minOf(last.height.toFloat(), roll.height - 5 * density))
            roll.scrollTo(0, from)
        }
    }

    /** 220 dp is the lowest half of a divided screen that Android gives. Its keyboard lies under that half. */
    @Test fun aPasswordsQuestionKeepsItsWarningInALowWindow() = inALowWindow(1f)

    @Test fun inALowWindowItDoesWithLargeLettersToo() = inALowWindow(2f)

    private fun inALowWindow(scale: Float) {
        asking(fontScale = scale, make = { signsIn() }) { stage ->
            onMain {
                val top = stage.dialog.window!!.decorView.rootWindowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).top
                stage.dialog.clearPart = Rect(0, 0, stage.activity.window.decorView.width, maxOf(top, 0) + (220 * stage.density).toInt())
                stage.field.requestFocus()
            }
            stage.keepsItsWarning("220 dp high, letters $scale")
        }
    }

    /** The card stands already, and the keyboard comes over its part of the window, which stays as large as it was. */
    @Test fun theKeyboardThatComesLaterLeavesTheAnswersInReach() = asking(make = { signsIn() }) { stage ->
        val keyboard = WindowInsets.Type.ime()
        val decor = stage.dialog.window!!.decorView
        onMain { stage.field.requestFocus() }
        eventually("the keyboard", true) { decor.rootWindowInsets.isVisible(keyboard) && decor.rootWindowInsets.getInsets(keyboard).bottom > 0 }
        frames(30)
        val foot = onMain { decor.height - decor.rootWindowInsets.getInsets(keyboard).bottom }
        onMain {
            stage.dialog.window!!.insetsController!!.hide(keyboard)
            stage.dialog.clearPart = Rect(0, foot - (220 * stage.density).toInt(), decor.width, minOf(decor.height, foot + (200 * stage.density).toInt()))
        }
        // Android may bring it once more as the window gets its focus.
        eventually("no keyboard, and the card has its room", true) {
            if (decor.rootWindowInsets.isVisible(keyboard)) stage.dialog.window!!.insetsController!!.hide(keyboard)
            !decor.rootWindowInsets.isVisible(keyboard) && stage.card.height > 220 * stage.density
        }
        stage.stands()
        val (size, card) = onMain { (decor.width to decor.height) to stage.card.height }
        onMain { stage.dialog.window!!.insetsController!!.show(keyboard) }
        stage.keepsItsWarning("the keyboard came later")
        assertEquals("the window is as large as before", size, onMain { decor.width to decor.height })
        onMain { stage.card.height }.let { assertTrue("the card had more room before: $card, then $it", it < card) }
    }

    @Test fun aPasswordsQuestionKeepsItsWarningOnThePhonesSide() = onItsSide(1f)

    @Test fun itDoesWithLargeLettersToo() = onItsSide(2f)

    private fun onItsSide(scale: Float) = onItsSide(scale, asks) { stage ->
        frames(40)
        File(File(instrumentation.targetContext.getExternalFilesDir(null), "parts").apply { mkdirs() }, "dialog-low-$scale.png").outputStream().use {
            // The automation that turned the phone: another kind would turn it back.
            instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        stage.keepsItsWarning("on its side, letters $scale")
    }

    /** The server's name, and the first field's line under a warning of two lines. */
    @Test fun onThePhonesSideTheFirstFieldsLineIsSeenToo() = onItsSide(1f, asksShortly) { stage ->
        onMain {
            assertEquals("a warning of two lines", 2, stage.message.lineCount)
            assertTrue("who asks", stage.message.saysWhoAsks())
            assertTrue("the field's line, its words' part ${stage.roll.height}", stage.field.isSeen())
        }
    }

    @Test fun nobodyTypesUnseenOnThePhonesSide() = typesOnItsSide(1f)

    @Test fun norWithLargeLetters() = typesOnItsSide(2f)

    private fun typesOnItsSide(scale: Float) = onItsSide(scale, asksShortly) { stage ->
        val first = stage.field
        val last = stage.fields.last()
        fun isSeen(what: String, field: EditText) {
            val wanted = "has the focus, and all of the line with the caret is seen"
            eventually(what, wanted) {
                if (field.isFocused && field.isSeen()) wanted
                else Rect().let { seen -> field.getLocalVisibleRect(seen); "focus ${stage.fields.indexOfFirst { it.isFocused }}, seen $seen of ${field.height}, rolled ${stage.roll.scrollY} of ${stage.roll.getChildAt(0).height} in ${stage.roll.height}" }
            }
            // A roll may still be under way, and would take the next tap's place with it.
            var at = onMain { stage.roll.scrollY }
            var still = 0
            eventually("$what: it rests", true) { stage.roll.scrollY.let { if (it == at) still++ else { at = it; still = 0 } }; still > 20 }
            onMain { assertTrue("$what: at its rest too", field.isSeen()) }
        }
        /** Only the upper edge of the field is in sight. */
        fun tapsAtItsEdge(field: EditText) {
            val (x, y) = onMain {
                val edge = (8 * stage.density).toInt()
                val rect = Rect(0, 0, field.width, field.height).also { stage.roll.offsetDescendantRectToMyCoords(field, it) }
                stage.roll.scrollTo(0, rect.top + edge - stage.roll.height)
                assertFalse("only its edge is seen", field.isSeen())
                stage.roll.place().let { it.centerX().toInt() to (it.bottom - edge / 2).toInt() }
            }
            val _ = PhoneShell.ask(instrumentation.uiAutomation, "input tap $x $y")
        }
        onMain { first.append("h") }
        isSeen("the first letter", first)
        // Its line was in sight already.
        if (scale == 1f) onMain { assertTrue("who asks stays", stage.message.saysWhoAsks()) }
        onMain { first.onEditorAction(EditorInfo.IME_ACTION_NEXT) }
        isSeen("Next", last)
        tapsAtItsEdge(first)
        isSeen("a tap on the other field", first)
        tapsAtItsEdge(first)
        isSeen("a tap on the field with the focus", first)
    }

    private fun onItsSide(scale: Float, asks: String, test: (Stage) -> Unit) {
        try {
            asking(fontScale = scale, make = { signsIn(asks) }) { stage ->
                // As the app does: the field has the focus as the question comes.
                onMain { stage.field.requestFocus() }
                // With the launcher in front Android keeps the phone upright.
                PhoneSettings.setRotation(isTurned = true)
                eventually("on its side", true) { listOf(stage.activity.window, stage.dialog.window!!).all { it.decorView.run { width > height } } }
                onMain { stage.dialog.window!!.insetsController!!.show(WindowInsets.Type.ime()) }
                eventually("the keyboard", true) { stage.dialog.window!!.decorView.rootWindowInsets.isVisible(WindowInsets.Type.ime()) }
                stage.stands()
                test(stage)
            }
        } finally {
            PhoneSettings.setRotation(isTurned = false)
            inWindow { activity -> eventually("upright for the next case", true) { activity.window.decorView.run { height > width } } }
        }
    }

    /** On its side a phone has no room to give away: a card that does not fit goes up to the window's edge. One that fits stays under the clock. */
    @Test fun onlyACardThatDoesNotFitTakesTheStatusBarsRoom() {
        try {
            asking(make = { says(it) }) { stage ->
                PhoneSettings.setRotation(isTurned = true)
                eventually("on its side", true) { listOf(stage.activity.window, stage.dialog.window!!).all { it.decorView.run { width > height } } }
                stage.stands()
                val decor = stage.dialog.window!!.decorView
                val bar = onMain { decor.rootWindowInsets.getInsets(WindowInsets.Type.statusBars()).top }
                assertEquals("there is a bar, and no camera under it", true to 0, (bar > 0) to onMain { decor.rootWindowInsets.getInsets(WindowInsets.Type.displayCutout()).top })
                val whole = onMain { stage.card.height }
                fun place(bottom: Float): RectF {
                    onMain { stage.dialog.clearPart = Rect(0, 0, decor.width, bottom.toInt()) }
                    frames(5)
                    // It goes to its new place in a motion.
                    stage.stands()
                    return onMain { RectF(0f, 0f, stage.card.width * 1f, stage.card.height * 1f).apply { offset(0f, IntArray(2).also(stage.card::getLocationInWindow)[1].toFloat()) } }
                }
                place(bar + whole + 17 * stage.density).let {
                    assertEquals("it fits", whole * 1f, it.height(), 0f)
                    assertTrue("under the bar, $it", it.top >= bar + 7 * stage.density)
                }
                place(bar + whole + 10 * stage.density).let {
                    assertEquals("whole, in the bar's room", whole * 1f, it.height(), 0f)
                    assertTrue("$it", it.top < bar + 7 * stage.density)
                }
                place(whole - 20 * stage.density).let { assertEquals("as far as the edge", 4 * stage.density, it.top, 1f) }
            }
        } finally {
            PhoneSettings.setRotation(isTurned = false)
            inWindow { activity -> eventually("upright for the next case", true) { activity.window.decorView.run { height > width } } }
        }
    }

    /** Upright the clock stays, and no page's words reach over it. */
    @Test fun anUprightPhonesClockStaysClearOfTheLongestWords() = asking(make = { says(it, message = "The heron waits. ".repeat(180).take(3000)) }) { stage ->
        stage.stands()
        onMain {
            val bar = stage.dialog.window!!.decorView.rootWindowInsets.getInsets(WindowInsets.Type.statusBars()).top
            assertTrue("its words scroll", (stage.message.parent as View).canScrollVertically(1))
            assertTrue("${stage.card.place()} under $bar", stage.card.place().top >= bar + 7 * stage.density)
        }
    }

    /** A field that is touched rolls only as far as it needs. */
    @Test fun aFieldTouchedLaterLeavesTheWarningWhereThereIsRoom() = asking(make = { signsIn() }) { stage ->
        fun touch(field: View) {
            val (x, y) = onMain { Rect().also { assertTrue(field.getGlobalVisibleRect(it)) }.let { it.centerX() to it.centerY() } }
            val _ = shell("input tap $x $y")
        }
        stage.stands()
        val first = stage.field
        val last = stage.fields.last()
        onMain {
            // Room for the warning and the first field, and for a part of the second one.
            val top = stage.dialog.window!!.decorView.rootWindowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).top
            stage.dialog.clearPart = Rect(0, 0, stage.activity.window.decorView.width, top + (stage.message.height + (8 + 4 + 16.5f + 48 + 24 + 68 + 8) * stage.density).toInt())
        }
        frames(20)
        val from = onMain { stage.roll.scrollY }
        fun seesWhoAsks() = onMain { stage.message.saysWhoAsks() && Rect().let { stage.message.getLocalVisibleRect(it) && it.bottom >= stage.message.height } }
        assertTrue("the warning stands there", seesWhoAsks() && from > 0)
        touch(first)
        frames(60)
        assertEquals("the first field is there already", from, onMain { stage.roll.scrollY })
        assertTrue("and the warning", seesWhoAsks())
        touch(last)
        eventually("the second one has the focus, and is whole", last.height) { Rect().let { if (last.isFocused && last.getGlobalVisibleRect(it)) it.height() else 0 } }
        assertTrue("no further than it needs", onMain { stage.roll.scrollY } - from <= 30 * stage.density)
    }

    /** What is typed is seen: the card stays at its warning only until the person does something. */
    @Test fun whatIsTypedIsSeenInALowWindow() = asking(fontScale = 2f, make = { signsIn() }) { stage ->
        onMain {
            stage.dialog.clearPart = Rect(0, 0, stage.activity.window.decorView.width, (260 * stage.density).toInt())
            stage.field.requestFocus()
        }
        stage.stands()
        assertTrue("its warning is seen first", onMain { stage.message.saysWhoAsks() })
        onMain { stage.field.append("heron") }
        eventually("its field is in sight", true) { Rect().let { stage.field.getGlobalVisibleRect(it) && it.height() >= stage.field.lineHeight } }
    }

    /** Whoever takes it away waits for no motion. */
    @Test fun dismissedItIsGoneAtOnce() = asking(make = { says(it) }) { stage ->
        stage.stands()
        onMain { stage.dialog.dismiss(); assertFalse(stage.dialog.isShowing) }
        eventually("told", listOf("gone")) { stage.done.toList() }
    }

    /** The longest name that a site can have, at twice the text size: it is cut nowhere, and the answers stay in the window. */
    @Test fun theSiteIsWholeAtTheLargestText() {
        val host = List(4) { "a".repeat(61) }.joinToString(".") + ".com"
        for (name in listOf("the.longest.name.of.a.site.that.a.person.reads.example.com", host)) asking(fontScale = 2f, make = { says(it, name, "Leave without saving? ".repeat(20)) }) { stage ->
            stage.stands()
            onMain {
                assertEquals(name, "${stage.title.text}")
                assertEquals("no line is cut", 0, (0 until stage.title.lineCount).sumOf { stage.title.layout.getEllipsisCount(it) })
                val roll = stage.title.parent as ScrollView
                assertTrue("seen whole, or it scrolls", roll.height == stage.title.height || roll.canScrollVertically(1))
                assertTrue("the page's words have room", (stage.message.parent as View).height > 48 * stage.density)
                assertTrue("in the window", stage.yes.place().bottom < stage.activity.window.decorView.height && stage.no.place().bottom < stage.activity.window.decorView.height)
            }
        }
    }

    /** Long words scroll between the site and the answers, which stay. */
    @Test fun longWordsScrollUnderTheSite() = asking(make = { says(it, message = "The heron stands in the shallow water and waits. ".repeat(80)) }) { stage ->
        stage.stands()
        onMain {
            val before = stage.title.place()
            val roll = stage.message.parent as ScrollView
            assertTrue(roll.canScrollVertically(1))
            roll.scrollTo(0, 100_000)
            assertEquals(before, stage.title.place())
            assertEquals("down to the last line", stage.message.height - roll.height, roll.scrollY)
            assertEquals("its lines are as far apart as the iPhone's", 20f, stage.message.layout.run { getLineBaseline(3) - getLineBaseline(2) } / stage.density, 0.5f)
        }
    }

    @Test fun withKeysItBeginsAtTheMainAnswer() {
        try {
            instrumentation.setInTouchMode(false)
            asking(make = { says(it) }) { stage ->
                eventually("the answer has the focus", true) { stage.stands && stage.yes.isFocused }
                onMain { assertFalse("the words are not marked", stage.roll.defaultFocusHighlightEnabled) }
            }
            asking(make = { CardDialog.Asks("Delete it?", null, yes = "Delete", no = "Cancel", isYesMain = false, isDestructive = true) {} }) { stage ->
                eventually("nothing is deleted by Enter alone", true) { stage.stands && stage.no.isFocused }
                onMain { assertTrue("red", stage.yes.currentTextColor != stage.no.currentTextColor) }
            }
        } finally { instrumentation.setInTouchMode(true) }
    }

    /** As the iPhone's Rename Favorite in its larger sizes: wider, and the main answer over the other, though both are short. */
    @Test fun atTheLargestTextTheAnswersStandUnderEachOther() {
        for ((scale, isLargest) in listOf(1.3f to false, 2f to true)) asking(fontScale = scale, make = { says(it, no = "No") }) { stage ->
            stage.stands()
            onMain {
                val (no, yes) = stage.no.place() to stage.yes.place()
                assertEquals("under each other at $scale", isLargest, no.top >= yes.bottom)
                val room = stage.activity.window.decorView.width / stage.density - 32
                assertEquals("the card at $scale", minOf(if (isLargest) 366f else 320f, room), (maxOf(no.right, yes.right) - minOf(no.left, yes.left)) / stage.density + 32, 1f)
            }
        }
    }

    /** Answers that are too long for half of the card stand under each other, the main one first. */
    @Test fun longAnswersStandUnderEachOther() = asking(make = { Asks("localhost", null, "Permitir en este sitio", "No permitir en este sitio") {} }) { stage ->
        stage.stands()
        onMain {
            assertEquals(8f, (stage.no.place().top - stage.yes.place().bottom) / stage.density, 0.5f)
            assertEquals("a title alone is in regular letters", 400, stage.message.typeface.weight)
            assertEquals("and as far over the answers as the iPhone's", 19.4f, (stage.yes.place().top - stage.message.place().bottom) / stage.density, 0.5f)
            assertEquals("TalkBack reads them so too", stage.yes.id, stage.no.accessibilityTraversalAfter)
        }
        try {
            // Under a finger no answer takes the focus.
            instrumentation.setInTouchMode(false)
            eventually("a key", false) { stage.yes.isInTouchMode }
            onMain { assertEquals("and a key goes down", stage.no, stage.yes.focusSearch(View.FOCUS_FORWARD)) }
        } finally { instrumentation.setInTouchMode(true) }
        assertEquals("alone the title is what is asked", "localhost", onMain { "${stage.message.text}" })
    }

    /** The card stays clear of the keyboard, with the field and the answers on it. */
    @Test fun aFieldBringsTheKeyboard() = asking(make = { Asks("localhost", "What shall we call you?", "OK", "Cancel", isYesMain = false, fields = listOf(EditText(this).apply { setText("Heron") })) {} }) { stage ->
        onMain { stage.field.requestFocus() }
        eventually("the keyboard", true) { stage.dialog.window!!.decorView.rootWindowInsets.isVisible(WindowInsets.Type.ime()) }
        stage.stands()
        onMain {
            val decor = stage.dialog.window!!.decorView
            val keyboard = decor.height - decor.rootWindowInsets.getInsets(WindowInsets.Type.ime()).bottom
            assertTrue("${stage.yes.place()} over $keyboard", stage.yes.place().bottom + 16 * stage.density <= keyboard + 1)
        }
    }

    @Test fun itsFieldsHaveTheCaretOfEveryField() {
        for (isPrivate in listOf(false, true)) asking(isPrivate = isPrivate, make = { signsIn() }) { stage ->
            stage.stands()
            onMain {
                val accent = Palette.accent[Look.of(stage.field.context)]
                assertEquals("private $isPrivate", listOf(accent, accent), stage.fields.map { (it.textCursorDrawable as? GradientDrawable)?.color?.defaultColor })
            }
        }
    }

    private val Stage.fields get() = card.edits()
    private val Stage.field get() = fields.first()

    private fun ViewGroup.edits(): List<EditText> = (0 until childCount).map(::getChildAt).flatMap { if (it is EditText) listOf(it) else (it as? ViewGroup)?.edits().orEmpty() }

    /** The clock's signs stay as the window under it has them. */
    @Test fun theSignsOfTheStatusBarStay() {
        for (isLight in listOf(true, false)) inWindow { activity ->
            val dialog = onMain {
                val page = FrameLayout(activity)
                activity.setContentView(page)
                activity.window.insetsController!!.setSystemBarsAppearance(if (isLight) APPEARANCE_LIGHT_STATUS_BARS else 0, APPEARANCE_LIGHT_STATUS_BARS)
                CardDialog(activity, page, says(mutableListOf())).apply { show() }
            }
            frames(10)
            assertEquals(isLight, onMain { dialog.window!!.insetsController!!.systemBarsAppearance and APPEARANCE_LIGHT_STATUS_BARS != 0 })
            onMain { dialog.dismiss() }
        }
    }

    @Test fun talkBackHearsTheSiteFirst() = asking(make = { says(it) }) { stage ->
        stage.stands()
        onMain {
            assertEquals("localhost:59443", "${stage.dialog.window!!.attributes.title}")
            assertTrue(stage.title.createAccessibilityNodeInfo().isHeading)
            assertEquals("android.widget.Button", stage.yes.createAccessibilityNodeInfo().className)
        }
    }

    /** With no site to name, the system hears nothing of the page's words. */
    @Test fun theWindowsTitleIsNeverThePages() = asking(make = { says(it, title = null, message = "Plain needs your password. ".repeat(400)) }) { stage ->
        eventually("it stands", true) { stage.dialog.isShowing && stage.yes.height > 0 }
        assertFalse(onMain { "needs" in "${stage.dialog.window!!.attributes.title}" })
    }

    @Test fun pictures() {
        val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "parts").apply { mkdirs() }
        val reader = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        for (name in listOf("day", "night", "night-over-white", "private", "day-contrast", "night-contrast", "large")) {
            val isNight = name.startsWith("night")
            setNight(if (isNight) "yes" else "no")
            setContrast(if (name.endsWith("contrast")) "1.0" else "0.0")
            eventually("the look", isNight) { instrumentation.targetContext.resources.configuration.isNightModeActive }
            val ground = if (isNight && name != "night-over-white") 0xFF101418.toInt() else 0xFFFFFFFF.toInt()
            val kinds = mapOf<String, Context.(MutableList<String>) -> Asks>(
                "say" to { Asks("localhost:59443", "Your seat is kept for ten minutes.", "OK", isTitleAnAddress = true) {} },
                "confirm" to { says(it) },
                "long" to { Asks("localhost:59443", "The heron stands in the shallow water and waits. ".repeat(12), "OK", isTitleAnAddress = true) {} },
                "allow" to { Asks("Allow meet.example.com to use your camera and microphone?", null, "Allow", "Don't Allow") {} },
            )
            for ((kind, make) in kinds) asking(fontScale = if (name == "large") 2f else 1f, isPrivate = name == "private", ground = ground, make = make) { stage ->
                stage.stands()
                frames(20)
                File(folder, "dialog-$name-$kind.png").outputStream().use { reader.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
        assertFalse(onMain { MotionPolicy.reduces })
    }
}
