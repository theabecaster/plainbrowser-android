package com.plainbrowser.app

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.Process
import android.view.ViewTreeObserver
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.LaunchHint
import com.plainbrowser.core.shared.PlainCommand
import com.plainbrowser.core.storage.LaunchMemory
import com.plainbrowser.core.storage.LaunchRecord
import com.plainbrowser.platform.android.launchFolder
import java.util.UUID
import kotlin.time.Clock
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Android hands the intent of a window to a second process, with its copy of a link that has run. The two tests run one after the other, each in a process of
 * its own, on the store that stays: only `scripts/link-router-phone.sh` runs them, on an app it installed. The link's address names the first process.
 */
@RunWith(AndroidJUnit4::class)
class CopyAfterTheProcessTest {
    private val sent = UUID(7, 7)

    /** On its first frame. Null: nothing was drawn. */
    private var hadPicture: Boolean? = null
    private var hadField: Boolean? = null

    private val look = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityPostCreated(activity: Activity, state: Bundle?) {
            val window = activity as? BrowserActivity ?: return
            window.window.decorView.viewTreeObserver.addOnDrawListener(ViewTreeObserver.OnDrawListener {
                if (hadPicture == null) hadPicture = window.area.foreground != null
                // At any time.
                hadField = hadField == true || window.isInField
            })
        }

        override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    private fun start(address: String): BrowserActivity {
        (instrumentation.targetContext.applicationContext as Application).registerActivityLifecycleCallbacks(look)
        val intent = Intent(instrumentation.targetContext, BrowserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        CommandCopy.write(Delivery(PlainCommand.Open(address), sent), intent)
        return instrumentation.startActivitySync(intent) as BrowserActivity
    }

    private fun tabs() = onMain { windows.store.tabs.values.map { it.id to it.url } }

    @Test fun aFirstProcess() {
        val address = "https://heron${Process.myPid()}.example/"
        val window = start(address)
        eventually("its tab") { true.takeIf { windows.isLoaded && sent in windows.store.tabs } }
        assertEquals(listOf(sent to address), tabs())
        // Another tab is the one shown, so that the second process has to do something for the link.
        onMain { windows.store.open("https://ibis.example/", window = window.id) }
        assertNotEquals(sent, onMain { windows.store.selectedTabID(window.id) })
        runBlocking { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { windows.store.flush() } }
        assertEquals(1, window.getSystemService(ActivityManager::class.java).appTasks.size)
        assertEquals("a picture, the field", false to false, hadPicture to hadField)
        // What a window leaves whose last tab was the ibis, with a picture: the next one must not show it, because it comes for the link.
        val hint = LaunchHint(onMain { windows.store.selectedTabID(window.id)!! }, window.id, "${window.id}-1.webp", "https://ibis.example/", Clock.System.now())
        val memory = LaunchMemory(launchFolder(instrumentation.targetContext))
        memory.write(window.id, LaunchRecord.LastTab(hint))
        val picture = Bitmap.createBitmap(90, 160, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        memory.picture(hint)!!.outputStream().use { assertTrue(picture.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 100, it)) }
    }

    @Test fun aSecondProcess() {
        val window = start("https://egret.example/")
        eventually("the stored tabs") { true.takeIf { windows.isLoaded && windows.store.selectedTabID(window.id) == sent } }
        assertEquals("both tabs of before, and no other", listOf("ibis"), tabs().filter { it.first != sent }.map { it.second!!.substringAfter("//").substringBefore('.') })
        val address = tabs().single { it.first == sent }.second
        assertNotEquals("another process", "https://heron${Process.myPid()}.example/", address)
        assertEquals("the stored tab, not a new one", true, address!!.startsWith("https://heron"))
        assertEquals("the last tab's picture, the field", false to false, hadPicture to hadField)
        window.end()
    }
}
