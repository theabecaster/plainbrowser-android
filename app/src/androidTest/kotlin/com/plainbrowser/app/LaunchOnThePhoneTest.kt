package com.plainbrowser.app

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewTreeObserver
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.LaunchHint
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.storage.LaunchMemory
import com.plainbrowser.core.storage.LaunchRecord
import com.plainbrowser.platform.android.launchFolder
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.ui.designsystem.isPrivateLook
import java.io.File
import kotlin.time.Clock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What stands on the first frame of a process (docs/plan/01, A1.4). Each test is a process of its own, in this order, and finds what the one before it left:
 * `scripts/first-window-phone.sh` runs them.
 */
@RunWith(AndroidJUnit4::class)
class LaunchOnThePhoneTest {
    /** What the window was as its first frame was drawn, and which threads were there that were not before. */
    private class Seen(val hasPicture: Boolean, val isPrivate: Boolean, val isInField: Boolean, val isLoaded: Boolean, val threads: Set<String>)

    private var seen: Seen? = null

    private fun begin(vararg arguments: String): BrowserActivity {
        val app = instrumentation.targetContext.applicationContext as Application
        val before = Thread.getAllStackTraces().keys.toSet()
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityPostCreated(activity: Activity, state: Bundle?) {
                val window = activity as? BrowserActivity ?: return
                window.window.decorView.viewTreeObserver.addOnDrawListener(ViewTreeObserver.OnDrawListener {
                    if (seen == null) seen = Seen(
                        window.area.foreground != null, window.area.context.isPrivateLook, window.isInField, windows.isLoaded,
                        (Thread.getAllStackTraces().keys - before).map { it.name }.toSet(),
                    )
                })
            }

            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        return start("TestEntry", flags = 0, listOf(TestIsolation.TEST_STORE, *arguments))
    }

    /** A busy Mac's emulator may read later than Plain waits. Then the frame says nothing, and the script tries again. On a phone it is a fault, and so is a frame that went without though nothing was late. */
    private fun skipIfLate(window: BrowserActivity, isAsItMust: Boolean, leave: () -> Unit) {
        if (isAsItMust || !PhoneSettings.isEmulator || waitFor { true.takeIf { window.launch?.isLate == true } } == null) return
        onMain(leave)
        assumeTrue("read too late for the first frame", false)
    }

    private fun folder() = launchFolder(instrumentation.targetContext)

    private fun isWritten(text: String) = assertNotNull("$text is written", waitFor {
        true.takeIf { checkNotNull(TestIsolation.directory).walkTopDown().filter(File::isFile).any { text in it.readBytes().toString(Charsets.ISO_8859_1) } }
    })

    /** Nothing was left: the field has the keys as the frame is drawn, and nothing else has begun. */
    @Test fun firstItOpensToSearch() {
        val window = begin(TestIsolation.RESET)
        val seen = seen!!
        assertTrue("the field has the keys", seen.isInField)
        assertNull("Android's line under the field", window.field.background)
        assertEquals("AutoFill is asked in the first layout", View.AUTOFILL_TYPE_NONE, window.field.autofillType)
        assertTrue("room for a finger", window.field.height >= 48 * window.resources.displayMetrics.density - 1)
        assertFalse("a picture, private or read stored tabs", seen.hasPicture || seen.isPrivate || seen.isLoaded)
        note("threads that came before the first frame: ${seen.threads.sorted()}")
        val heron = "https://heron.example/"
        val tab = onMain { windows.store.open(heron, window = window.id) }
        onMain { window.moveTaskToBack(true) }
        isWritten(heron)
        val hint = LaunchHint(tab, window.id, "${window.id}-1.webp", heron, Clock.System.now())
        val memory = LaunchMemory(folder())
        memory.write(window.id, LaunchRecord.LastTab(hint))
        val picture = Bitmap.createBitmap(90, 160, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        memory.picture(hint)!!.outputStream().use { assertTrue(picture.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 100, it)) }
    }

    /** The picture is there with the frame, and gives way once its page has been drawn or cannot be. */
    @Test fun thenItsPictureIsOnTheFirstFrame() {
        val window = begin()
        val seen = seen!!
        skipIfLate(window, seen.hasPicture) { window.moveTaskToBack(true) }
        assertTrue("the picture", seen.hasPicture)
        assertFalse("the field, private or read stored tabs", seen.isInField || seen.isPrivate || seen.isLoaded)
        eventually("the picture gives way") { true.takeIf { windows.isLoaded && window.area.foreground == null } }
        LaunchMemory(folder()).write(window.id, LaunchRecord.Private)
        onMain { window.finishAndRemoveTask() }
    }

    /** Only the word is known. Coal stands until the stored tabs say that no private tab is left. */
    @Test fun thenOneThatWasPrivateIsBareCoal() {
        val window = begin()
        val seen = seen!!
        assumeTrue("the case before left no word", folder().resolve("last").readText() == PRIVATE)
        skipIfLate(window, seen.isPrivate) { window.finishAndRemoveTask() }
        assertTrue("Coal", seen.isPrivate)
        assertFalse("a picture, the field or read stored tabs", seen.hasPicture || seen.isInField || seen.isLoaded)
        eventually("the ordinary window") { true.takeIf { windows.isLoaded && !window.area.context.isPrivateLook && window.isInField } }
        assertNull(window.area.foreground)
        assertEquals("nothing but the word", PRIVATE, folder().resolve("last").readText())
        onMain { window.finishAndRemoveTask() }
    }

    private companion object {
        const val PRIVATE = "1\nprivate\nend"
    }
}
