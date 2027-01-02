package com.plainbrowser.ui.shell

import android.accessibilityservice.AccessibilityServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.graphics.Rect
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.EditText
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.FieldText
import com.plainbrowser.core.browsercore.InlineCompletion
import com.plainbrowser.testing.phone.SteadyFrames
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.SearchGround
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** The open address field on a phone. Its keys come over the connection that a keyboard gets, so it is the same with every keyboard. */
@RunWith(AndroidJUnit4::class)
class AddressFieldTest {
    private val asked = mutableListOf<String>()
    private val doing = object : AddressFieldActions {
        override fun typed(text: String) = Unit
        override fun entered(text: String) { asked += "go $text" }
        override fun completed(completion: InlineCompletion) { asked += "go ${completion.url}" }
        override fun copied(address: String) { asked += "copy $address" }
        override fun closed() { asked += "close" }
        override fun dictate() = Unit
        override fun changedByHand() = Unit
    }

    private class Shown(val field: AddressField, val keys: InputConnection, val info: EditorInfo, val picture: () -> Bitmap) {
        val text get() = field.text
        fun written() = onMain { "${text.text}" }
        fun drawn() = onMain { text.drawnCompletion }

        /** The rows of what is typed arrive, with [address] on top. */
        fun rows(address: String = "https://github.com/") = onMain {
            val typed = "${text.text}"
            text.completions.offer(InlineCompletion(typed, "github.com/heron".removePrefix(typed).takeIf { typed.isNotEmpty() && "github.com/heron".startsWith(typed) } ?: "", address).takeIf { it.suffix.isNotEmpty() }, typed)
        }
    }

    private fun inField(
        text: String = "", pageAddress: String? = null, widthDp: Int? = null, fontScale: Float = 1f, isPrivate: Boolean = false, language: String = "en", touched: Double = 0.5, isDark: Boolean = isPrivate, test: (Shown) -> Unit,
    ) = inWindow { activity ->
        val density = activity.resources.displayMetrics.density
        val shown = onMain {
            val field = AddressField(activity.looking(isDark = isDark, isPrivate = isPrivate, fontScale = fontScale, language = language), (44 * density).toInt(), doing)
            field.layoutDirection = field.resources.configuration.layoutDirection
            activity.setContentView(FrameLayout(activity).apply {
                addView(field, FrameLayout.LayoutParams(widthDp?.let { (it * density).toInt() } ?: FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
            })
            field.dispatchApplyWindowInsets(WindowInsets.Builder().build())
            field.open(FieldText(text, 0, text.length), pageAddress, touched)
            field.text.requestFocus()
            val info = EditorInfo()
            Shown(field, field.text.onCreateInputConnection(info)!!, info, activity::picture)
        }
        frames(2)
        test(shown)
    }

    // --- The caret ---

    /** 2 wide and 22 high with round ends at the usual size, and higher with the text, as on the iPhone's pictures. */
    /** The system's own text colour, as in the rows under the field. */
    @Test
    fun whatIsTypedIsBlackOrWhite() {
        for ((isDark, isPrivate, colour) in listOf(Triple(false, false, Color.BLACK), Triple(true, false, Color.WHITE), Triple(true, true, Color.WHITE))) {
            inField("heron", isDark = isDark, isPrivate = isPrivate) { shown -> assertEquals("dark $isDark, private $isPrivate", colour, onMain { shown.text.currentTextColor }) }
        }
    }

    /** The sign at the field's end, as it is drawn on the field: the iPhone's glass darkens it by night and lets the field's own colour into it by day. */
    @Test
    fun theQuietSignsAreTheIPhones() = theSigns(day = 0x999080, night = 0x597080, private = 0x6E6E6E)

    @Test
    fun inHigherContrastTheSignsHaveTheSystemsColour() = inHigherContrast { theSigns(day = 0x636164, night = 0xA7AEBB, private = 0xAEAEB4) }

    private fun theSigns(day: Int, night: Int, private: Int) {
        for ((isDark, isPrivate, colour) in listOf(Triple(false, false, day), Triple(true, false, night), Triple(true, true, private))) inField("heron", isDark = isDark, isPrivate = isPrivate) { shown ->
            val sign = onMain { shown.field.findViewById<View>(R.id.fieldClear) }
            eventually("Clear is there", 1f) { sign.alpha }
            // The field has no ground of its own, and a colour that lets one through is only itself over it.
            onMain { (shown.field.parent as View).setBackgroundColor(SearchGround.field[Look.of(shown.text.context)]) }
            frames(2)
            val picture = shown.picture()
            val drawn = onMain {
                val at = IntArray(2).also(sign::getLocationInWindow)
                val half = (8 * sign.resources.displayMetrics.density).toInt()
                val (x, y) = at[0] + sign.width / 2 to at[1] + sign.height / 2
                (y - half..y + half).flatMap { row -> (x - half..x + half).map { picture.getPixel(it, row) and 0xFFFFFF } }.groupingBy { it }.eachCount().maxBy { it.value }.key
            }
            val off = listOf(16, 8, 0).maxOf { abs((drawn shr it and 255) - (colour shr it and 255)) }
            assertTrue("dark $isDark, private $isPrivate: %06X, not %06X".format(drawn, colour), off <= 2)
        }
    }

    @Test
    fun theCaretIsTheIPhones() {
        for ((scale, language) in listOf(1f to "en", 1.3f to "en", 2f to "en", 1f to "ar")) inField(fontScale = scale, language = language) { shown ->
            val density = onMain { shown.field.resources.displayMetrics.density }
            val lagoon = Palette.accent[onMain { Look.of(shown.text.context) }]
            var ink = emptyList<List<Int>>()
            // It blinks.
            eventually("a caret is drawn, $scale $language", true) {
                val text = shown.text
                val picture = Bitmap.createBitmap(text.width, text.height, Bitmap.Config.ARGB_8888)
                // A line that runs to the left is scrolled far along a layout that is far wider than the field.
                text.draw(Canvas(picture).apply { translate(-text.scrollX.toFloat(), -text.scrollY.toFloat()) })
                fun isCaret(x: Int, y: Int) = picture.getPixel(x, y).let { Color.alpha(it) > 200 && abs(Color.red(it) - Color.red(lagoon)) + abs(Color.green(it) - Color.green(lagoon)) + abs(Color.blue(it) - Color.blue(lagoon)) < 24 }
                val middle = text.height / 2
                val across = (0 until text.width).filter { isCaret(it, middle) }
                if (across.isEmpty()) return@eventually false
                val x = (across.first() + across.last()) / 2
                val down = (0 until text.height).filter { Color.alpha(picture.getPixel(x, it)) > 100 }
                ink = (down.first()..down.last()).map { y -> across.map { Color.alpha(picture.getPixel(it, y)) } }
                true
            }
            val name = "$scale $language"
            assertEquals("$name, width", 2 * density, ink.first().size.toFloat(), 0.6f)
            assertEquals("$name, height", onMain { 1.29f * shown.text.textSize }, ink.size.toFloat(), 1.5f)
            if (scale == 1f) assertEquals("$name, in dp", 22f, ink.size / density, 0.6f)
            for (end in listOf(ink.first(), ink.last())) assertTrue("$name, a round end: $end", end.first() < end[end.size / 2] / 2 && end.last() < end[end.size / 2] / 2)
        }
    }

    // --- The hint ---

    @Test fun theHintIsWholeWhereItFits() = inField { assertEquals("Search or enter address", onMain { "${it.text.hint}" }) }

    /** A phone of 320 dp at the largest text. */
    @Test
    fun theFieldIsAsHighAsTheBar() = inField { shown ->
        val bar = onMain { 44 * shown.field.resources.displayMetrics.density }
        assertEquals("its border", bar, onMain { shown.field.rim.height.toFloat() }, 1f)
        assertEquals("the capsule", bar, onMain { (shown.text.parent as View).height.toFloat() }, 1f)
    }

    @Test
    fun aHintThatDoesNotFitEndsWithDots() = inField(widthDp = 320, fontScale = 2f) { shown ->
        onMain {
            val hint = "${shown.text.hint}"
            assertTrue(hint, hint.endsWith("…") && hint.startsWith("Search"))
            assertTrue("it fits", shown.text.paint.measureText(hint) <= shown.text.width - shown.text.compoundPaddingLeft - shown.text.compoundPaddingRight)
            assertEquals("TalkBack says all of it", "Search or enter address", "${shown.text.createAccessibilityNodeInfo().hintText}")
        }
    }

    /** In Arabic the layout is mirrored, and the hint may still be in Latin letters. */
    @Test
    fun theHintStandsWhereTheCaretIs() {
        for (language in listOf("en", "ar")) inField(language = language) { shown ->
            onMain {
                val text = shown.text
                assertEquals(language, language == "ar", text.layoutDirection == View.LAYOUT_DIRECTION_RTL)
                text.isCursorVisible = false
                val picture = Bitmap.createBitmap(text.width, text.height, Bitmap.Config.ARGB_8888)
                // A view draws itself where it is scrolled to, and a mirrored line is scrolled far.
                text.draw(Canvas(picture).apply { translate(-text.scrollX.toFloat(), -text.scrollY.toFloat()) })
                val ink = (0 until picture.width).filter { x -> (0 until picture.height).any { Color.alpha(picture.getPixel(x, it)) > 100 } }
                val caret = text.compoundPaddingLeft + text.layout.getPrimaryHorizontal(0) - text.scrollX
                val near = if (language == "ar") ink.last() else ink.first()
                assertTrue("$language: the hint is at ${ink.first()}..${ink.last()}, the caret at $caret", kotlin.math.abs(near - caret) <= 4 * text.resources.displayMetrics.density)
            }
        }
    }

    // --- The completion ---

    /** A keyboard that sends each letter as it is, and one that composes the word so that it may correct it later. */
    private val keyboards = listOf<Pair<String, (InputConnection, String) -> Unit>>(
        "each letter" to { keys, word -> keys.commitText(word.takeLast(1), 1) },
        "the word again" to { keys, word -> keys.setComposingText(word, 1) },
    )

    @Test
    fun aLetterIsCompletedAndTheTextStaysAsTyped() {
        for ((name, types) in keyboards) inField { shown ->
            onMain { types(shown.keys, "g") }
            shown.rows()
            assertEquals(name, "ithub.com/heron", shown.drawn())
            assertEquals(name, "g", shown.written())
            assertFalse("$name: no caret beside what reads as selected", onMain { shown.text.isCursorVisible })
            onMain { types(shown.keys, "gi") }
            assertEquals("$name: narrowed before the rows arrive", "thub.com/heron", shown.drawn())
            onMain { types(shown.keys, "gix") }
            assertNull(name, shown.drawn())
            assertTrue(name, onMain { shown.text.isCursorVisible })
        }
    }

    /** The control for what is drawn: beside the text, in the picture that the display gets, and only then. */
    @Test
    fun theCompletionIsSeen() = inField { shown ->
        fun inkRightOfTheText(): Int {
            frames(2)
            val picture = shown.picture()
            val (from, y) = onMain {
                val at = IntArray(2).also(shown.text::getLocationInWindow)
                at[0] + shown.text.compoundPaddingLeft + shown.text.paint.measureText("git").toInt() + 4 to at[1] + shown.text.height / 2
            }
            return (from until from + shown.text.textSize.toInt() * 3).map { picture.getPixel(it, y) }.toSet().size
        }
        onMain { for (letter in "git") shown.keys.commitText("$letter", 1) }
        val before = inkRightOfTheText()
        shown.rows()
        assertTrue("nothing before: $before, letters after: ${inkRightOfTheText()}", before == 1 && inkRightOfTheText() > 5)
    }

    @Test
    fun aBackspaceTakesTheCompletionAlone() {
        val ways = listOf<Triple<String, (InputConnection) -> Unit, (Shown) -> Unit>>(
            Triple("a delete", { it.commitText("i", 1) }, { it.keys.deleteSurroundingText(1, 0) }),
            Triple("a shorter word", { it.setComposingText("gi", 1) }, { it.keys.setComposingRegion(0, 2); it.keys.setComposingText("g", 1) }),
            Triple("a key", { it.commitText("i", 1) }, { it.field.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL)); it.field.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL)) }),
        )
        for ((name, second, deletes) in ways) inField { shown ->
            onMain { if (name == "a shorter word") shown.keys.setComposingText("g", 1) else shown.keys.commitText("g", 1); second(shown.keys) }
            shown.rows()
            assertEquals(name, "thub.com/heron", shown.drawn())
            onMain { deletes(shown) }
            assertNull(name, shown.drawn())
            assertEquals(name, "gi", shown.written())
            shown.rows()
            assertNull("$name: it does not come back for that text", shown.drawn())
            onMain { deletes(shown) }
            assertEquals("$name: the next one takes a letter", "g", shown.written())
        }
    }

    /** One that hears nothing of the field and sends the word as it believes it to be, letter by letter and at the end. */
    @Test
    fun aKeyboardThatGoesOnComposingLosesAndDoublesNothing() {
        for ((then, all) in listOf(listOf("gt", "gth") to "gith", listOf("") to "g", listOf("gt", "g", "") to "g")) inField { shown ->
            onMain { shown.keys.setComposingText("g", 1); shown.keys.setComposingText("gi", 1) }
            shown.rows()
            assertEquals("thub.com/heron", shown.drawn())
            onMain { shown.keys.setComposingText("g", 1) }
            assertNull(shown.drawn())
            assertEquals("gi", shown.written())
            onMain { for (word in then) shown.keys.setComposingText(word, 1); shown.keys.commitText(then.last(), 1) }
            assertEquals("$then", all, shown.written())
            onMain { shown.keys.commitText(".", 1) }
            assertEquals("$then, then a word of its own", "$all.", shown.written())
        }
    }

    /** The same with a completion after each letter, and a Backspace for each. */
    @Test
    fun aKeyboardThatGoesOnComposingTakesEachCompletionAlone() = inField { shown ->
        onMain { shown.keys.setComposingText("g", 1) }
        var theirs = "g"
        var ours = "g"
        for (letter in "ithub") {
            theirs += letter
            ours += letter
            onMain { shown.keys.setComposingText(theirs, 1) }
            assertEquals(ours, shown.written())
            shown.rows()
            assertEquals("github.com/heron".removePrefix(ours), shown.drawn())
            theirs = theirs.dropLast(1)
            onMain { shown.keys.setComposingText(theirs, 1) }
            assertNull(shown.drawn())
            assertEquals(ours, shown.written())
        }
        onMain { shown.keys.commitText(theirs, 1) }
        assertEquals("github", shown.written())
    }

    @Test
    fun onlyATypedLetterIsCompleted() {
        val changes = listOf<Pair<String, (Shown) -> Unit>>(
            "a swiped word" to { it.keys.commitText("git", 1) },
            "kana on its way" to { it.keys.setComposingText("ぎ", 1) },
            "Plain's own change" to { it.text.setByPlain("git", 3, 3) },
        )
        for ((name, change) in changes) inField { shown ->
            onMain { change(shown) }
            val typed = shown.written()
            onMain { shown.text.completions.offer(InlineCompletion(typed, "hub.com", "https://github.com/"), typed) }
            assertNull(name, shown.drawn())
        }
    }

    @Test
    fun returnOpensWhatIsSeen() = inField { shown ->
        onMain { shown.keys.commitText("g", 1) }
        shown.rows("https://github.com/heron?all")
        onMain { shown.text.onEditorAction(EditorInfo.IME_ACTION_GO) }
        assertEquals(listOf("go https://github.com/heron?all"), asked)
        asked.clear()
        onMain {
            shown.keys.deleteSurroundingText(1, 0)
            shown.text.onEditorAction(EditorInfo.IME_ACTION_GO)
        }
        assertEquals("without it, what was typed", listOf("go g"), asked)
    }

    @Test
    fun aReturnKeyThatIsHeldOpensOnce() = inField { shown ->
        onMain {
            shown.keys.commitText("g", 1)
            val now = SystemClock.uptimeMillis()
            for ((action, repeat) in listOf(KeyEvent.ACTION_DOWN to 0, KeyEvent.ACTION_DOWN to 1, KeyEvent.ACTION_DOWN to 2, KeyEvent.ACTION_UP to 0))
                shown.field.dispatchKeyEvent(KeyEvent(now, now, action, KeyEvent.KEYCODE_ENTER, repeat))
        }
        assertEquals(listOf("go g"), asked)
    }

    /** The keyboard itself has the key before the field; this one did not take it. */
    @Test
    fun theFirstEscapeEndsWhatIsComposedInOtherLetters() = inField { shown ->
        fun press(vararg actions: Int) = onMain { for (action in actions) shown.field.dispatchKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_ESCAPE)) }
        onMain { shown.keys.setComposingText("ぎ", 1) }
        press(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)
        assertEquals("the letters stay", "ぎ", shown.written())
        assertEquals("the search too", emptyList<String>(), asked)
        // The keyboard took the key as it went down, and only its end comes here.
        press(KeyEvent.ACTION_UP)
        assertEquals(emptyList<String>(), asked)
        press(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)
        assertEquals("the next one", listOf("close"), asked)
    }

    @Test
    fun theKeysOfAKeyboardAnswerACompletion() {
        fun press(shown: Shown, code: Int) = onMain { for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) shown.field.dispatchKeyEvent(KeyEvent(action, code)) }
        for ((code, result) in listOf(KeyEvent.KEYCODE_DPAD_RIGHT to "github.com/heron", KeyEvent.KEYCODE_TAB to "github.com/heron", KeyEvent.KEYCODE_ESCAPE to "g")) inField { shown ->
            onMain { shown.keys.commitText("g", 1) }
            shown.rows()
            press(shown, code)
            assertEquals(result, shown.written())
            assertNull(shown.drawn())
            assertEquals("the first Escape is the completion's", emptyList<String>(), asked)
            if (code == KeyEvent.KEYCODE_ESCAPE) {
                press(shown, code)
                assertEquals(listOf("close"), asked)
            }
        }
    }

    // --- With the phone's own keyboard on the screen: these keys go through it, as those of a person ---

    private fun withKeyboard(test: (Shown) -> Unit) = inField { shown ->
        onMain { shown.field.windowInsetsController!!.show(WindowInsets.Type.ime()) }
        eventually("the keyboard is on the screen", true) { shown.field.rootWindowInsets.isVisible(WindowInsets.Type.ime()) }
        test(shown)
    }

    private fun key(code: Int) = instrumentation.sendKeyDownUpSync(code)

    @Test
    fun aReturnRightAfterTheLastLetterOpensWhatWasTyped() = withKeyboard { shown ->
        repeat(10) { round ->
            asked.clear()
            for (code in listOf(KeyEvent.KEYCODE_I, KeyEvent.KEYCODE_B, KeyEvent.KEYCODE_I, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_ENTER)) key(code)
            eventually("round $round", listOf("go ibis")) { asked.toList() }
            onMain { shown.text.fill("") }
        }
    }

    @Test
    fun aReturnRightAfterTheCompletionWasTakenOpensIt() = withKeyboard { shown ->
        repeat(20) { round ->
            asked.clear()
            key(KeyEvent.KEYCODE_G)
            eventually("round $round: typed", "g") { "${shown.text.text}" }
            shown.rows()
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            key(KeyEvent.KEYCODE_ENTER)
            eventually("round $round", listOf("go https://github.com/")) { asked.toList() }
            onMain { shown.text.fill("") }
        }
    }

    @Test
    fun whatIsTypedRightAfterClearArrives() = withKeyboard { shown ->
        repeat(10) { round ->
            asked.clear()
            key(KeyEvent.KEYCODE_G)
            eventually("round $round: typed", "g") { "${shown.text.text}" }
            onMain { shown.field.findViewById<View>(R.id.fieldClear).performClick() }
            key(KeyEvent.KEYCODE_X)
            key(KeyEvent.KEYCODE_ENTER)
            eventually("round $round", listOf("go x")) { asked.toList() }
            onMain { shown.text.fill("") }
        }
    }

    // --- The same with taps on the keys that the phone's own keyboard shows ---

    private fun windowsOfTheKeyboard() = instrumentation.uiAutomation.windows.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }

    private fun all(node: AccessibilityNodeInfo): List<AccessibilityNodeInfo> = listOf(node) + (0 until node.childCount).mapNotNull(node::getChild).flatMap(::all)

    private fun keysShown() = windowsOfTheKeyboard().mapNotNull { it.root }.flatMap(::all)

    /** A tap goes to whatever is in front: on a person's phone that may be another app by now. */
    private fun tapKey(field: EditText, vararg names: String) {
        var found: Rect? = null
        var isStill = false
        val end = SystemClock.uptimeMillis() + 5_000
        val bottom = instrumentation.targetContext.resources.displayMetrics.heightPixels
        // The keyboard stands below the screen and slides in, and its keys say where they are on the way.
        while (!isStill) {
            val keys = keysShown()
            val now = keys.firstOrNull { key -> names.any { it.equals("${key.contentDescription ?: key.text}", ignoreCase = true) } }?.let { Rect().also(it::getBoundsInScreen) }
            isStill = now != null && !now.isEmpty && now.bottom <= bottom && now == found
            found = now
            if (!isStill && SystemClock.uptimeMillis() > end) throw AssertionError("no key ${names.toList()} at rest above $bottom, last at $now, among ${keys.map { "${it.contentDescription ?: it.text}" }.filter { it != "null" }}")
            // The interval of a bounded wait: nothing tells that a keyboard has come to rest.
            if (!isStill) SystemClock.sleep(100)
        }
        Log.i("AddressFieldTest", "tap ${names.first()} at $found")
        check(onMain { field.hasWindowFocus() && field.rootWindowInsets.isVisible(WindowInsets.Type.ime()) }) { "another window is in front, nothing is tapped" }
        val began = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val touch = MotionEvent.obtain(began, SystemClock.uptimeMillis(), action, found!!.exactCenterX(), found.exactCenterY(), 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            assertTrue(instrumentation.uiAutomation.injectInputEvent(touch, true))
            // As long as a finger stays down.
            if (action == MotionEvent.ACTION_DOWN) SystemClock.sleep(40)
        }
    }

    private val words = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT

    private fun showKeyboard(field: EditText) {
        val automation = instrumentation.uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        eventually("the window is in front", true) { field.hasWindowFocus() }
        onMain { field.windowInsetsController!!.show(WindowInsets.Type.ime()) }
        eventually("the keyboard is on the screen", true) { field.rootWindowInsets.isVisible(WindowInsets.Type.ime()) }
    }

    private fun composes(field: EditText): Boolean {
        tapKey(field, "g")
        tapKey(field, "i")
        eventually("typed", "gi") { "${field.text}" }
        frames(20)
        return onMain { BaseInputConnection.getComposingSpanStart(field.text) >= 0 }
    }

    /** Else no case with taps would show what happens to a word that is still composed. */
    @Test
    fun aKeyboardComposesHereAsInAndroidsOwnField() {
        for ((name, type) in listOf("words" to words, "an address" to (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI))) {
            var inAndroids = false
            inWindow { activity ->
                val field = onMain { EditText(activity).also { it.inputType = type; activity.setContentView(it); it.requestFocus() } }
                showKeyboard(field)
                inAndroids = composes(field)
            }
            Log.i("AddressFieldTest", "Android's own field of $name: composes $inAndroids")
            inField { shown ->
                onMain { shown.text.inputType = type }
                showKeyboard(shown.text)
                assertEquals(name, inAndroids, composes(shown.text))
            }
        }
    }

    /**
     * As the address field is, and as a field of plain words is, in which many keyboards compose. The emulator's does not, in Android's own fields either: what one
     * that composes may do is in the cases of [aKeyboardThatGoesOnComposingLosesAndDoublesNothing]. The log says whether it did.
     */
    private fun withTaps(isOfWords: Boolean, test: (Shown) -> Unit) = inField { shown ->
        if (isOfWords) onMain { shown.text.inputType = words }
        showKeyboard(shown.text)
        try { test(shown) } catch (fault: AssertionError) {
            instrumentation.uiAutomation.takeScreenshot()?.keep("taps-of-words-$isOfWords")
            throw fault
        }
    }

    private fun aBackspaceOfTheKeyboardTakesTheCompletionAlone(isOfWords: Boolean) = withTaps(isOfWords) { shown ->
        fun type(letter: String, all: String) {
            tapKey(shown.text, letter)
            eventually("after $letter", all) { "${shown.text.text}" }
            shown.rows()
            assertEquals("github.com/heron".removePrefix(all), shown.drawn())
        }
        fun deletes(what: String, all: String) {
            tapKey(shown.text, "Delete", "Backspace")
            eventually(what, all to null) { "${shown.text.text}" to shown.text.drawnCompletion }
            // What the keyboard sends late changes nothing either.
            frames(20)
            assertEquals(what, all, shown.written())
        }
        type("g", "g")
        type("i", "gi")
        val composes = onMain { BaseInputConnection.getComposingSpanStart(shown.text.text) >= 0 }
        Log.i("AddressFieldTest", "of words $isOfWords: composes $composes with ${Settings.Secure.getString(shown.field.context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)}")
        deletes("the completion alone", "gi")
        type("t", "git")
        type("h", "gith")
        deletes("the next completion alone", "gith")
        deletes("then a letter", "git")
        deletes("and one more", "gi")
        tapKey(shown.text, "t")
        tapKey(shown.text, "h")
        eventually("two letters at once", "gith") { "${shown.text.text}" }
        onMain { shown.field.findViewById<View>(R.id.fieldClear).performClick() }
        tapKey(shown.text, "x")
        eventually("after Clear", "x") { "${shown.text.text}" }
        frames(20)
        assertEquals("after Clear, late", "x", shown.written())
    }

    @Test
    fun aBackspaceOnTheKeyboardInTheAddressField() = aBackspaceOfTheKeyboardTakesTheCompletionAlone(isOfWords = false)

    @Test
    fun aBackspaceOnTheKeyboardInAFieldOfWords() = aBackspaceOfTheKeyboardTakesTheCompletionAlone(isOfWords = true)

    // --- The options ---

    private fun Shown.tap(xDp: Float, fromEnd: Boolean = true) = onMain {
        val density = field.resources.displayMetrics.density
        val options = field.options
        val at = IntArray(2).also(options::getLocationInWindow)
        val own = IntArray(2).also(field::getLocationInWindow)
        val x = at[0] - own[0] + if (fromEnd) options.width - xDp * density else xDp * density
        val y = at[1] - own[1] + options.height / 2f
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) MotionEvent.obtain(0, 10, action, x, y, 0).also(field::dispatchTouchEvent).recycle()
    }

    private val address = "https://www.example.com/heron"

    @Test
    fun theUntouchedAddressOffersCopyAndTypingClear() = inField(address, address) { shown ->
        assertEquals(listOf(FieldOption.Copy), onMain { shown.field.options.shown })
        shown.tap(22f)
        eventually("it was copied", listOf("copy $address")) { asked.toList() }
        val copy = onMain { shown.field.findViewById<View>(R.id.fieldCopy) }
        assertEquals("Copied", onMain { "${copy.contentDescription}" })
        eventually("and says Copy Link again", "Copy Link") { "${copy.contentDescription}" }

        onMain { shown.keys.commitText("h", 1) }
        assertEquals("h", shown.written())
        assertEquals(listOf(FieldOption.Clear), onMain { shown.field.options.shown })
        eventually("Clear is there", 1f) { shown.field.findViewById<View>(R.id.fieldClear).alpha }
        shown.tap(22f)
        eventually("the field is empty", "") { "${shown.text.text}" }
        assertEquals(emptyList<FieldOption>(), onMain { shown.field.options.shown })
    }

    /** Beside the button that shows, the place of a second one is the text's. */
    @Test
    fun besideTheOptionsATouchIsTheTexts() = inField(address, address) { shown ->
        var isReached = false
        onMain { shown.text.setOnTouchListener { _, _ -> isReached = true; false } }
        shown.tap(44f + 22f)
        frames(3)
        assertTrue("the text gets it", isReached)
        assertEquals(emptyList<String>(), asked)
        onMain { assertTrue(shown.text.compoundPaddingRight >= shown.field.options.room && shown.field.options.room > 0) }
    }

    // --- The border ---

    @Test
    fun theBorderRunsFromTheFingerToBothEnds() = inWindow { activity ->
        val density = activity.resources.displayMetrics.density
        val field = onMain {
            AddressField(activity.looking(), (44 * density).toInt(), doing).also {
                activity.setContentView(FrameLayout(activity).apply { addView(it, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT) })
                it.dispatchApplyWindowInsets(WindowInsets.Builder().build())
            }
        }
        frames(3)
        /** Two places in one picture: the border is on its way while the next one is taken. */
        fun atTop(vararg shares: Double): List<Int> {
            val picture = activity.picture()
            return onMain {
                val at = IntArray(2).also(field.rim::getLocationInWindow)
                shares.map { picture.getPixel(at[0] + (field.rim.width * it).toInt(), at[1] + density.toInt()) }
            }
        }
        // Its ground is there from the first, and only the border comes.
        onMain {
            field.morph(1.0, RectF())
            field.clear()
        }
        frames(3)
        val paper = atTop(0.2).single()
        fun away(colour: Int) = maxOf(kotlin.math.abs(Color.red(colour) - Color.red(paper)), kotlin.math.abs(Color.blue(colour) - Color.blue(paper)))
        fun until(what: String, isSo: (near: Int, far: Int) -> Boolean): List<Int> {
            val end = System.nanoTime() + 5_000_000_000
            while (true) {
                val both = atTop(0.12, 0.88)
                if (isSo(away(both[0]), away(both[1]))) return both
                assertTrue("$what: ${away(both[0])}, ${away(both[1])}", System.nanoTime() < end)
                frames(1)
            }
        }
        SteadyFrames.judge {
            onMain { field.clear() }
            frames(3)
            // The border alone, as each frame has it: a picture of the window takes longer than a frame.
            val line = Bitmap.createBitmap(field.rim.width, (2 * density).toInt(), Bitmap.Config.ARGB_8888)
            val seen = ArrayList<Triple<Long, Int, Int>>()
            val ends = eachFrame { time ->
                line.eraseColor(0)
                field.rim.draw(Canvas(line))
                fun at(share: Double) = Color.alpha(line.getPixel((line.width * share).toInt(), density.toInt()))
                seen += Triple(time, at(0.12), at(0.88))
            }
            try {
                frames(3)
                onMain {
                    field.open(FieldText("", 0, 0), null, 0.2)
                    // The screen's part: it moves the field.
                    field.rim.comes()
                    field.morph(1.0, RectF())
                }
                eventually("then at both ends", true) { seen.last().second >= 250 && seen.last().third >= 250 }
            } finally { ends() }
            val way = seen.map { (time, near, far) -> "${(time - seen[0].first) / 1_000_000} ms: $near, $far" }
            for ((before, after) in seen.zipWithNext()) assertTrue("it only grows: $way", after.second >= before.second && after.third >= before.third)
            val isRight = seen.any { (_, near, far) -> near >= 40 && far <= near / 4 }
            // Only a frame that came long after the one before can have missed it.
            val isHeldUp = seen.zipWithNext().any { (a, b) -> b.first - a.first > 100_000_000 }
            assertTrue("first at the finger, and little of it at the far end: $way", isRight || isHeldUp)
            isRight
        }
        val (left, right) = until("then at both ends") { near, far -> near >= 40 && far >= 40 }
        assertNotEquals("from mint to Lagoon", left, right)
        onMain { field.clear() }
        frames(3)
        assertEquals("closed, there is none", paper, atTop(0.2).single())
    }

    // --- What nobody else gets ---

    /** As the bar's glass (`GlassTests.aCapsulesEndIsTheIPhones`): the straight part begins to bend before a half circle would. */
    @Test
    fun theFieldsEndsAreNoHalfCircles() = inField { shown ->
        onMain { shown.field.morph(1.0, RectF()) }
        frames(3)
        onMain {
            fun firstInkOnTop(view: View): Float {
                val drawn = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(drawn))
                return (0 until view.width).first { Color.alpha(drawn.getPixel(it, 0)) > 128 } / (shown.field.height / 2f)
            }
            assertEquals("the border, in radii", 1.1f, firstInkOnTop(shown.field.rim), 0.12f)
            shown.field.rim.visibility = View.INVISIBLE
            assertEquals("the ground, in radii", 1.1f, firstInkOnTop(shown.field), 0.12f)
        }
    }

    /** Places from the iPhone's picture, in dp from the field's end. */
    @Test
    fun aPrivateFieldHasTheMarkBeforeItsText() {
        fun Shown.textStart() = onMain { text.compoundPaddingStart / text.resources.displayMetrics.density.toDouble() }
        inField { assertEquals("without a mark", 20.0, it.textStart(), 0.5) }
        inField(isPrivate = true) { shown ->
            assertEquals("after the mark", 47.3, shown.textStart(), 0.5)
            onMain { shown.field.morph(1.0, RectF()) }
            frames(3)
            val picture = shown.picture()
            val (first, last) = onMain {
                val at = IntArray(2).also(shown.field::getLocationInWindow)
                val density = shown.field.resources.displayMetrics.density
                val middle = at[1] + shown.field.height / 2
                val light = ((10 * density).toInt()..(46 * density).toInt()).filter { x -> (-6..6).any { Color.red(picture.getPixel(at[0] + x, middle + (it * density).toInt())) > 150 } }
                assertTrue("a mark is seen", light.isNotEmpty())
                light.first() / density.toDouble() to light.last() / density.toDouble()
            }
            assertEquals("its beginning", 20.6, first, 0.8)
            assertEquals("its end", 34.6, last, 0.8)
        }
    }

    @Test
    fun aPrivateFieldTeachesNoKeyboard() {
        inField(isPrivate = true) { assertTrue(it.info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0) }
        inField { assertEquals("the control", 0, it.info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) }
    }

    @Test
    fun theDrawnPartIsNobodysText() = inField { shown ->
        onMain { shown.keys.commitText("g", 1) }
        shown.rows()
        onMain {
            assertEquals("g", "${shown.keys.getTextBeforeCursor(99, 0)}")
            assertTrue(TextUtils.isEmpty(shown.keys.getTextAfterCursor(99, 0)))
            assertEquals("g", "${shown.text.createAccessibilityNodeInfo().text}")
            assertEquals(View.AUTOFILL_TYPE_NONE, shown.text.autofillType)
        }
    }
}
