package com.plainbrowser.engine.webwebview

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.LoadFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test

/** The local network, which Android closes to an app without a permission since 17 (docs/plan/02, 2.11). On an emulator: its neighbour is the computer, where nobody listens at this port. (Chromium refuses the low ones by itself.) */
class WebViewLanTests {
    private val phone = InstrumentationRegistry.getInstrumentation()
    private val neighbour = "http://10.0.2.2:61999/"
    private fun mayUse() = phone.targetContext.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    private suspend fun Stage.fails(page: WebViewPage, told: Told, address: String, last: String = address): LoadFailure {
        page.load(address)
        until("$address fails: ${told.now}") { told.now.run { !isLoading && this.address == last && failure != null } }
        return told.now.failure!!.reason
    }

    /** One test, since a permission can be given once in a process: to take it back ends the process. */
    @Test fun whatTheEngineMayNotReach() {
        assumeTrue("only an emulator has this neighbour", Build.HARDWARE in setOf("ranchu", "goldfish"))
        // No page opens on the emulators of older Androids. That nothing is asked there: SystemAccessOnThePhoneTests.
        assumeTrue("Android has this permission since 17", Build.VERSION.SDK_INT >= 37)
        assertFalse("a fresh app may not", mayUse())
        val parts = "<title>here</title><iframe src='$neighbour'></iframe><script>const over = [new Promise((on) => { const it = new Image(); it.onerror = on; it.src = '${neighbour}a.png' }), " +
            "fetch('$neighbour', {mode: 'no-cors'}).catch(() => 0)]; Promise.all(over).then(() => { document.title = 'its parts failed' })</script>"
        TestSite(onward = { path -> (302 to neighbour).takeIf { path == "/onward" } }) { if (it == "/parts") parts else "<title>here</title>" }.use { site ->
            onStage(mayUseLocalNetwork = ::mayUse) {
                val told = Told()
                val page = page(told)
                val here = "http://localhost:${site.port}"
                suspend fun parts() {
                    page.load("$here/parts")
                    until("the parts fail: ${told.now}") { told.now.title == "its parts failed" && !told.now.isLoading }
                    still()
                    assertNull("the page itself has not", told.now.failure)
                }
                assertEquals(LoadFailure.LocalNetwork, fails(page, told, neighbour))
                parts()
                assertEquals("a server sends there", LoadFailure.LocalNetwork, fails(page, told, "$here/onward", last = neighbour))
                val nobody = "http://nobody-is-called-this.local/"
                assertEquals(LoadFailure.LocalNetwork, fails(page, told, nobody))
                phone.uiAutomation.grantRuntimePermission(phone.targetContext.packageName, Manifest.permission.ACCESS_LOCAL_NETWORK)
                assertEquals("the engine that runs has it at once", LoadFailure.Refused, fails(page, told, neighbour))
                assertEquals("a name that nobody has", LoadFailure.NotFound, fails(page, told, nobody))
                parts()
                end(page)
            }
        }
    }
}
