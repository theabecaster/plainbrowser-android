package com.plainbrowser.app

import android.accessibilityservice.AccessibilityService
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.DefaultBrowserAsks
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.androidQuestionShortest
import com.plainbrowser.platform.android.BrowserRole
import com.plainbrowser.platform.android.browserRoleQuestion
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Android's own question for the default browser. It changes who the phone's browser is, so a person's phone is spared. */
@RunWith(AndroidJUnit4::class)
class DefaultBrowserOnAnEmulatorTest {
    private val context = instrumentation.targetContext
    private val roles = context.getSystemService(RoleManager::class.java)
    private val role get() = (context.applicationContext as PlainApplication).services.defaultBrowser.role.value
    private lateinit var before: String
    private lateinit var window: BrowserActivity

    @Before fun begin() {
        assumeTrue("it changes the phone's browser", Build.HARDWARE == "ranchu")
        before = holder()
        window = launch()
        window.clearForPage()
        eventually("the first look") { true.takeIf { role == BrowserRole.Open } }
    }

    /** Each step by itself: whatever a case left behind, the role goes back, and the next case begins as this one did. */
    @After fun end() {
        if (!::window.isInitialized) return
        val failures = listOf<() -> Unit>(
            { if (screenOf("com.android.settings", "permissioncontroller")) back() },
            // "Don't ask again" is kept by the app that asks, and outlives the role and this process.
            { assertEquals("Success", shell("pm clear ${browserRoleQuestion(context).`package`}").trim()) },
            { change("remove", context.packageName) },
            { if (before.isNotEmpty()) change("add", before) },
            { onMain { windows.store.closeAllTabs(window.id, isPrivate = true) } },
            { window.end() },
        ).mapNotNull { step -> runCatching(step).exceptionOrNull() }
        failures.firstOrNull()?.let { first -> throw first.apply { failures.drop(1).forEach(::addSuppressed) } }
    }

    private fun holder() = shell("cmd role get-role-holders ${RoleManager.ROLE_BROWSER}").trim()
    private fun change(what: String, app: String) { shell("cmd role $what-role-holder ${RoleManager.ROLE_BROWSER} $app") }

    private fun nodes(node: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> =
        if (node == null) emptyList() else listOf(node) + List(node.childCount, node::getChild).flatMap(::nodes)

    private fun screenOf(vararg apps: String) = automation.rootInActiveWindow?.packageName.let { name -> apps.any { it in "$name" } }
    /** The question and the list are of the same app, so its name does not tell them apart. */
    private fun inFront() = shell("dumpsys activity activities").lineSequence().firstOrNull { "topResumedActivity" in it }.orEmpty().trim()
    private fun ask() = onMain { window.askForBrowserRole() }

    private fun press(id: String) {
        val node = waitFor { button(id) }
        assertTrue(id, checkNotNull(node) { "no $id" }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun button(id: String) = nodes(automation.rootInActiveWindow).firstOrNull { it.viewIdResourceName?.endsWith(":id/$id") == true && it.isEnabled }
    /** By its button: the list is of the same app. It is read for as long as a person needs at least: a sooner answer counts as Android's own (`QuestionWatch`). */
    private fun questionIsThere() {
        checkNotNull(waitFor { button("button2") }) { "no question: ${inFront()}, ${shown()}" }
        Thread.sleep(FixedChoices.androidQuestionShortest.inWholeMilliseconds)
    }
    /** The list lies over the window in its own task, so Back leads to Plain. */
    private fun back() = assertTrue(automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
    private fun backInPlain() = eventually("Plain is back", ::shown) { true.takeIf { window.hasWindowFocus() } }
    private fun shown() = automation.rootInActiveWindow.let { root -> "${root?.packageName}: ${nodes(root).mapNotNull { it.text }.take(12)}" }

    /** Time enough for a list that must not come. */
    private fun nothingMore() {
        Thread.sleep(1000)
        assertTrue("${automation.rootInActiveWindow?.packageName}", onMain { window.hasWindowFocus() })
    }

    @Test fun aYesMakesPlainTheBrowser() {
        ask()
        questionIsThere()
        chooses()
        eventually("Plain is the browser") { true.takeIf { role == BrowserRole.Held } }
        assertEquals(context.packageName, holder())
        val link = Intent(Intent.ACTION_VIEW, "https://example.com/".toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
        assertEquals(RouterActivity::class.java.name, context.packageManager.resolveActivity(link, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.name)
        nothingMore()
        // Another one is chosen later, and Plain sees it when it is used again.
        change("remove", context.packageName)
        onMain {
            window.onTopResumedActivityChanged(false)
            window.onTopResumedActivityChanged(true)
        }
        eventually("Plain is not the browser any more") { true.takeIf { role == BrowserRole.Open } }
    }

    @Test fun aRefusalIsLeftAloneAndASilencedQuestionOpensTheList() {
        ask()
        questionIsThere()
        press("button2")
        backInPlain()
        nothingMore()
        ask()
        questionIsThere()
        press("dont_ask_again")
        press("button1")
        backInPlain()
        nothingMore()
        assertEquals(BrowserRole.Open, role)
        repeat(2) {
            ask()
            // It is in front before it has the keys: until then Back goes to Plain.
            checkNotNull(waitFor { true.takeIf { "DefaultAppListActivity" in inFront() && !window.hasWindowFocus() && screenOf("permissioncontroller") } }) { "no list: ${inFront()}, ${shown()}" }
            note("the list is ${shown()}")
            back()
            backInPlain()
        }
        assertEquals(false, roles.isRoleHeld(RoleManager.ROLE_BROWSER))
    }

    @Test fun overAPrivateWindowNothingOfThePageIsSeen() {
        showPage()
        ask()
        questionIsThere()
        checkNotNull(waitFor { true.takeIf { share() == 0.0 } }) { "of the page: ${share()}" }
        press("button2")
        backInPlain()
        checkNotNull(waitFor { true.takeIf { share() > 0.5 } }) { "the page is not back: ${share()}" }
    }

    /** The control: without the cover the page is seen beside the question. */
    @Test fun overAnOrdinaryWindowThePageIsSeen() {
        showPage(isPrivate = false)
        ask()
        questionIsThere()
        eventually("the page is seen beside the question", { "${share(SHADED)}" }) { true.takeIf { share(SHADED) > 0.05 } }
        press("button2")
        backInPlain()
    }

    private fun chooses() {
        val ours = waitFor { nodes(automation.rootInActiveWindow).firstOrNull { it.className == "android.widget.RadioButton" && !it.isChecked } }
        checkNotNull(generateSequence(ours) { it.parent }.firstOrNull { it.isClickable }) { "Plain is not in the list" }.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        press("button1")
        backInPlain()
    }

    private fun named(name: String) = nodes(automation.rootInActiveWindow).firstOrNull { it.viewIdResourceName == name }
    private fun tap(name: String) = assertTrue(name, checkNotNull(waitFor { named(name) }) { "no $name: ${shown()}" }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    private fun isGone(name: String) = checkNotNull(waitFor { true.takeIf { named(name) == null } }) { "$name is still there" }

    /** The field of an empty tab, for a person who met Plain so many days ago. */
    private fun openField(days: Int = 3) {
        val reminder = (context.applicationContext as PlainApplication).services.browserReminder
        eventually("the dates are read") { true.takeIf { reminder.asks != null } }
        window.clearForPage()
        onMain { reminder.asks = DefaultBrowserAsks(metAt = Clock.System.now() - days.days) }
        val _ = window.field
        eventually("the field is open") { true.takeIf { window.isInField } }
    }

    /** The row leads to the question; the field waits for the answer, and a day counts once the row was seen for a second. */
    @Test fun theRemindersRowSaysTheAnswer() {
        openField(days = 0)
        nothingMore()
        assertEquals("not on the first day", null, named(ROW))
        openField()
        checkNotNull(waitFor { named(ROW) }) { shown() }
        val reminder = (context.applicationContext as PlainApplication).services.browserReminder
        eventually("today counts") { true.takeIf { reminder.asks?.daysSeen == 1 } }
        tap(ROW)
        questionIsThere()
        press("button2")
        backInPlain()
        isGone(ROW)
        assertEquals(1 to true, onMain { reminder.asks?.ended to window.isInField })
        openField()
        tap("$ROW.close")
        isGone(ROW)
        assertTrue("the field stays", onMain { window.isInField })
        openField()
        tap(ROW)
        questionIsThere()
        chooses()
        checkNotNull(waitFor { named("$ROW.done") }) { shown() }
        assertEquals(context.packageName, holder())
        assertEquals(0 to true, onMain { reminder.asks?.ended to window.isInField })
        openField()
        nothingMore()
        assertEquals("Plain is the browser", null, named(ROW) ?: named("$ROW.done"))
    }

    /** Another Activity takes the window's place while the question stands, as a turn or an unfolding may bring it. */
    @Test fun theAnswerIsSaidInTheRowOfTheNextActivity() {
        openField()
        tap(ROW)
        questionIsThere()
        val old = window
        window = old.madeAnew()
        checkNotNull(waitFor { button("button2") }) { "the question went with the Activity: ${inFront()}, ${shown()}" }
        chooses()
        checkNotNull(waitFor { named("$ROW.done") }) { shown() }
        assertEquals(context.packageName to true, holder() to onMain { window.isInField })
    }

    /** The same Activity makes another screen, as for another size of text. */
    @Test fun theAnswerIsSaidInTheRowOfTheNextScreen() {
        openField()
        tap(ROW)
        questionIsThere()
        onMain {
            val screen = window.screen
            window.onConfigurationChanged(Configuration(window.resources.configuration).apply { fontScale += 0.1f })
            assertTrue("another screen", screen !== window.screen)
        }
        chooses()
        checkNotNull(waitFor { named("$ROW.done") }) { shown() }
        assertEquals(context.packageName to true, holder() to onMain { window.isInField })
    }

    private fun showPage(isPrivate: Boolean = true) {
        if (isPrivate) window.goPrivate()
        window.clearForPage()
        onMain { window.findViewById<ViewGroup>(android.R.id.content).addView(View(window).apply { setBackgroundColor(Color.MAGENTA) }) }
        checkNotNull(waitFor { true.takeIf { share() > 0.5 } }) { "the page is not on the screen: ${share()}" }
    }

    /** How much of the screen has the page's hue, however dark a dialog makes it. */
    private fun share(least: Int = SHADED): Double {
        val picture = automation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false)
        val pixels = IntArray(picture.width * picture.height)
        picture.getPixels(pixels, 0, picture.width, 0, 0, picture.width, picture.height)
        return pixels.count { Color.red(it) > least && abs(Color.red(it) - Color.blue(it)) < 24 && Color.green(it) < Color.red(it) / 4 } / pixels.size.toDouble()
    }

    private companion object {
        /** A dialog darkens what is behind it. */
        const val SHADED = 40
        const val ROW = "focus.defaultBrowser"
    }
}
