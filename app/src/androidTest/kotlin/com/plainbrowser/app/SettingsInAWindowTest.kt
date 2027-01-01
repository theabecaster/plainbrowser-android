package com.plainbrowser.app

import android.app.role.RoleManager
import android.content.res.Configuration
import android.view.KeyEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.Appearance
import com.plainbrowser.core.browsercore.BackState
import com.plainbrowser.core.browsercore.BrowserSettings
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.SearchEngine
import com.plainbrowser.core.browsercore.androidQuestionShortest
import com.plainbrowser.platform.android.BrowserRole
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.ui.shell.R as Shell
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What is chosen in Settings holds in the window behind it: the engine for the next search, and Plain's own light or dark. */
@RunWith(AndroidJUnit4::class)
class SettingsInAWindowTest : PagesTest(hasFieldSheet = false) {
    private fun isDark() = first.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    /** The system keeps the app's own look past the end of the process. */
    @After fun asBefore() = runBlocking { val _ = services.settings.update { BrowserSettings() } }

    @Test fun theEngineThatIsChosenIsSearchedWith() {
        settings()
        pressInSheet("settings.searchEngine")
        pressInSheet("settings.engine.kagi")
        eventually("chosen") { true.takeIf { services.searchEngine == SearchEngine.kagi } }
        // Back goes one screen, and only then the sheet.
        assertEquals(1, onMain { first.screen.backState(BackState()).sheet!!.page })
        for (isOpen in listOf(true, false)) {
            onMain { first.onBackPressedDispatcher.onBackPressed() }
            eventually("open: $isOpen") { true.takeIf { first.screen.isSheetOpen == isOpen } }
        }
    }

    /** Unlike Back, which goes one screen. */
    @Test fun escapeClosesTheSheetFromADeeperScreenToo() {
        settings()
        pressInSheet("settings.searchEngine")
        eventually("its second screen") { true.takeIf { first.screen.backState(BackState()).sheet?.page == 1 } }
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ESCAPE)
        val _ = eventually("closed") { true.takeIf { !first.screen.isSheetOpen } }
    }

    /** Android's own question comes over the sheet, and the row goes once Plain is the browser. It changes who that is, so a person's phone is spared. */
    @Test fun theBrowserIsAskedForAndThenNoMore() = withoutTheBrowser { app ->
        fun isRow() = automation.run { clearCache(); rootInActiveWindow?.all()?.any { it.viewIdResourceName == "settings.defaultBrowser" } == true }
        pressInSheet("settings.defaultBrowser")
        isAsked()
        // A sooner answer counts as Android's own (`QuestionWatch`), and the list of browsers comes.
        Thread.sleep(FixedChoices.androidQuestionShortest.inWholeMilliseconds)
        val _ = shell("cmd role add-role-holder $BROWSER $app")
        // Android may take its question back by itself.
        checkNotNull(waitFor { if (onMain { first.hasWindowFocus() }) true else null.also { no()?.performAction(AccessibilityNodeInfo.ACTION_CLICK) } }) { "Plain is not back" }
        eventually("Plain is the browser") { true.takeIf { services.defaultBrowser.role.value == BrowserRole.Held } }
        checkNotNull(waitFor { true.takeIf { !isRow() } }) { "the row stays" }
    }

    /** Android may answer a second question by itself, so its log says how many there were. */
    @Test fun twoQuickTapsAskOnce() = withoutTheBrowser {
        val row = checkNotNull(waitFor { automation.clearCache(); automation.rootInActiveWindow?.all()?.firstOrNull { it.viewIdResourceName == "settings.defaultBrowser" } }) { "no row" }
        fun questions() = shell("logcat -d -s ActivityTaskManager:I").lines().count { "START" in it && "REQUEST_ROLE" in it }
        val before = questions()
        repeat(2) { check(row.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "tap $it" } }
        isAsked()
        Thread.sleep(FixedChoices.androidQuestionShortest.inWholeMilliseconds)
        check(no()!!.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "no No" }
        eventually("Plain is back") { true.takeIf { first.hasWindowFocus() && first.screen.isSheetOpen } }
        assertFalse(onMain { services.reminder(first.id).question.isOpen })
        assertEquals(1, questions() - before)
    }

    private fun inQuestion() = automation.rootInActiveWindow?.takeIf { "${it.packageName}".endsWith("permissioncontroller") }?.all().orEmpty()
    private fun no() = inQuestion().firstOrNull { it.viewIdResourceName?.endsWith(":id/button2") == true }
    private fun isAsked() { checkNotNull(waitFor(::no)) { "no question, but ${automation.rootInActiveWindow?.packageName}: ${inQuestion().mapNotNull { it.viewIdResourceName }.toList()}" } }

    /** With Settings open, and another browser as the phone's. */
    private fun withoutTheBrowser(test: (app: String) -> Unit) {
        assumeTrue("it changes the phone's browser", PhoneSettings.isEmulator)
        val app = instrumentation.targetContext.packageName
        val before = shell("cmd role get-role-holders $BROWSER").trim()
        try {
            settings()
            test(app)
        } finally {
            val _ = shell("cmd role remove-role-holder $BROWSER $app")
            if (before.isNotEmpty()) { val _ = shell("cmd role add-role-holder $BROWSER $before") }
        }
    }

    @Test fun aTypedSearchGoesToTheChosenEngine() = isSearchedWithTheChosenEngine("heron")

    /** No server has this name, and Plain searches for it by itself. */
    @Test fun aNameThatIsNotFoundGoesToTheChosenEngine() = isSearchedWithTheChosenEngine("qzkvhfwjx.com")

    private fun isSearchedWithTheChosenEngine(typed: String) = HapticsOnThePhoneTest.Site("<!doctype html><title>found</title>").use { site ->
        assumePagesOpen()
        runBlocking { val _ = services.settings.update { it.copy(searchEngine = SearchEngine.typed("http://127.0.0.1:${site.port}/?q=%s")) } }
        onMain {
            if (first.findViewById<View>(Shell.id.browserField)?.isShown != true) first.findViewById<View>(Shell.id.browserAddress).performClick()
        }
        eventually("the field") { true.takeIf { first.findViewById<View>(Shell.id.browserField)?.isShown == true } }
        onMain { first.findViewById<EditText>(Shell.id.browserField).run { setText(typed); onEditorAction(EditorInfo.IME_ACTION_GO) } }
        fun address() = windows.store.selectedTabID(first.id)?.let { tab(it).state.value.address }
        val _ = eventually("the engine's page", { "${address()}" }) { true.takeIf { address() == "http://127.0.0.1:${site.port}/?q=$typed" } }
    }

    @Test fun theAppearanceHoldsForTheWindow() {
        for (appearance in listOf(Appearance.Dark, Appearance.Light)) {
            runBlocking { val _ = services.settings.update { it.copy(appearance = appearance) } }
            eventually("$appearance") { true.takeIf { isDark() == (appearance == Appearance.Dark) } }
        }
    }

    private fun settings() {
        val _ = first.open("ibis")
        first.clearForPage()
        first.openSheet()
        pressInSheet("menu.settings")
    }

    private companion object { const val BROWSER = RoleManager.ROLE_BROWSER }
}
