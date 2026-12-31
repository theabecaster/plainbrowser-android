package com.plainbrowser.app

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.Parcel
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.engine.web.EngineFactory
import com.plainbrowser.engine.web.EnginePool
import com.plainbrowser.engine.web.Later
import com.plainbrowser.engine.web.ProfileGate
import com.plainbrowser.engine.web.TabShell
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.WeakHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * What a UI test cannot do or see from outside until the browser has the controls for it: a private tab, a window made anew in its place, the tabs, tabs that go
 * to another window, a second pool, and what Android was given to keep (docs/plan/01, 2.10). `content://<application id>.door`, one method for each.
 *
 * It holds test data alone: it answers in an isolated run and in no other, so it says nothing of a person's Plain Dev. Only the shell may ask (DUMP), and
 * `verifyManifest`, `verifyComposition` and `verifyTestCode` refuse it in any build but Plain Dev's debug build.
 */
class TestDoor : ContentProvider() {
    /** What Android itself took from each window that has been left. Main thread. */
    private val taken = WeakHashMap<Activity, ByteArray>()
    private var made = 0

    override fun onCreate(): Boolean {
        (context!!.applicationContext as Application).registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, state: Bundle?) { if (activity is BrowserActivity) made += 1 }
            override fun onActivityStarted(activity: Activity) { val _ = taken.remove(activity) }
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityPostSaveInstanceState(activity: Activity, state: Bundle) {
                if (activity is BrowserActivity && TestIsolation.isActive) taken[activity] = bytes(state)
            }
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        return true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        // Android asks for the permission before it hands over a provider, and not again for a call.
        context!!.enforceCallingPermission(Manifest.permission.DUMP, null)
        check(TestIsolation.isActive) { "the tests' door is open in an isolated run alone" }
        return runBlocking(Dispatchers.Main) {
            val windows = (context!!.applicationContext as PlainApplication).services.windows
            val tasks = context!!.getSystemService(ActivityManager::class.java).appTasks
            // Without a name it is the only one: a shell cannot read the list that "windows" gives.
            fun window() = windows.live(arg?.let(UUID::fromString) ?: windows.store.windows.map { it.id }.single { windows.live(it) != null }) as BrowserActivity
            when (method) {
                "windows" -> Bundle().apply {
                    putInt("made", made)
                    putIntegerArrayList("tasks", ArrayList(tasks.mapNotNull { it.taskInfo?.taskId }))
                    putStringArrayList("live", ArrayList(windows.store.windows.map { it.id }.filter { windows.live(it) != null }.map(UUID::toString)))
                }
                "window" -> Bundle().apply {
                    val window = window()
                    val shown = windows.store.window(window.id)
                    putInt("task", window.taskId)
                    putBoolean("isPrivate", window.showsPrivate)
                    putInt("privateTabs", shown?.privateTabIDs.orEmpty().size)
                    putString("tabs", shown?.tabIDs.orEmpty().joinToString(" ") { "${windows.store.tabs.getValue(it).url}${if (it == shown?.selectedTabID) "*" else ""}" })
                }
                // Nothing in it as long as the window can be seen.
                "taken" -> Bundle().apply { putByteArray("bytes", taken[window()]) }
                "openPrivateTab" -> Bundle().also { windows.store.open(extras?.getString("address"), window = window().id, isPrivate = true) }
                "closePrivateTabs" -> Bundle().also { windows.store.closeAllTabs(window().id, isPrivate = true) }
                "chooseTab" -> Bundle().also { windows.store.select(windows.store.window(window().id)!!.tabIDs[extras!!.getInt("at")]) }
                "close" -> Bundle().also { window().finishAndRemoveTask() }
                "recreate" -> Bundle().also { window().recreate() }
                "bringForward" -> Bundle().also { tasks.first { it.taskInfo?.taskId == arg!!.toInt() }.moveToFront() }
                "moveTabs" -> Bundle().also { windows.store.mergeWindow(window().id, UUID.fromString(extras!!.getString("to"))) }
                "secondPool" -> Bundle().apply { putString("refusal", secondPool()) }
                else -> error("the tests' door knows no $method")
            }
        }
    }

    /** Beside the browser's own pool, which is there before it. Nothing of the engine is asked for. */
    private fun secondPool(): String? {
        val _ = (context!!.applicationContext as PlainApplication).services.browser()
        return try {
            val _ = EnginePool(unused<EngineFactory>(), unused<Later>(), unused<TabShell>(), ProfileGate(unused(), CoroutineScope(Dispatchers.Unconfined), { error("no note") }))
            null
        } catch (refusal: IllegalStateException) { refusal.message }
    }

    private inline fun <reified T : Any> unused(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> error("a second pool used ${method.name}") } as T

    private fun bytes(state: Bundle): ByteArray {
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(state)
            return parcel.marshall()
        } finally { parcel.recycle() }
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
}
