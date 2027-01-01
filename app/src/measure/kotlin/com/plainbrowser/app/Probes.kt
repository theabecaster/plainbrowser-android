package com.plainbrowser.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.Space
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.signposts.HardwareProbe
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil

/** The values a test reads from outside, by the iPhone's identifiers: each a [probe] in every window, and a row of [ProbeProvider]. */
object Probes {
    private val values = ConcurrentHashMap<String, String>()
    private val decors = Collections.newSetFromMap(WeakHashMap<ViewGroup, Boolean>())

    fun value(id: String): String? = values[id]

    /** Main thread. */
    fun set(id: String, value: String) {
        check(Looper.getMainLooper().isCurrentThread) { "a probe is written on the main thread" }
        if (values.put(id, value) == value) return
        for (decor in decors) decor.findViewWithTag<View>(id)?.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) ?: add(id, decor)
    }

    /** Main thread. */
    fun show(window: Window) {
        val decor = window.decorView as ViewGroup
        if (decors.add(decor)) for (id in values.keys) add(id, decor)
    }

    private fun add(id: String, decor: ViewGroup) {
        val side = ceil(decor.resources.displayMetrics.density).toInt()
        decor.addView(probe(decor.context, id), FrameLayout.LayoutParams(side, side, Gravity.TOP or Gravity.LEFT))
    }
}

/**
 * One value as a node: a [Space] that is shown, so that UiAutomator does not skip it. It draws nothing and takes no touch, and is of no class of its own, for `PageArea` passes over that one alone.
 * It stands below the system's bars: Android calls a node invisible when another window, such as the status bar's, lies over all of it.
 */
private fun probe(context: Context, id: String) = Space(context).apply {
    tag = id
    // A new one is invisible.
    visibility = View.VISIBLE
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    accessibilityDelegate = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.viewIdResourceName = id
            info.text = Probes.value(id)
        }
    }
    setOnApplyWindowInsetsListener { view, insets ->
        // The window's own: what arrives here may have lost what the views before this one used up.
        val bars = (view.rootWindowInsets ?: insets).getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        view.translationX = bars.left.toFloat()
        view.translationY = bars.top.toFloat()
        insets
    }
    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = view.requestApplyInsets()
        override fun onViewDetachedFromWindow(view: View) = Unit
    })
}

private const val STORED_ROW = "storedRow"

/**
 * `content://<application id>.probes/<identifier>`: the same value as one row with one column, or no row. `storedRow` is a setting in the store of an
 * isolated run, read there each time; an insert writes it (scripts/smoke.sh).
 */
class ProbeProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor =
        MatrixCursor(arrayOf("value")).apply {
            val id = uri.lastPathSegment
            (if (id == STORED_ROW) storedRow(context!!) else id?.let(Probes::value))?.let { addRow(arrayOf(it)) }
        }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        if (uri.lastPathSegment == STORED_ROW) storedRow(context!!, values!!.getAsString("value"))
        return null
    }

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
}

/**
 * The iPhone's `TestIsolationMarker`: every window of an isolated run says so. A UI test looks for it right after each launch and ends the
 * app when it is missing, so a build that ignored the arguments cannot go on touching a person's data.
 */
object IsolationMarker {
    const val ID = "plainTestIsolation"
    private const val STORE_READY = "store:ready"
    private const val HARDWARE = "hardwareProbe"
    private const val HARDWARE_EVERY_MS = 500L // as on the iPhone
    private var storeReady = false
    private var begun = false
    /** What the build adds to the value: debug counts the moments of `TestIsolation.note`. */
    var extra: () -> String = { "" }

    /** Main thread, in an isolated run. */
    fun begin(context: Context) {
        if (begun) return
        begun = true
        startBuildProbes(context)
        update()
        if (HardwareProbe.isOn) hardware()
    }

    /** The database is open and handed to the address bar and the sheets. Main thread. */
    fun storeIsReady() {
        if (!TestIsolation.isActive) return
        storeReady = true
        update()
    }

    fun update() = Probes.set(ID, TestIsolation.mode.key + (if (storeReady) " $STORE_READY" else "") + extra())

    private fun hardware() {
        Probes.set(HARDWARE, HardwareProbe.line)
        Handler(Looper.getMainLooper()).postDelayed(::hardware, HARDWARE_EVERY_MS)
    }
}
