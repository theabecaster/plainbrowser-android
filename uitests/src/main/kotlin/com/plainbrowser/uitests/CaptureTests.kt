package com.plainbrowser.uitests

import android.app.UiModeManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.net.Uri
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import com.plainbrowser.core.browsercore.PageSheetItem
import com.plainbrowser.core.browsercore.SiteSettingsItem
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.testing.support.TestServer
import com.plainbrowser.uitests.IsolatedApp.Companion.ID
import com.plainbrowser.uitests.IsolatedApp.Companion.device
import com.plainbrowser.uitests.IsolatedApp.Companion.shell
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith

/**
 * The pictures of the screen matrix (docs/device-matrix.md). `scripts/lib/matrix-shoot.zsh` gives the phone the size and the settings of a row, and tells this
 * test which: it takes no picture of another screen than the row's. Without a row it skips.
 */
@RunWith(AndroidJUnit4::class)
class CaptureTests {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val given = InstrumentationRegistry.getArguments()
    private val row = given.getString("matrixRow").orEmpty()
    private val settings = given.getString("matrixSettings").orEmpty().split(',').filter { it != "-" }
    private val language = settings.firstOrNull { it.startsWith("lang=") }?.substringAfter('=').orEmpty()

    @Before fun aRowIsGiven() = assumeTrue("only scripts/matrix.sh takes pictures", row.isNotEmpty())

    @get:Rule val end = object : TestWatcher() {
        /** The screen as the fault left it. The shooter puts it with the failed ones: it never comes on a sheet. */
        override fun failed(e: Throwable, description: Description) {
            instrumentation.uiAutomation.takeScreenshot()?.let { save(it, "fault-${description.methodName}") }
        }

        override fun finished(description: Description) {
            device.setCompressedLayoutHierarchy(false)
            shell("am force-stop $ID")
        }
    }

    /** With Plain in front: the home screen of a phone does not turn, and an automation that begins there keeps it upright. */
    private fun checkRow() {
        PhoneSettings.setRotation(isTurned = "turned" in settings)
        var seen = ""
        checkNotNull(IsolatedApp.waitFor { true.takeIf { looks().also { seen = it } == wanted() } }) { "the phone is not set as the row $row wants it.\n  wanted ${wanted()}\n  is     $seen" }
        check(device.wait(Until.hasObject(By.pkg("com.android.systemui").text("9:00")), IsolatedApp.waitMs)) { "the clock of the status bar is not still" }
    }

    /** The bar alone, read from the row's side. Plain lies in its new place a moment after the screen has turned. */
    private fun IsolatedApp.toTheBar() {
        closeField()
        checkNotNull(IsolatedApp.waitFor {
            val more = device.findObject(By.res(ID, "browserMore"))?.visibleBounds
            // Half opened like a book, the bar keeps to the left one of two equal halves.
            val wide = if ("half" in settings && device.displayWidth < device.displayHeight) device.displayWidth / 2 else device.displayWidth
            true.takeIf { more != null && more.right <= wide && more.centerX() < wide / 2 == "mirrored" in settings }
        }) { "the More button is not at the side that the row is read to" }
    }

    private fun save(shot: Bitmap, name: String) =
        File(File(instrumentation.context.getExternalFilesDir(null), "matrix/$row").apply { mkdirs() }, "$name.png").outputStream().use { check(shot.compress(Bitmap.CompressFormat.PNG, 100, it)) }

    private fun wanted(): String {
        val scale = settings.firstOrNull { it.startsWith("font=") }?.substringAfter('=')?.toFloat() ?: 1f
        return "${given.getString("matrixPixels")} at ${given.getString("matrixDpi")}, night ${"night" in settings}, contrast ${"contrast" in settings}, text $scale, still ${"still" in settings}, buttons ${"buttons" in settings}, half opened ${"half" in settings}, language $language"
    }

    /** What an app that starts now is told, in the words of [wanted]. */
    private fun looks(): String {
        val display = instrumentation.context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val context = instrumentation.context.createDisplayContext(display)
        val now = context.resources.configuration
        val night = now.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val contrast = context.getSystemService(UiModeManager::class.java).contrast >= 1f
        val still = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        // 0 is the bar with three buttons, 2 are gestures.
        val buttons = Settings.Secure.getInt(context.contentResolver, "navigation_mode", 0) == 0
        val half = "HALF_OPENED" in shell("cmd device_state state").lines().first { it.startsWith("Committed state") }
        val spoken = Regex("\\[(.*)]").find(shell("cmd locale get-app-locales $ID"))?.groupValues?.get(1).orEmpty()
        return "${device.displayWidth}x${device.displayHeight} at ${now.densityDpi}, night $night, contrast $contrast, text ${now.fontScale}, still $still, buttons $buttons, half opened $half, language $spoken"
    }

    private fun launched(vararg arguments: String) = IsolatedApp(*arguments, *if ("opaque" in settings) arrayOf("-PlainOpaqueMaterial") else emptyArray()).apply {
        launch()
        waitForStoreReady()
        checkRow()
    }

    /** Every window that a person sees and that is no part of Android's own bars is Plain's or the keyboard, and Plain's fills the screen. */
    private fun checkOnlyOurs() {
        val windows = instrumentation.uiAutomation.windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val places = windows.map { window -> "${window.root?.packageName} ${Rect().also(window::getBoundsInScreen)}" }
        val whole = Rect(0, 0, device.displayWidth, device.displayHeight)
        check(places.isNotEmpty() && places.all { it.startsWith("$ID ") } && "$ID $whole" in places) { "Plain alone should fill $whole: $places" }
    }

    /** The picture [name], once two in a row are alike: a motion has come to its end. A cursor that blinks is alike for most of the time. */
    private fun picture(name: String, isEmpty: Boolean = false) {
        device.waitForIdle()
        var last: Bitmap? = null
        val shot = checkNotNull(IsolatedApp.waitFor {
            val now = instrumentation.uiAutomation.takeScreenshot()?.copy(Bitmap.Config.ARGB_8888, false)
            now.takeIf { it != null && last?.sameAs(it) == true }.also { last = now }
        }) { "$name does not come to rest" }
        checkOnlyOurs()
        assertEquals("the size of the picture", "${device.displayWidth}x${device.displayHeight}", "${shot.width}x${shot.height}")
        check(isEmpty || !isBare(shot)) { "$name is of one colour" }
        save(shot, name)
        IsolatedApp.note("picture $row/$name")
    }

    /** Nothing was drawn between the bars of Android: a grid of points has one colour. */
    private fun isBare(shot: Bitmap): Boolean {
        val points = (1 until GRID).flatMap { x -> (GRID / 8..GRID * 7 / 8).map { y -> shot.getPixel(shot.width * x / GRID, shot.height * y / GRID) } }
        return points.toSet().size == 1
    }

    /** A window opens with its field, and the keyboard with that. */
    @Test fun theBrowser() {
        val app = launched()
        checkNotNull(device.wait(Until.findObject(IsolatedApp.FIELD), IsolatedApp.waitMs)) { "no address field" }
        checkNotNull(IsolatedApp.waitFor { true.takeIf { isKeyboardUp() } }) { "the keyboard did not come with the field" }
        picture("start")
        app.toTheBar()
        // Paper alone, and the bar at its edge.
        picture("bar", isEmpty = true)
    }

    /** It comes as a link of another app: Return was lost now and then while a keyboard was still coming up. */
    @Test fun aPage() {
        assumeTrue("this phone's WebView opens no page of Plain", given.getString("matrixPages") == "yes")
        val app = launched()
        TestServer().use { server ->
            open("http://${server.address("/article")}")
            check(device.wait(Until.hasObject(By.textStartsWith("Paragraph 1 ")), IsolatedApp.waitMs)) { "the page did not come" }
            app.toTheBar()
            picture("page")
            app.tap("browserMore")
            // The open sheet hides what lies under it from TalkBack. UiAutomator finds that too, unless it is told to look as TalkBack does.
            device.setCompressedLayoutHierarchy(true)
            check(device.wait(Until.gone(By.res(ID, "browserMore")), IsolatedApp.waitMs)) { "the sheet did not open" }
            picture("more")
            checkNotNull(device.findObject(By.res(PageSheetItem.SiteSettings.id))) { "no Site Settings in the sheet" }.click()
            check(device.wait(Until.hasObject(By.res(SiteSettingsItem.DesktopSite.id)), IsolatedApp.waitMs)) { "Site Settings did not open" }
            picture("site-settings")
            device.pressBack()
            check(device.wait(Until.gone(By.res(SiteSettingsItem.DesktopSite.id)), IsolatedApp.waitMs)) { "Site Settings did not close" }
            checkNotNull(device.findObject(By.res(PageSheetItem.Find.id))) { "no Find on Page in the sheet" }.click()
            val field = checkNotNull(device.wait(Until.findObject(By.res(ID, "findField")), IsolatedApp.waitMs)) { "Find on Page did not open" }
            checkNotNull(IsolatedApp.waitFor { true.takeIf { isKeyboardUp() } }) { "the keyboard did not come with Find on Page" }
            field.text = "paragraph"
            check(device.wait(Until.hasObject(By.res(ID, "findNext").enabled(true)), IsolatedApp.waitMs)) { "nothing was found" }
            picture("find")
        }
    }

    /** Three pages, and the last is the one on screen. */
    @Test fun theTabs() {
        assumeTrue("this phone's WebView opens no page of Plain", given.getString("matrixPages") == "yes")
        val app = launched()
        TestServer().use { server ->
            for ((path, heading) in listOf("/longtitle1" to "Long title 1", "/titled1" to "Titled 1", "/titled2" to "Titled 2")) {
                open("http://${server.address(path)}")
                check(device.wait(Until.hasObject(By.text(heading)), IsolatedApp.waitMs)) { "the page did not come" }
            }
            app.toTheBar()
            app.tap("browserMore")
            val allTabs = By.res(PageSheetItem.AllTabs.id)
            // On a small screen the row lies below the sheet's edge. The finger starts above the strip that Android keeps for the way home.
            if (!device.wait(Until.hasObject(allTabs), IsolatedApp.waitMs)) {
                device.findObject(By.res("pageSheet"))?.apply { setGestureMarginPercentage(0.25f) }?.scrollUntil(Direction.DOWN, Until.hasObject(allTabs))
            }
            // Right after a scroll TalkBack's tree can lack the row for a moment, though the screen shows it.
            checkNotNull(device.wait(Until.findObject(allTabs), IsolatedApp.waitMs)) { "no All Tabs in the sheet" }.click()
            check(device.wait(Until.hasObject(By.res(ID, "tabCard")), IsolatedApp.waitMs)) { "no cards" }
            picture("tabs")
        }
    }

    /** The longest of the sentences in the place of a page, and the only one with two buttons. */
    @Test fun aNetworkThatIsClosed() {
        assumeTrue("this phone's WebView opens no page of Plain", given.getString("matrixPages") == "yes")
        val app = launched("-PlainSystemAccess", "cellular=denied")
        open("http://nowhere.invalid/")
        check(device.wait(Until.hasObject(By.res(ID, "pageStateSecond")), IsolatedApp.LAUNCH_MS)) { "the page does not say it" }
        app.toTheBar()
        picture("closed-network")
    }

    private fun open(address: String) =
        IsolatedApp.startAsAnotherApp(Intent(Intent.ACTION_VIEW, Uri.parse(address)).setClassName(ID, "com.plainbrowser.app.RouterActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    private fun isKeyboardUp() = instrumentation.uiAutomation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }

    private companion object { const val GRID = 24 }
}
