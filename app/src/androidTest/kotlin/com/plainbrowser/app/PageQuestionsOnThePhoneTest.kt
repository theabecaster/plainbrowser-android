package com.plainbrowser.app

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.Instrumentation.ActivityMonitor
import android.app.Instrumentation.ActivityResult
import android.app.LocaleManager
import android.app.UiAutomation
import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Rect
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.LocaleList
import android.os.Process
import android.os.SystemClock
import android.provider.MediaStore
import android.text.method.PasswordTransformationMethod
import android.util.Base64
import android.view.Choreographer
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inspector.WindowInspector
import android.webkit.WebView
import android.widget.EditText
import android.widget.TextView
import androidx.activity.result.ActivityResult as AndroidXResult
import androidx.core.view.descendants
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.FileAsk
import com.plainbrowser.core.browsercore.FileChooser
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.OwnerCheck
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.core.browsercore.SitePermissionValue
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.platform.android.AccessState
import com.plainbrowser.platform.android.CameraFiles
import com.plainbrowser.platform.android.SystemFeature
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.ui.designsystem.PrivateCoverView
import com.plainbrowser.ui.designsystem.R as Design
import java.io.FileNotFoundException
import java.net.BindException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** What a page asks for, from the finger on it to its answer: a site's permission with Android's own question, and files. Real pages, on an emulator. */
@RunWith(AndroidJUnit4::class)
class PageQuestionsOnThePhoneTest {
    private lateinit var window: BrowserActivity
    private val app get() = instrumentation.targetContext
    private var port = aFreePort()
    private val site get() = "http://127.0.0.1:$port"
    private var server: AutoCloseable? = null
    private val made = mutableListOf<Uri>()

    @Before fun begin() {
        window = start("TestEntry", Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK, listOf(TestIsolation.IN_MEMORY))
        // Android may make the first window of a test anew for the language that the one before gave back.
        speaks(null)
    }

    @After fun end() {
        server?.close()
        for (uri in made) app.contentResolver.delete(uri, null, null)
        onMain {
            for (each in windows.store.windows) {
                windows.store.closeAllTabs(each.id)
                (windows.live(each.id) as BrowserActivity?)?.finishAndRemoveTask()
            }
        }
    }

    // --- The page and its window ---

    private fun aFreePort() = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

    private fun open(html: String, isPrivate: Boolean = false): TabID {
        server?.close()
        // The engine may have a connection of the page before on it for a moment.
        server = soon("the port is free") { try { HapticsOnThePhoneTest.Site(html, port) } catch (_: BindException) { null } }
        val tab = onMain { windows.store.open(url = "$site/", window = window.id, isPrivate = isPrivate) }
        eventually("the page is there", { titleNow(tab) }) { true.takeIf { titleNow(tab) == "ready" } }
        return tab
    }

    private fun titleNow(tab: TabID) = "${windows.store.tabs[tab]?.title}"
    private fun title(tab: TabID) = onMain { titleNow(tab) }
    private fun says(tab: TabID, what: String, right: (String) -> Boolean) = try { eventually(what, { "the page says ${titleNow(tab)}" }) { titleNow(tab).takeIf(right) } } catch (late: IllegalStateException) {
        picture("no-answer")
        throw AssertionError("on the screen: ${texts()}", late)
    }

    /** Asks at each tap, and counts, so that two answers alike are two. The page's time may run while the person thinks. The fourth is allowed, and an emulator that knows no place is `late` or `lost`. */
    private val asksForPlace = """<!doctype html><meta name=viewport content="width=device-width"><title>ready</title><body style="background:#355;height:100vh"><script>let n = 0;
        onclick = () => { document.title = 'asks'; navigator.geolocation.getCurrentPosition(() => document.title = ++n + ' yes', (e) => document.title = ++n + ['', ' no', ' lost', ' late'][e.code], { timeout: n == 3 ? 8000 : 60000 }); };</script>"""

    private fun input(attributes: String) = """<!doctype html><meta name=viewport content="width=device-width"><title>ready</title><style>input{position:fixed;inset:0;width:100vw;height:100vh}</style><input type=file $attributes>
        <script>let n = 0; const i = document.querySelector('input'); i.oncancel = () => document.title = ++n + ' none';
        i.onchange = async () => document.title = ++n + ' ' + (await Promise.all([...i.files].map(async (f) => f.type + ':' + f.size))).join(' ');</script>"""

    /**
     * The launcher's bar can lie over a window that has just opened, and Android then drops a test's finger or refuses it: one that did not reach the window is put down again. Nor does
     * the page get one that falls on its cover, which goes when it has drawn.
     */
    private fun tapPage() {
        window.clearForPage()
        // On their way out the menu and the sheet under it still take the finger.
        eventually("the page is free") { true.takeIf { window.menu()?.isShown != true && window.sheet()?.isShown != true } }
        eventually("the page is drawn") { true.takeIf { covers(window) == 0 } }
        val ofWindow = window.window
        val before = onMain { ofWindow.callback }
        var isThere = false
        onMain { ofWindow.callback = object : Window.Callback by before { override fun dispatchTouchEvent(event: MotionEvent) = before.dispatchTouchEvent(event).also { isThere = true } } }
        try { soon("the finger reaches the window") { onceOnPage().let { true.takeIf { onMain { isThere } } } } } catch (never: IllegalStateException) {
            picture("no-finger")
            throw AssertionError("over Plain: ${shell("dumpsys window displays").lines().filter { "mCurrentFocus" in it }}", never)
        } finally { onMain { ofWindow.callback = before } }
    }

    private fun onceOnPage() {
        val at = IntArray(2)
        val page = onMain { pages(window).single { it.isShown && it.alpha == 1f }.also { it.getLocationOnScreen(at) } }
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at[0] + page.width / 2f, at[1] + page.height / 2f, 0)
            try { instrumentation.sendPointerSync(event) } catch (_: IllegalArgumentException) { return } finally { event.recycle() }
        }
    }

    /** Null: the phone's language. The next test's window must not be made anew for it. */
    private fun speaks(language: String?) {
        val languages = app.getSystemService(LocaleManager::class.java)
        languages.applicationLocales = language?.let(LocaleList::forLanguageTags) ?: LocaleList.getEmptyLocaleList()
        val wanted = language ?: languages.systemLocales[0].language
        window = eventually("Plain speaks $wanted") { (windows.live(window.id) as BrowserActivity?)?.takeIf { it.resources.configuration.locales[0].language == wanted && it.firstFrame.isDrawn && it.window.decorView.isAttachedToWindow } }
    }

    // --- Plain's question ---

    private fun question(): View? = WindowInspector.getGlobalWindowViews().firstOrNull { it.findViewById<View>(android.R.id.button1)?.isShown == true }
    private fun message(): String? = question()?.findViewById<TextView>(android.R.id.message)?.text?.toString()
    /** A key that comes before the question has the focus goes to the window under it. */
    private fun asked(): String = try { eventually("Plain asks", { windows.store.selectedTabID(window.id)?.let(::titleNow) ?: "no page" }) { message()?.takeIf { question()?.hasWindowFocus() == true } } } catch (late: IllegalStateException) {
        picture("no-question")
        throw late
    }
    private fun answer(isYes: Boolean) = onMain { assertTrue(question()!!.findViewById<View>(if (isYes) android.R.id.button1 else android.R.id.button2).performClick()) }
    private fun nobodyAsks() = onMain { assertEquals("no question of Plain's", null, question()) }
    private fun kept() = tab(onMain { windows.store.selectedTabID(window.id)!! }).let { runBlocking(Dispatchers.Main) { services.permissions.values(it, site) } }
    private val services get() = (app.applicationContext as PlainApplication).services
    private fun tab(id: TabID) = onMain { services.browser().pages.tab(id)!! }

    private fun picture(name: String, by: UiAutomation = automation) {
        instrumentation.waitForIdleSync()
        fun now() = by.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false)
        // Nothing says when Android has moved a dialog in, but then the screen stands still.
        var last = now()
        val still = soon("the screen stands still") { now().let { next -> next.takeIf { it.sameAs(last) }.also { last = next } } }
        val file = app.getExternalFilesDir("questions")!!.resolve("$name.png")
        file.outputStream().use { assertTrue(still.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    /** Android's own search by id does not see into the sheet, which is Compose. */
    private fun node(id: String) = checkNotNull(waitFor {
        automation.clearCache()
        roots().flatMap(::below).firstOrNull { it.viewIdResourceName == id }
    }) { "no $id among ${texts()}" }

    /** Android gives a permission once in a process, for to take it back ends the process. So this is one long way. */
    @Test fun theSiteThenAndroidThenThePage() {
        val tab = open(asksForPlace)
        tapPage()
        assertEquals(app.getString(Words.string.s_allow_to_use_your_location_4da61eec, "127.0.0.1:$port"), asked())
        picture("site")
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        says(tab, "Back is a no for this once") { it == "1 no" }
        assertEquals(emptyMap<Any, Any>(), kept())
        tapPage()
        val _ = asked()
        answer(false)
        says(tab, "a no") { it == "2 no" }
        assertEquals(mapOf(SitePermission.Location to SitePermissionValue.NOT_ALLOWED_HERE), kept())
        tapPage()
        says(tab, "the same no") { it == "3 no" }
        nobodyAsks()

        openMenu()
        picture("menu")
        assertTrue("the row says it: ${texts()}", texts().any { "Not Allowed Here" in it })
        assertTrue(node("menu.permission.location").performAction(AccessibilityNodeInfo.ACTION_CLICK))
        soon("the site may") { true.takeIf { kept() == mapOf(SitePermission.Location to SitePermissionValue.ALLOWED) } }

        tapPage()
        val _ = node(ALLOW)
        // The window goes under Android's question, and the answer reaches the page all the same.
        val old = window
        onMain { old.recreate() }
        assertTrue(node(ALLOW).performAction(AccessibilityNodeInfo.ACTION_CLICK))
        window = eventually("the next Activity") { (windows.live(old.id) as BrowserActivity?)?.takeIf { it !== old && it.firstFrame.isDrawn } }
        note("the place: " + says(tab, "Plain may, and so the page may") { it in listOf("4 yes", "4 lost", "4 late") })
        assertEquals(PackageManager.PERMISSION_GRANTED, app.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION))
        nobodyAsks()

        openMenu()
        assertTrue(node("menu.permission.location").performAction(AccessibilityNodeInfo.ACTION_CLICK))
        says(tab, "the page is loaded again without it") { it == "ready" }
        tapPageThatComesAgain(tab)
        says(tab, "taken back") { it == "1 no" }
        nobodyAsks()
        whileThePhoneHasItOff()
    }

    /** Google's services say that the phone can no longer be found, in a window over Plain, on some phones and only now and then. */
    private fun closeTheWarning() {
        fun isThere() = shell("dumpsys window displays").lines().any { "mCurrentFocus" in it && "LocationOffWarning" in it }
        val end = SystemClock.uptimeMillis() + 3_000
        soon("the warning, or none") { true.takeIf { isThere() || SystemClock.uptimeMillis() > end } }
        if (!isThere()) return
        shell("input keyevent KEYCODE_BACK")
        soon("the warning goes") { true.takeIf { !isThere() } }
    }

    /** Plain has the permission by now, and the switch of the whole phone is off. */
    private fun whileThePhoneHasItOff() {
        shell("cmd location set-location-enabled false")
        try {
            closeTheWarning()
            for ((language, notice, row) in listOf(
                Triple("en", "Location is off. Turn it on in Settings.", "Location is off"),
                Triple("es", "La ubicación está desactivada. Actívala en Configuración.", "La ubicación está desactivada"),
            )) {
                speaks(language)
                port = aFreePort()
                val tab = open(asksForPlace)
                tapPage()
                soon("the notice, in $language") { true.takeIf { texts().any { notice in it } } }
                val since = SystemClock.uptimeMillis()
                picture("location-off-$language")
                says(tab, "a no") { it == "1 no" }
                nobodyAsks()
                // Any other notice has gone by then.
                soon("time goes by") { true.takeIf { SystemClock.uptimeMillis() - since > (FixedChoices.toastDuration + 1.seconds).inWholeMilliseconds } }
                assertTrue("it stays: ${texts()}", texts().any { notice in it })
                assertTrue("and has no button: ${texts()}", texts().none { it == window.getString(Words.string.s_settings_74a883a0) })
                openMenu()
                val inMenu = node("menu.permission.location")
                picture("location-off-menu-$language")
                assertTrue("the row says it: ${texts()}", texts().any { row in it && notice !in it })
                assertFalse("and is dimmed", inMenu.isEnabled)
            }
        } finally {
            shell("cmd location set-location-enabled true")
            speaks(null)
        }
    }

    /** Android gives its last no to the next Activity before that has its page, and the person still reads why. */
    @Test fun aLastNoIsToldInTheNextWindow() {
        val tab = open("""<!doctype html><meta name=viewport content="width=device-width"><title>ready</title><body style="background:#355;height:100vh"><script>let n = 0;
            onclick = () => navigator.mediaDevices.getUserMedia({ audio: true }).then(() => document.title = ++n + ' yes', (e) => document.title = ++n + ' ' + e.name);</script>""")
        tapPage()
        val _ = asked()
        answer(true)
        assertTrue(node(DENY).performAction(AccessibilityNodeInfo.ACTION_CLICK))
        says(tab, "a no") { it == "1 NotAllowedError" }
        tapPage()
        val _ = node(DENY_FOR_GOOD)
        val old = window
        onMain { old.recreate() }
        assertTrue(node(DENY_FOR_GOOD).performAction(AccessibilityNodeInfo.ACTION_CLICK))
        window = eventually("the next Activity") { (windows.live(old.id) as BrowserActivity?)?.takeIf { it !== old && it.firstFrame.isDrawn } }
        soon("the next window says why") { true.takeIf { texts().any { "Microphone is off for Plain" in it } } }
        says(tab, "the last no") { it == "2 NotAllowedError" }
    }

    private fun <T : Any> soon(what: String, value: () -> T?): T = checkNotNull(waitFor(value)) { what }

    /** The sheet stays as it was when it opened, and what a page asked for is known a moment later. */
    private fun rowIsKnown() = soon("Site Settings know it") { true.takeIf { onMain { window.sitePermissions.isNotEmpty() } } }

    private fun openMenu() {
        val _ = rowIsKnown()
        window.openSheet()
        assertTrue(node("menu.siteSettings").performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    /** It ends with the place of its page, which may ask again. */
    @Test fun aQuestionIsOfItsPage() {
        val tab = open(asksForPlace)
        tapPage()
        val _ = asked()
        val other = onMain { windows.store.open(window = window.id) }
        eventually("it goes with its page") { true.takeIf { question() == null } }
        says(tab, "a no for this once") { it == "1 no" }
        onMain { windows.store.select(tab) }
        nobodyAsks()
        assertEquals(emptyMap<Any, Any>(), kept())
        tapPage()
        val _ = asked()
        window = window.madeAnew()
        val _ = asked()
        answer(false)
        says(tab, "it has its answer") { it == "2 no" }
        assertEquals(mapOf(SitePermission.Location to SitePermissionValue.NOT_ALLOWED_HERE), kept())
        onMain { windows.store.close(other) }
    }

    /** The person looks at something else, or holds the phone another way. */
    @Test fun aQuestionStaysWhileThePersonIsAway() {
        val tab = open(asksForPlace)
        tapPage()
        val _ = asked()
        shell("input keyevent KEYCODE_HOME")
        soon("Plain is behind") { true.takeIf { !window.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) } }
        assertEquals("the page waits", "asks", title(tab))
        app.getSystemService(ActivityManager::class.java).appTasks.single { it.taskInfo?.taskId == window.taskId }.moveToFront()
        val _ = asked()
        try {
            for (isWide in listOf(true, false)) {
                // From here on only the automation that turned the phone: another kind would turn it back.
                PhoneSettings.setRotation(isTurned = isWide)
                window = eventually("the phone is turned") { (windows.live(window.id) as BrowserActivity?)?.takeIf { it.resources.configuration.run { screenWidthDp > screenHeightDp } == isWide && it.firstFrame.isDrawn } }
                val _ = asked()
                if (isWide) picture("turned", by = instrumentation.uiAutomation)
            }
        } finally { PhoneSettings.putBack { setRotation(isTurned = false) } }
        assertEquals("the page waits", "asks", title(tab))
        answer(false)
        says(tab, "it has its answer") { it == "1 no" }
    }

    @Test fun inBothModesAndBothLanguages() {
        try {
            for (language in listOf("en", "es")) {
                speaks(language)
                // Another site, for this one has its answer.
                port = aFreePort()
                for (isPrivate in listOf(false, true)) {
                    val tab = open(asksForPlace, isPrivate)
                    tapPage()
                    val _ = asked()
                    picture("site-$language${if (isPrivate) "-private" else ""}")
                    val captured = onMain { question()!!.rootView.importantForContentCapture }
                    assertEquals("private: $isPrivate", isPrivate, captured == View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS)
                    answer(false)
                    says(tab, "a no") { it == "1 no" }
                    val _ = rowIsKnown()
                    window.openSheet()
                    picture("sheet-$language${if (isPrivate) "-private" else ""}")
                    assertTrue(node("menu.siteSettings").performAction(AccessibilityNodeInfo.ACTION_CLICK))
                    val _ = node("menu.permission.location")
                    picture("menu-$language${if (isPrivate) "-private" else ""}")
                }
            }
        } finally { speaks(null) }
    }

    // --- What a page says, and another app ---

    private fun <V : View> inQuestion(kind: Class<V>): List<V> = onMain { (question() as ViewGroup).descendants.filterIsInstance(kind).filter { it.isShown }.toList() }
    private val dialogTitle get() = inQuestion(TextView::class.java).first().text.toString()
    private fun fields() = inQuestion(EditText::class.java)

    @Test fun aPageSaysAndConfirms() {
        val tab = open("""<!doctype html><meta name=viewport content="width=device-width"><title>ready</title><body style="background:#355;height:100vh"><script>let n = 0;
            const all = [() => alert('one'), () => confirm('two'), () => confirm('three'), () => confirm('four')];
            onclick = () => { const said = all[n](); document.title = ++n + ' ' + said; };</script>""")
        fun next(text: String) {
            tapPage()
            assertEquals(text, asked())
            assertEquals("the site stands above", "127.0.0.1:$port", dialogTitle)
        }
        next("one")
        picture("says")
        answer(true)
        says(tab, "alert") { it == "1 undefined" }
        next("two")
        picture("confirms")
        answer(true)
        says(tab, "OK") { it == "2 true" }
        next("three")
        answer(false)
        says(tab, "Cancel") { it == "3 false" }
        next("four")
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        says(tab, "Back is Cancel") { it == "4 false" }
    }

    @Test fun aPageWantsText() {
        val tab = open("""<!doctype html><meta name=viewport content="width=device-width"><title>ready</title><body style="background:#355;height:100vh"><script>let n = 0;
            const all = [() => prompt('one', 'given'), () => prompt('two', ''), () => prompt('three', 'x')];
            onclick = () => { const said = all[n](); document.title = ++n + ' ' + said; };</script>""")
        fun next(text: String) {
            tapPage()
            assertEquals(text, asked())
        }
        next("one")
        assertEquals("given", fields().single().text.toString())
        picture("wants-text")
        fields().single().let { onMain { it.setText("typed") } }
        // The keyboard drops one that comes while it still takes in the new text.
        val _ = pressedUntil("the question goes", { onMain { question() == null } }) { instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER) }
        says(tab, "Return is OK") { it == "1 typed" }
        next("two")
        answer(true)
        says(tab, "an empty text is one, and the engine trims a title") { it == "2" }
        next("three")
        answer(false)
        says(tab, "Cancel is none") { it == "3 null" }
    }

    private val asksForText = """<!doctype html><meta name=viewport content="width=device-width"><title>ready</title><body style="background:#355;height:100vh"><script>onclick = () => { const said = prompt('Name?', 'given'); document.title = 'got ' + said; };</script>"""

    /** Another language makes the screen anew, and an end of the Activity the whole window. */
    @Test fun whatWasTypedGoesOnInTheNextWindow() {
        try {
            val tab = open(asksForText)
            tapPage()
            val _ = asked()
            fields().single().let { onMain { it.setText("typed") } }
            window = window.madeAnew()
            val _ = asked()
            assertEquals("typed", fields().single().text.toString())
            fields().single().let { onMain { it.setText("typed more") } }
            speaks("es")
            soon("the question in the other language") { true.takeIf { onMain { question()?.findViewById<TextView>(android.R.id.button2)?.text?.toString() } == "Cancelar" } }
            assertEquals("typed more", fields().single().text.toString())
            picture("wants-text-anew")
            assertEquals("the page has no answer yet", "ready", title(tab))
            answer(true)
            says(tab, "it has it") { it == "got typed more" }
        } finally { speaks(null) }
    }

    /** The window ends while the card still goes: the page has the answer, and nobody asks again. */
    @Test fun anAnswerOutlivesItsWindow() {
        val tab = open("""<!doctype html><meta name=viewport content="width=device-width"><title>ready</title><body style="background:#355;height:100vh"><script>let n = 0; onclick = () => { const said = confirm('Leave?'); document.title = ++n + ' ' + said; };</script>""")
        for ((at, isYes) in listOf(true, false).withIndex()) {
            tapPage()
            val _ = asked()
            val old = window
            onMain {
                assertTrue(question()!!.findViewById<View>(if (isYes) android.R.id.button1 else android.R.id.button2).performClick())
                old.recreate()
            }
            window = eventually("the next window") { (windows.live(old.id) as BrowserActivity?)?.takeIf { it !== old && it.firstFrame.isDrawn } }
            says(tab, "it has it") { it == "${at + 1} $isYes" }
            nobodyAsks()
        }
    }

    /** Another page takes the place of the one that asked while the card still goes: the site keeps the answer, and Android is not asked for a page that is not there. */
    @Test fun anAnswerOutlivesItsPage() = HapticsOnThePhoneTest.Site("<!doctype html><title>another</title>").use { other ->
        for (isYes in listOf(true, false)) {
            port = aFreePort()
            val tab = open("""<!doctype html><meta name=viewport content="width=device-width"><title>ready</title><body style="background:#355;height:100vh"><script>onclick = () => navigator.mediaDevices.getUserMedia({ video: true });</script>""")
            tapPage()
            assertEquals(app.getString(Words.string.s_allow_to_use_your_camera_0485ce31, "127.0.0.1:$port"), asked())
            onMain {
                assertTrue(question()!!.findViewById<View>(if (isYes) android.R.id.button1 else android.R.id.button2).performClick())
                assertTrue("the card is on its way out", question() != null)
                services.browser().pages.tab(tab)!!.load("http://127.0.0.1:${other.port}/")
            }
            says(tab, "the other page") { it == "another" }
            val answer = if (isYes) SitePermissionValue.ALLOWED else SitePermissionValue.NOT_ALLOWED_HERE
            soon("the site keeps $answer, it has ${kept()}") { true.takeIf { kept() == mapOf(SitePermission.Camera to answer) } }
            eventually("the card has gone") { true.takeIf { question() == null } }
            assertTrue("Android asks: ${texts()}", roots().none { it.findAccessibilityNodeInfosByViewId(ALLOW).orEmpty().isNotEmpty() })
        }
    }

    /** No choice sends a form again, and the engine takes nothing back from a page: one that has the camera goes as the site loses it. */
    @Test fun aFormsPageThatLosesTheCameraHasExpired() {
        val tab = open("""<!doctype html><meta name=viewport content="width=device-width"><title>ready</title><body style="background:#355;height:100vh"><form method=post action="/"></form><script>
            if (sessionStorage.sent) document.title = 'answer';
            onclick = () => { if (!sessionStorage.sent) { sessionStorage.sent = 1; document.forms[0].submit(); } else { document.title = 'asks'; navigator.mediaDevices.getUserMedia({ video: true }).then(() => document.title = 'live', (e) => document.title = e.name); } };</script>""")
        val page = tab(tab)
        fun asked() = (server as HapticsOnThePhoneTest.Site).asked.get()
        tapPage()
        says(tab, "the form's answer") { it == "answer" }
        assertEquals("the page and its form", 2, asked())
        onMain { page.run { owesReload(PageOrigin.of("$site/")); reloadOwed() } }
        // Nothing tells of a load that does not come.
        SystemClock.sleep(1000)
        assertEquals("a switch sends nothing", 2, asked())
        onMain { page.reload() }
        eventually("the person's Reload sends it once") { true.takeIf { asked() == 3 && !page.state.value.isLoading } }

        val inUse = Collections.synchronizedSet(HashSet<String>())
        val cameras = app.getSystemService(CameraManager::class.java)
        val watches = object : CameraManager.AvailabilityCallback() {
            override fun onCameraAvailable(id: String) { inUse -= id }
            override fun onCameraUnavailable(id: String) { inUse += id }
        }
        cameras.registerAvailabilityCallback(app.mainExecutor, watches)
        try {
            tapPageThatComesAgain(tab, before = "answer")
            val _ = this.asked()
            answer(true)
            soon("the page has the camera: ${title(tab)}") {
                if (title(tab) != "live") roots().firstNotNullOfOrNull { it.findAccessibilityNodeInfosByViewId(ALLOW).orEmpty().firstOrNull() }?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                true.takeIf { title(tab) == "live" && inUse.isNotEmpty() }
            }
            onMain { services.permissions.choose(false, SitePermission.Camera, site, page) }
            soon("the camera is free") { true.takeIf { inUse.isEmpty() } }
            assertTrue(onMain { page.state.value.run { isExpired && canGoBack } })
            soon("the page says so") { true.takeIf { texts().any { it == app.getString(Words.string.s_page_expired_0fe8e96d) } } }
            picture("expired")
            // Nor of a request that does not go out.
            SystemClock.sleep(1000)
            assertEquals("nothing is sent", 3, asked())
        } finally { cameras.unregisterAvailabilityCallback(watches) }
    }

    /** Nobody answers there. What Plain asks for is asked for once more without the page that has the camera; a form on its way gets a moment. */
    @Test fun theCameraEndsUnderALoadToo() {
        val cameras = app.getSystemService(CameraManager::class.java)
        val inUse = Collections.synchronizedSet(HashSet<String>())
        val watches = object : CameraManager.AvailabilityCallback() {
            override fun onCameraAvailable(id: String) { inUse -= id }
            override fun onCameraUnavailable(id: String) { inUse += id }
        }
        ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { silent ->
            val there = "http://127.0.0.1:${silent.localPort}/"
            cameras.registerAvailabilityCallback(app.mainExecutor, watches)
            try {
                for (isForm in listOf(false, true)) {
                    val tab = open("""<!doctype html><meta name=viewport content="width=device-width"><title>ready</title><body style="background:#355;height:100vh"><form method=post action="$there"></form><script>
                        onclick = () => navigator.mediaDevices.getUserMedia({ video: true }).then(() => { document.title = 'live'; if ($isForm) setTimeout(() => document.forms[0].submit(), 1000); }, (e) => document.title = e.name);</script>""")
                    val page = tab(tab)
                    tapPage()
                    if (!isForm) {
                        val _ = asked()
                        answer(true)
                    }
                    soon("the page has the camera: ${title(tab)}") {
                        if (title(tab) != "live") roots().firstNotNullOfOrNull { it.findAccessibilityNodeInfosByViewId(ALLOW).orEmpty().firstOrNull() }?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        true.takeIf { title(tab) == "live" && inUse.isNotEmpty() }
                    }
                    if (isForm) eventually("the form is on its way") { true.takeIf { page.state.value.isLoading } } else onMain { page.load(there) }
                    val from = SystemClock.uptimeMillis()
                    onMain { services.permissions.choose(false, SitePermission.Camera, site, page) }
                    eventually("the camera is free") { true.takeIf { inUse.isEmpty() } }
                    val took = SystemClock.uptimeMillis() - from
                    note("the camera is free $took ms after it was taken back, a form on its way: $isForm")
                    if (isForm) {
                        assertTrue("$took ms", took in 4000..8000)
                        eventually("the page is there anew", { titleNow(tab) }) { true.takeIf { titleNow(tab) == "ready" && !page.state.value.isLoading } }
                    } else {
                        assertTrue("$took ms", took < 4000)
                        assertEquals("it is asked for still", there to true, onMain { page.state.value.run { address to isLoading } })
                        onMain {
                            page.stop()
                            services.permissions.choose(true, SitePermission.Camera, site, page)
                        }
                    }
                }
            } finally { cameras.unregisterAvailabilityCallback(watches) }
        }
    }

    /** Else its words could pass for Plain's own. */
    @Test fun aBlankWindowSpeaksInTheNameOfItsOpener() {
        val _ = open("""<!doctype html><meta name=viewport content="width=device-width"><title>ready</title><body style="background:#355;height:100vh"><script>onclick = () => { const next = window.open('about:blank'); next.setTimeout(() => next.confirm('Allow it?'), 1500); };</script>""")
        tapPage()
        assertEquals("Allow it?", asked())
        assertEquals("127.0.0.1:$port", dialogTitle)
        picture("blank-window")
        answer(false)
    }

    @Test fun aWindowThatEndsAsksNothing() = onMain {
        window.finish()
        var isAnswered = false
        val _ = window.prompts.says("https://a.com", "Hello") { isAnswered = true }
        assertTrue(isAnswered)
        val said = mutableListOf<String>()
        val _ = window.prompts.allows("https://a.com", listOf(SitePermission.Camera)) { said += "allows $it" }
        val _ = window.prompts.leavesPlain({ said += "not shown" }) { said += "leaves $it" }
        assertEquals("that is not the person's word", listOf("allows null", "not shown"), said)
        assertEquals(null, question())
    }

    @Test fun aServerWantsAPassword() {
        server?.close()
        server = HapticsOnThePhoneTest.Site("<title>inside</title>", port, key = "Basic " + Base64.encodeToString("heron:secret".toByteArray(), Base64.NO_WRAP))
        val tab = onMain { windows.store.open(url = "$site/", window = window.id) }
        fun signs(user: String, password: String) {
            val (name, secret) = fields()
            onMain {
                name.setText(user)
                secret.setText(password)
                assertTrue("the password is hidden", secret.transformationMethod is PasswordTransformationMethod)
            }
            answer(true)
        }
        val first = asked()
        assertEquals("it says that the password goes in the clear", app.getString(Words.string.s_asks_you_to_sign_in_and_your_password_wo_98359495, "127.0.0.1"), first)
        picture("sign-in")
        signs("heron", "wrong")
        val again = eventually("it asks again") { message()?.takeIf { it != first } }
        assertEquals(app.getString(Words.string.s_that_user_name_or_password_didnt_work_45e25d4c) + "\n" + first, again)
        picture("sign-in-again")
        signs("heron", "secret")
        says(tab, "it lets them in") { it == "inside" }
        // The answer is out before the card has gone.
        eventually("the question has gone") { true.takeIf { question() == null } }
    }

    /** The engine keeps a right answer for as long as the profile lives. */
    @Test fun afterAClearAServerAsksAgain() {
        server?.close()
        val server = HapticsOnThePhoneTest.Site("<title>inside</title>", port, key = "Basic " + Base64.encodeToString("heron:secret".toByteArray(), Base64.NO_WRAP))
        this.server = server
        val asks = server.asked
        val tab = onMain { windows.store.open(url = "$site/", window = window.id) }
        val _ = asked()
        val (name, secret) = fields()
        onMain {
            name.setText("heron")
            secret.setText("secret")
        }
        answer(true)
        says(tab, "it lets them in") { it == "inside" }
        eventually("the question has gone") { true.takeIf { question() == null } }
        val before = asks.get()
        onMain { services.browser().pages.tab(tab)!!.reload() }
        eventually("it lets them in without a word") { true.takeIf { asks.get() > before } }
        onMain { services.clearing.start(this) }
        val _ = asked()
        answer(false)
    }

    /** A phone on its side has little room over its keyboard: who asks is seen, and both answers are whole. */
    @Test fun aServerWantsAPasswordWithThePhoneOnItsSide() {
        server?.close()
        server = HapticsOnThePhoneTest.Site("<title>inside</title>", port, key = "Basic " + Base64.encodeToString("heron:secret".toByteArray(), Base64.NO_WRAP))
        val before = shell("settings get system font_scale").trim()
        fun isOnItsSide() = window.window.decorView.run { width > height }
        try {
            for (scale in listOf("1.0", "2.0")) {
                PhoneSettings.set("system", "font_scale", scale)
                eventually("the letters' size") { true.takeIf { window.resources.configuration.fontScale == scale.toFloat() } }
                // From here on only the automation that turned the phone: another kind would turn it back.
                PhoneSettings.setRotation(isTurned = true)
                eventually("on its side") { true.takeIf { isOnItsSide() } }
                val _ = onMain { windows.store.open(url = "$site/", window = window.id) }
                val asked = asked()
                eventually("the keyboard") { true.takeIf { question()?.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true } }
                picture("sign-in-side-$scale", by = instrumentation.uiAutomation)
                onMain {
                    val seen = Rect()
                    val words = question()!!.findViewById<TextView>(android.R.id.message)
                    val letters = Rect().also { words.paint.getTextBounds(asked, 0, words.layout.getLineEnd(0), it) }
                    assertTrue("$asked: it is seen", words.getLocalVisibleRect(seen))
                    assertTrue("$asked: its first line's letters, $seen", seen.top <= words.layout.getLineBaseline(0) + letters.top && seen.bottom >= words.layout.getLineBottom(0))
                    for (id in listOf(android.R.id.button1, android.R.id.button2)) question()!!.findViewById<TextView>(id).let { assertTrue("${it.text}", it.getGlobalVisibleRect(seen) && seen.height() == it.height) }
                }
                fun lineIsSeen() = fields().first().let { onMain { Rect().run { it.getLocalVisibleRect(this) && top <= it.totalPaddingTop && bottom >= it.totalPaddingTop + it.layout.getLineBottom(0) } } }
                if (scale == "1.0") assertTrue("the field's line", lineIsSeen())
                fields().first().let { onMain { it.append("h") } }
                soon("the typed letter is seen") { true.takeIf { lineIsSeen() } }
                picture("sign-in-side-typed-$scale", by = instrumentation.uiAutomation)
                answer(false)
                eventually("the question has gone") { true.takeIf { question() == null } }
                PhoneSettings.setRotation(isTurned = false)
                eventually("upright") { true.takeIf { !isOnItsSide() } }
            }
        } finally {
            PhoneSettings.putBack { setRotation(isTurned = false); set("system", "font_scale", before) }
        }
    }

    @Test fun aLinkForAnAppThatNobodyHas() {
        val _ = open("""<!doctype html><meta name=viewport content="width=device-width"><title>ready</title><a href="plain-nobody://x" style="position:fixed;inset:0">Go</a>""")
        tapPage()
        assertEquals(app.getString(Words.string.s_open_this_link_in_another_app_e5f7e29c), asked())
        picture("another-app")
        answer(false)
        eventually("the question has gone") { true.takeIf { question() == null } }
        tapPage()
        val _ = asked()
        answer(true)
        val words = app.getString(Words.string.s_couldnt_open_this_link_4f9efbe3)
        soon("Plain says that none took it") { true.takeIf { texts().any { words in it } } }
        picture("nothing-opened")
    }

    /** The page opens a window by itself at each load. Open and Allow each open what the notice speaks for. */
    @Test fun aPopupThatWasHeldBack() {
        val html = """<!doctype html><title>ready</title><body style="background:#355">Page<script>if (location.search == '') window.open('/?child')</script>"""
        fun toastButton() = texts().any { it == app.getString(Words.string.s_open_ed077f3d) }
        val blocked = app.getString(Words.string.s_pop_up_blocked_afb463cc)
        val tab = open(html)
        fun tabs() = windows.store.tabs(window.id, false).map { it.id }.toSet()
        /** What the page wanted, and nothing else, and then its own page is in front again. */
        fun opens(what: String, act: () -> Unit) {
            val before = onMain(::tabs)
            act()
            eventually(what, { (tabs() - before).map { windows.store.tabs[it]?.url } }) { (tabs() - before).singleOrNull()?.takeIf { windows.store.tabs[it]?.url == "$site/?child" } }
            onMain { windows.store.select(tab) }
        }
        fun isNamed(node: AccessibilityNodeInfo, words: Int) = node.text?.toString() == app.getString(words)
        fun press(words: Int) {
            val node = checkNotNull(waitFor { automation.windows.mapNotNull { it.root }.flatMap(::below).firstOrNull { isNamed(it, words) } }) { "no ${app.getString(words)} among ${texts()}" }
            assertTrue(generateSequence(node) { it.parent }.first { it.isClickable }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        }
        /** Its menu, as a finger that rests on the button brings it up. */
        fun holdOpen() {
            soon("the notice again") { true.takeIf { toastButton() } }
            // It still slides in, and a finger has to come down where the button stays.
            picture("popup-again")
            automation.clearCache()
            val button = checkNotNull(waitFor { automation.windows.mapNotNull { it.root }.flatMap(::below).firstOrNull { isNamed(it, Words.string.s_open_ed077f3d) } }) { "no button among ${texts()}" }
            val at = Rect().also(button::getBoundsInScreen)
            val down = SystemClock.uptimeMillis()
            fun finger(action: Int) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at.exactCenterX(), at.exactCenterY(), 0).let {
                instrumentation.sendPointerSync(it)
                it.recycle()
            }
            finger(MotionEvent.ACTION_DOWN)
            checkNotNull(waitFor { true.takeIf { texts().any { it == app.getString(Words.string.s_allow_pop_ups_cf8bad8b) } } }) { "no menu at $at among ${texts()}" }
            assertTrue("for which site: ${texts()}", texts().any { "127.0.0.1" in it })
            finger(MotionEvent.ACTION_UP)
        }
        fun mayOpen() = onMain { "127.0.0.1" in services.popupSites.of(false) }
        fun reload() = onMain { services.browser().pages.tab(tab)!!.reload() }
        soon("Plain says it") { true.takeIf { texts().any { it == blocked } && toastButton() } }
        picture("popup")
        opens("Open opens it") { press(Words.string.s_open_ed077f3d) }
        assertFalse("and only this once", mayOpen())
        reload()
        opens("Allow opens it too") {
            holdOpen()
            picture("popup-allow")
            press(Words.string.s_allow_pop_ups_cf8bad8b)
        }
        assertTrue("and remembers the site", mayOpen())
        opens("it opens by itself", ::reload)
        window.openSheet()
        assertTrue(node("menu.siteSettings").performAction(AccessibilityNodeInfo.ACTION_CLICK))
        picture("popup-site-settings")
        assertTrue(node("menu.popups").performAction(AccessibilityNodeInfo.ACTION_CLICK))
        soon("the site may no more") { true.takeIf { !mayOpen() } }
        reload()
        soon("Plain says it again") { true.takeIf { texts().any { it == blocked } } }
    }

    // --- Files ---

    private fun file(name: String, type: String, bytes: Int, isPicture: Boolean = false): Uri {
        val into = if (isPicture) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, type)
        }
        return app.contentResolver.insert(into, values)!!.also { uri ->
            made += uri
            app.contentResolver.openOutputStream(uri)!!.use { out ->
                if (isPicture) assertTrue(Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, out)) else out.write(ByteArray(bytes))
            }
        }
    }

    /** Another app in the place of Android's own, for what these would not do. */
    private fun <T> answering(answer: (Intent) -> ActivityResult?, work: () -> T): T {
        val monitor = object : ActivityMonitor() { override fun onStartActivity(intent: Intent) = answer(intent) }
        instrumentation.addMonitor(monitor)
        return try { work() } finally { instrumentation.removeMonitor(monitor) }
    }

    private fun gives(isGranted: Boolean, vararg files: Uri) = ActivityResult(Activity.RESULT_OK, Intent().apply {
        clipData = ClipData.newRawUri(null, files.first()).apply { for (more in files.drop(1)) addItem(ClipData.Item(more)) }
        if (isGranted) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    })

    /** Plain made both files and can read them: only the grant says that the other app may give them away. */
    @Test fun onlyWhatCameWithAGrantReachesThePage() {
        val files = arrayOf(file("a-${UUID.randomUUID()}.pdf", "application/pdf", 7), file("b-${UUID.randomUUID()}.pdf", "application/pdf", 8))
        val tab = open(input("accept=.pdf multiple"))
        val asked = mutableListOf<Intent>()
        for ((isGranted, said) in listOf(false to "1 none", true to "2 application/pdf:7 application/pdf:8")) answering({ asked += it; gives(isGranted, *files) }) {
            tapPage()
            says(tab, "granted $isGranted") { it == said }
        }
        assertEquals(listOf(Intent.ACTION_OPEN_DOCUMENT, Intent.ACTION_OPEN_DOCUMENT), asked.map { it.action })
        assertEquals("application/pdf", asked[0].type)
        assertTrue(asked[0].getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
    }

    @Test fun thePageGetsThePictureThatTheCameraTook() {
        shell("pm grant ${app.packageName} android.permission.CAMERA")
        val tab = open(input("accept=image/* capture"))
        var at: Uri? = null
        fun takes(bytes: Int) = { intent: Intent ->
            at = intent.getParcelableExtra(MediaStore.EXTRA_OUTPUT, Uri::class.java)
            assertEquals(MediaStore.ACTION_IMAGE_CAPTURE, intent.action)
            // On another thread, as another app would.
            thread { app.contentResolver.openOutputStream(at!!)!!.use { it.write(ByteArray(bytes)) } }.join()
            ActivityResult(Activity.RESULT_OK, null)
        }
        fun isThere() = try { app.contentResolver.openInputStream(at!!)!!.close().let { true } } catch (_: FileNotFoundException) { false }
        answering(takes(0)) {
            tapPage()
            says(tab, "a camera that took nothing") { it == "1 none" }
        }
        soon("the empty file has gone") { true.takeIf { !isThere() } }
        answering(takes(9)) {
            tapPage()
            says(tab, "the picture") { it == "2 image/jpeg:9" }
        }
        assertTrue(isThere())
        onMain { windows.store.close(tab) }
        soon("it goes with its page") { true.takeIf { !isThere() } }
    }

    /** Of an app that Plain cannot start, or that is not there. */
    private fun picker(opens: suspend (Intent) -> Awaited.Answer<AndroidXResult>) = PagePicker(CoroutineScope(Dispatchers.Main), CameraFiles(app), { _, intent, over -> opens(intent).also { over() } }, { true }, { null })
    private val aPicture = FileAsk(FileAsk.Wants.One, listOf("image/*"), isCapture = true)

    @Test fun withoutACameraThePersonPicksAPicture() {
        val tab = tab(open(input("accept=image/*")))
        val asked = mutableListOf<String?>()
        val got = runBlocking(Dispatchers.Main) {
            picker { intent ->
                asked += intent.action
                if (intent.action == MediaStore.ACTION_IMAGE_CAPTURE) Awaited.Answer.NoApp else Awaited.Answer.Came(AndroidXResult(Activity.RESULT_OK, gives(true, Uri.parse("content://a/1")).resultData))
            }.pick(tab, aPicture)
        }
        assertEquals(listOf(MediaStore.ACTION_IMAGE_CAPTURE, MediaStore.ACTION_PICK_IMAGES), asked)
        assertEquals(listOf("content://a/1"), got?.addresses)
    }

    /** The camera never answers, and the page goes. */
    @Test fun theCamerasRightEndsWithTheRequest() {
        val tab = tab(open(input("accept=image/* capture")))
        var at: Uri? = null
        val right = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        fun may() = app.checkUriPermission(at!!, -1, Process.SHELL_UID, right) == PackageManager.PERMISSION_GRANTED
        val job = CoroutineScope(Dispatchers.Main).launch {
            val _ = picker { intent ->
                app.grantUriPermission("com.android.shell", intent.getParcelableExtra(MediaStore.EXTRA_OUTPUT, Uri::class.java)!!.also { at = it }, right)
                awaitCancellation()
            }.pick(tab, aPicture)
        }
        soon("the camera opens") { true.takeIf { at != null && may() } }
        onMain { job.cancel() }
        soon("its right ends") { true.takeIf { !may() } }
    }

    @Test fun aNameToSaveAsIsSafe() {
        val name = PagePicker.intent(FileChooser.Save("text/plain", "../a\u202Etxt.exe")).getStringExtra(Intent.EXTRA_TITLE)!!
        assertTrue(name, name.isNotEmpty() && '/' !in name && '\u202E' !in name)
    }

    private fun texts() = roots().flatMap(::below).mapNotNull { n -> listOfNotNull(n.text, n.contentDescription).joinToString("|").ifEmpty { null } }
    private fun below(node: AccessibilityNodeInfo): List<AccessibilityNodeInfo> = listOf(node) + (0 until node.childCount).mapNotNull(node::getChild).flatMap(::below)
    /** Again after [pause], for what is not ready yet drops a tap or a key. Returns how often it took. */
    private fun pressedUntil(what: String, isDone: () -> Boolean, pause: Long = 1000, press: () -> Unit): Int {
        var next = 0L
        var count = 0
        val _ = soon(what) {
            if (isDone()) return@soon true
            if (SystemClock.uptimeMillis() >= next) {
                press()
                count++
                next = SystemClock.uptimeMillis() + pause
            }
            null
        }
        return count
    }

    /** The engine gives a page that comes again in its own place no finger before it shows it. That is short: what takes longer lies with Plain, and the run says what was over the page. */
    private fun tapPageThatComesAgain(tab: TabID, before: String = "ready") {
        val loaded = SystemClock.uptimeMillis()
        var drawn = 0L
        onMain {
            (pages(window).single { it.isShown && it.alpha == 1f } as WebView).postVisualStateCallback(0, object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) { Choreographer.getInstance().postFrameCallback { drawn = SystemClock.uptimeMillis() } }
            })
        }
        soon("the page is drawn") { true.takeIf { onMain { drawn } > 0 } }
        var tapped = 0L
        var taken = 0L
        val count = pressedUntil("the page takes the finger", { (title(tab) != before).also { if (it) taken = tapped } }, pause = 300) {
            if (tapped > 0) note("a finger is lost ${tapped - drawn} ms after the first frame: ${overThePage()}")
            tapPage()
            tapped = SystemClock.uptimeMillis()
        }
        note("the page takes finger $count, ${taken - loaded} ms after its load and ${taken - drawn} ms after its first frame")
        assertTrue("${taken - drawn} ms after the first frame", taken - drawn <= 2000)
    }

    /** What lies where a finger on the page falls, from the top, and which windows there are. */
    private fun overThePage(): String {
        val seen = onMain {
            val page = pages(window).single { it.isShown && it.alpha == 1f }
            val at = IntArray(2).also(page::getLocationOnScreen)
            val (x, y) = at[0] + page.width / 2 to at[1] + page.height / 2
            val under = window.window.decorView.let { it as ViewGroup }.descendants.filter { view ->
                val corner = IntArray(2).also(view::getLocationOnScreen)
                view.isShown && x in corner[0]..<corner[0] + view.width && y in corner[1]..<corner[1] + view.height
            }.map { "${it.javaClass.simpleName}${if (it === page) "=page" else ""}(alpha ${it.alpha}, clickable ${it.isClickable})" }
            under.toList().asReversed().joinToString() + "; windows ${WindowInspector.getGlobalWindowViews().map { "${it.javaClass.simpleName}(focus ${it.hasWindowFocus()}, shown ${it.isShown})" }}"
        }
        return seen + "; " + shell("dumpsys window displays").lines().filter { "mCurrentFocus" in it }.joinToString { it.trim() }
    }

    /** It says that it is a finger: lists that tell fingers from a mouse let a touch of no kind go by. */
    private fun finger(on: Rect) {
        val down = SystemClock.uptimeMillis()
        val kind = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
        val place = arrayOf(MotionEvent.PointerCoords().apply { x = on.exactCenterX(); y = on.exactCenterY(); pressure = 1f; size = 1f })
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1, kind, place, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            try { assertTrue(automation.injectInputEvent(event, true)) } finally { event.recycle() }
        }
    }

    /** In another app's picker, which goes with it, or with [done] where that one asks for it. Android's list of files answers a finger and no click of a screen reader. */
    private fun picks(what: String, done: String? = null, right: (AccessibilityNodeInfo) -> Boolean) {
        val screen = window.windowManager.maximumWindowMetrics.bounds
        fun place(of: (AccessibilityNodeInfo) -> Boolean): Rect? {
            val _ = automation.clearCache()
            return roots().flatMap(::below).firstOrNull(of)?.let { Rect().apply(it::getBoundsInScreen) }
        }
        fun confirms() = done?.let { place { it.text?.toString() == done } }
        // Its rows can still be told of when it has gone, and another finger would fall on the page.
        fun isBack() = onMain { (windows.live(window.id) as BrowserActivity?)?.hasWindowFocus() == true }
        // A picker that still comes in has its rows elsewhere a moment later.
        var last: Rect? = null
        val _ = checkNotNull(waitFor { place(right)?.let { now -> now.takeIf { it == last && screen.contains(it) }.also { last = now } } }) { "no $what among ${texts()}" }
        val _ = soon("the picker has the focus") { true.takeIf { !isBack() } }
        val count = pressedUntil("$what is taken", { isBack() || confirms() != null || place(right) == null }) { place(right)?.let(::finger) }
        val second = if (isBack() || confirms() == null) 0 else pressedUntil("$what is given", { isBack() || confirms() == null }) { confirms()?.let(::finger) }
        note("the picker takes finger $count${if (second > 0) ", and $done finger $second" else ""}")
        assertTrue("finger $count, $second", count <= 2 && second <= 2)
    }

    /** Android's own pickers, whose answers must carry the grant that Plain asks for. The window is made anew while the first is open. */
    @Test fun whatAndroidsOwnPickersGive() {
        val name = "heron-${UUID.randomUUID()}.pdf"
        val _ = file(name, "application/pdf", 7)
        val tab = open(input("accept=.pdf"))
        tapPage()
        eventually("the picker lies over Plain") { true.takeIf { !window.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) } }
        window = window.let { old ->
            onMain { old.recreate() }
            picks(name) { it.text?.toString() == name }
            eventually("the next Activity") { (windows.live(old.id) as BrowserActivity?)?.takeIf { it !== old } }
        }
        says(tab, "the page of before got it") { it == "1 application/pdf:7" }

        val _ = file("ibis-${UUID.randomUUID()}.png", "image/png", 0, isPicture = true)
        val photos = open(input("accept=image/*"))
        tapPage()
        picks("a picture", done = "Done") { it.contentDescription?.contains("taken on", ignoreCase = true) == true }
        says(photos, "the page got the picture") { it.startsWith("1 image/png:") }
        assertFalse(onMain { services.browser().pool.hasPicker })
    }

    // --- Files behind the lock of the private tabs ---

    private fun locking(work: () -> Unit) {
        onMain {
            TestOwner.answer = { OwnerCheck.Answer.Cancelled }
            TestOwner.hasLock = true
        }
        try { work() } finally { onMain { TestOwner.hasLock = false } }
    }

    private val isLocked get() = window.findViewById<PrivateCoverView>(Design.id.privateCover)?.run { isShown && isLocked } == true

    private fun unlock() {
        onMain { TestOwner.answer = { OwnerCheck.Answer.Confirmed } }
        // The locked screen's own question may be open still.
        eventually("the button is awake") { true.takeIf { window.findViewById<View>(Design.id.privateLockUnlock).isEnabled } }
        onMain { check(window.findViewById<View>(Design.id.privateLockUnlock).performClick()) }
        eventually("open") { true.takeIf { !isLocked } }
    }

    /** The whole way with Android's own picker, which covers Plain and so closes the lock. A page that came anew would have lost its word. */
    @Test fun aChosenFileReachesThePageBehindTheLock() = locking {
        val name = "heron-${UUID.randomUUID()}.pdf"
        val _ = file(name, "application/pdf", 7)
        val tab = open(
            """<!doctype html><meta name=viewport content="width=device-width"><title>ready</title><style>#f{position:fixed;inset:0;width:100vw;height:100vh}</style><input id=w><input type=file id=f accept=.pdf>
            <script>f.onclick = () => w.value = 'bittern'; f.onchange = () => document.title = f.files.length + ' ' + f.files[0].size + ' ' + w.value;</script>""", isPrivate = true,
        )
        tapPage()
        eventually("the picker lies over Plain") { true.takeIf { !window.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) } }
        picks(name) { it.text?.toString() == name }
        eventually("the locked screen") { true.takeIf { isLocked } }
        assertTrue("its page is held", onMain { services.browser().pool.hasPicker })
        unlock()
        says(tab, "the page as it was, with the file") { it == "1 7 bittern" }
    }

    /** The person tapped, and left before the picker or the camera came: neither opens over the locked screen. */
    @Test fun whatWaitsForTheWindowDoesNotOpenOverTheLock() = locking {
        shell("pm grant ${app.packageName} android.permission.CAMERA")
        for (attributes in listOf("accept=.pdf", "accept=image/* capture")) {
            // The locked screen asks by itself, and a yes would open it before the window is back.
            onMain { TestOwner.answer = { OwnerCheck.Answer.Cancelled } }
            val tab = open(input(attributes), isPrivate = true)
            val started = mutableListOf<Intent>()
            answering({ intent -> null.also { started += intent } }) {
                onMain { services.windowsUp.left(window.id) }
                tapPage()
                eventually("the page has asked") { true.takeIf { services.browser().pool.hasPicker } }
                onMain { services.privateLock.appLeft() }
                eventually("the locked screen") { true.takeIf { isLocked } }
                onMain { services.windowsUp.came(window.id) }
                soon("the page's wish is over") { true.takeIf { onMain { !services.browser().pool.hasPicker } } }
            }
            assertEquals(attributes, emptyList<String?>(), started.map { it.action })
            unlock()
            says(tab, "the page got none") { it == "1 none" }
        }
    }

    /** A file that takes its time asks for it. Nothing is written down behind the lock, so the next file asks. */
    @Test fun noQuestionForNoticesOverTheLock() = locking {
        val _ = open("<!doctype html><title>ready</title>", isPrivate = true)
        fun state() = runBlocking { services.access.state(SystemFeature.NOTIFICATIONS, mayExplain = false) }
        assertEquals("nobody has been asked", AccessState.NEVER_ASKED, state())
        onMain { services.privateLock.appLeft() }
        eventually("the locked screen") { true.takeIf { isLocked } }
        val asks = onMain { window.lifecycleScope.launch { window.askForNotices(services.access) } }
        eventually("it is over at once") { true.takeIf { asks.isCompleted } }
        assertTrue("nothing stands over it", onMain { window.hasWindowFocus() })
        assertEquals("and the next file asks", AccessState.NEVER_ASKED, state())
        unlock()
    }

    /** Nobody answers it through the lock, and the page's script must not stand still meanwhile. */
    @Test fun aQuestionEndsWithANoAsItLocks() = locking {
        val tab = open("""<!doctype html><meta name=viewport content="width=device-width"><title>ready</title><body style="background:#355;height:100vh"><script>
            onclick = () => { const said = confirm('two'); document.title = 'said ' + said; };</script>""", isPrivate = true)
        tapPage()
        assertEquals("two", asked())
        shell("input keyevent KEYCODE_HOME")
        soon("Plain is behind") { true.takeIf { !window.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) } }
        comeToFront(window)
        eventually("the locked screen") { true.takeIf { isLocked } }
        assertEquals("nothing stands over it", null, onMain { question() })
        unlock()
        says(tab, "a no") { it == "said false" }
    }

    /** The picture has come, and nobody has unlocked: who leaves takes it back. */
    @Test fun leavingPrivateTakesAChosenFileBack() = takesItsFileBack { check(window.findViewById<View>(Design.id.privateLockLeave).performClick()) }

    /** A link from another app, say: the window shows an ordinary tab without the locked screen's button. */
    @Test fun aWindowThatTurnsOrdinaryTakesAChosenFileBack() = takesItsFileBack { val _ = windows.store.open(url = "https://plover.example/", window = window.id) }

    private fun takesItsFileBack(leaves: () -> Unit) = locking {
        shell("pm grant ${app.packageName} android.permission.CAMERA")
        val tab = open(input("accept=image/* capture"), isPrivate = true)
        var at: Uri? = null
        fun isThere() = try { app.contentResolver.openInputStream(at!!)!!.close().let { true } } catch (_: FileNotFoundException) { false }
        val right = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        fun may() = app.checkUriPermission(at!!, -1, Process.SHELL_UID, right) == PackageManager.PERMISSION_GRANTED
        var couldIt = false
        answering({ intent ->
            at = intent.getParcelableExtra(MediaStore.EXTRA_OUTPUT, Uri::class.java)
            app.grantUriPermission("com.android.shell", at!!, right)
            couldIt = may()
            thread { app.contentResolver.openOutputStream(at!!)!!.use { it.write(ByteArray(9)) } }.join()
            // As when the camera had covered Plain.
            services.privateLock.appLeft()
            ActivityResult(Activity.RESULT_OK, null)
        }) {
            tapPage()
            eventually("the locked screen") { true.takeIf { isLocked && at != null } }
        }
        assertTrue("the picture waits", isThere())
        assertTrue("the camera had its right", couldIt)
        soon("and has it no more, though nobody has unlocked") { true.takeIf { !may() } }
        assertEquals("the page has heard nothing", "ready", title(tab))
        onMain(leaves)
        soon("no copy is left") { true.takeIf { !isThere() } }
        eventually("an ordinary window") { true.takeIf { !window.showsPrivate } }
        onMain { windows.store.select(tab) }
        eventually("locked") { true.takeIf { isLocked } }
        unlock()
        says(tab, "the page got none") { it == "1 none" }
        assertFalse(onMain { services.browser().pool.hasPicker })
    }

    private companion object {
        const val ALLOW = "com.android.permissioncontroller:id/permission_allow_foreground_only_button"
        const val DENY = "com.android.permissioncontroller:id/permission_deny_button"
        const val DENY_FOR_GOOD = "com.android.permissioncontroller:id/permission_deny_and_dont_ask_again_button"
    }
}
