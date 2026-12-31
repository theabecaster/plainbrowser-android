package com.plainbrowser.platform.android

import android.app.Activity
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.platform.android.AccessState.*
import com.plainbrowser.platform.android.SystemFeature.*
import com.plainbrowser.testing.phone.PhoneShell
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A screen that asks. What it holds of the app's is only the permissions in the test's own manifest. */
class AccessScreen : Activity() {
    val answers = LinkedBlockingQueue<Unit>()
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) { answers += Unit }
    fun mayExplain(feature: SystemFeature) = feature.permissions.any(::shouldShowRequestPermissionRationale)
}

class CameraPolicy : DeviceAdminReceiver()

/**
 * The states of DA-052 from a real Android, for a freshly installed test app. What would change a phone's own settings runs on an emulator alone.
 */
@RunWith(AndroidJUnit4::class)
class SystemAccessOnThePhoneTests {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val isEmulator = Build.HARDWARE in setOf("ranchu", "goldfish")
    private val access = systemAccess(context)
    private val screen = instrumentation.startActivitySync(Intent(context, AccessScreen::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as AccessScreen

    @After fun close() = screen.finish()

    private fun shell(command: String) = PhoneShell.ask(instrumentation.uiAutomation, command)
    private fun state(feature: SystemFeature) = runBlocking { access.state(feature, screen.mayExplain(feature)) }

    /** Asks, presses one of [buttons] of Android's own question if there are any, and returns the state after the answer. */
    private fun ask(feature: SystemFeature, vararg buttons: String): AccessState {
        instrumentation.runOnMainSync { screen.requestPermissions(feature.permissions.toTypedArray(), 1) }
        if (buttons.isNotEmpty()) press(buttons.map { "com.android.permissioncontroller:id/$it" })
        checkNotNull(screen.answers.poll(10, TimeUnit.SECONDS)) { "Android gave no answer for $feature" }
        return runBlocking { access.answered(feature, screen.mayExplain(feature)) }
    }

    private fun press(ids: List<String>) {
        val limit = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < limit) {
            val button = ids.firstNotNullOfOrNull { instrumentation.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId(it)?.firstOrNull() }
            if (button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
            // Android's question is another app's window: nothing tells this process that its button is there.
            SystemClock.sleep(100)
        }
        error("no button of $ids")
    }

    @Test fun theMicrophoneFromTheFirstQuestionToTheLast() {
        assertEquals(NEVER_ASKED, state(MICROPHONE))
        assertEquals(DENIED, ask(MICROPHONE, "permission_deny_button"))
        assertEquals(DENIED, state(MICROPHONE))
        assertEquals(DENIED_FOR_GOOD, ask(MICROPHONE, "permission_deny_and_dont_ask_again_button", "permission_deny_button"))
        assertEquals("Android answers by itself", DENIED_FOR_GOOD, ask(MICROPHONE))
        assertEquals("a new process remembers", DENIED_FOR_GOOD, runBlocking { systemAccess(context).state(MICROPHONE, screen.mayExplain(MICROPHONE)) })
        shell("pm grant ${context.packageName} ${MICROPHONE.permissions.single()}")
        assertEquals(ALLOWED, state(MICROPHONE))
    }

    @Test fun theRoughLocationIsEnoughAndThePhonesSwitchCounts() {
        assertEquals(NEVER_ASKED, state(LOCATION))
        shell("pm grant ${context.packageName} android.permission.ACCESS_COARSE_LOCATION")
        val isOn = context.getSystemService(LocationManager::class.java).isLocationEnabled
        assertEquals(if (isOn) ALLOWED else SWITCHED_OFF, state(LOCATION))
        if (!isEmulator) return
        shell("cmd location set-location-enabled ${!isOn}")
        try {
            assertEquals(if (isOn) SWITCHED_OFF else ALLOWED, state(LOCATION))
        } finally {
            shell("cmd location set-location-enabled $isOn")
        }
    }

    /** Fails without the `<queries>` entry of this module's manifest. */
    @Test fun theRecognizerIsSeen() {
        val phone = AndroidPhone(context)
        assumeTrue("the phone has a recognizer of its own", phone.hasOnDeviceRecognizer)
        assertTrue(phone.seesRecognizer)
    }

    @Test fun aPhoneWithoutARecognizerSaysSo() {
        assumeTrue(!AndroidPhone(context).hasOnDeviceRecognizer)
        assertEquals(NO_RECOGNIZER, state(DICTATION))
    }

    /** Android has this permission since 17. Before there is nothing to ask. */
    @Test fun theLocalNetworkIsOpenBeforeAndroid17() = assertEquals(if (Build.VERSION.SDK_INT >= 37) NEVER_ASKED else ALLOWED, state(LOCAL_NETWORK))

    @Test fun anOpenNetworkIsAllowed() = assertEquals(ALLOWED, state(NETWORK))

    @Test fun aPolicyClosesTheCamera() {
        assumeTrue("only an emulator is ever managed", isEmulator)
        assertEquals(NEVER_ASKED, state(CAMERA))
        val admin = ComponentName(context, CameraPolicy::class.java)
        val policy = context.getSystemService(DevicePolicyManager::class.java)
        val said = shell("dpm set-device-owner ${admin.flattenToString()}")
        assertTrue(said, policy.isDeviceOwnerApp(context.packageName))
        try {
            policy.setCameraDisabled(admin, true)
            assertEquals(BLOCKED_BY_POLICY, state(CAMERA))
        } finally {
            policy.setCameraDisabled(admin, false)
            @Suppress("DEPRECATION") policy.clearDeviceOwnerApp(context.packageName)
        }
    }
}
