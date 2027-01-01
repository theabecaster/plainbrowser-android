package com.plainbrowser.ui.designsystem

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.PowerManager
import android.view.View
import android.view.WindowManager
import java.util.concurrent.Executor
import java.util.function.Consumer

/**
 * What the phone allows of glass just now, for every piece of glass in a window that shows, covered or not. The phone is asked and listened to only while there
 * is one, and tells of a change by itself. Main thread only.
 */
internal class GlassSystem private constructor() {
    private val glasses = ArrayList<GlassView>()
    private var watch: Watch? = null

    /** What the phone says, and what a test wants in its place. */
    private var ofPhone = FREE
        set(value) {
            field = value
            tell()
        }
    var ofTest: GlassConditions? = null
        set(value) {
            field = value
            tell()
        }

    var conditions = ofPhone
        private set

    private fun tell() {
        val now = ofTest ?: ofPhone
        if (now == conditions) return
        conditions = now
        for (at in glasses.indices) glasses[at].conditionsChanged()
    }

    fun add(glass: GlassView) {
        if (watch == null) watch = Watch(glass)
        glasses += glass
    }

    /** As it stands now, for glass that is no [GlassView]: where none of those has the system listen, the phone is asked. */
    fun now(of: View): GlassConditions {
        if (ofTest == null && watch?.listens != true) ofPhone = says(of.context.getSystemService(WindowManager::class.java), of.context.getSystemService(PowerManager::class.java))
        return conditions
    }

    private fun says(windows: WindowManager, power: PowerManager) =
        ofPhone.copy(blursAcrossWindows = windows.isCrossWindowBlurEnabled, savesBattery = power.isPowerSaveMode, heat = power.currentThermalStatus)

    /** Some of [glass] may be on the screen from this frame on. */
    fun seen(glass: GlassView) { watch?.askOnce(glass) }

    fun remove(glass: GlassView) {
        glasses -= glass
        if (glasses.isNotEmpty()) return
        watch?.end()
        watch = null
    }

    /**
     * It asks before the first frame that shows glass: a look that changes a frame after each start is a flicker. It listens once the frame is drawn in which
     * its first glass came, shown or covered: the window that Android wants for that, and the signing up, took 2 ms of a cold start's. The questions alone take
     * half of one, and a start with all glass covered does not pay them before its first frame.
     */
    private inner class Watch(first: View) : BroadcastReceiver(), PowerManager.OnThermalStatusChangedListener {
        // The app's own, with a screen: no activity is held by what outlives it.
        private val app = first.context.applicationContext
        private val display = first.display
        private var windows: WindowManager? = null
        val listens get() = windows != null
        private val power by lazy(LazyThreadSafetyMode.NONE) { app.getSystemService(PowerManager::class.java) }
        private val blurs = Consumer<Boolean> { if (watch === this) ofPhone = ofPhone.copy(blursAcrossWindows = it) }

        private var hasAsked = false

        init { first.post { if (watch === this) begin() } }

        fun askOnce(of: View) { if (!hasAsked) ask(of.context.getSystemService(WindowManager::class.java)) }

        private fun ask(windows: WindowManager) {
            hasAsked = true
            ofPhone = says(windows, power)
        }

        private fun begin() {
            val windows = app.createWindowContext(display, WindowManager.LayoutParams.TYPE_APPLICATION, null).getSystemService(WindowManager::class.java)
            this.windows = windows
            windows.addCrossWindowBlurEnabledListener(app.mainExecutor, blurs)
            power.addThermalStatusListener(app.mainExecutor, this)
            app.registerReceiver(this, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), Context.RECEIVER_NOT_EXPORTED)
            // It may have changed since the first question.
            ask(windows)
        }

        override fun onReceive(context: Context, intent: Intent) { if (watch === this) ofPhone = ofPhone.copy(savesBattery = power.isPowerSaveMode) }
        override fun onThermalStatusChanged(status: Int) { if (watch === this) ofPhone = ofPhone.copy(heat = status) }

        fun end() {
            val windows = windows ?: return
            windows.removeCrossWindowBlurEnabledListener(blurs)
            power.removeThermalStatusListener(this)
            app.unregisterReceiver(this)
        }
    }

    companion object {
        val FREE = GlassConditions(blursAcrossWindows = true, savesBattery = false, heat = PowerManager.THERMAL_STATUS_NONE, isForcedOpaque = false)
        val shared by lazy(LazyThreadSafetyMode.NONE) { GlassSystem() }
    }
}

/** For tests and the token screen: the glass that they want, whatever this phone allows. Higher contrast is opaque all the same. */
object GlassForTests {
    /** Hears on its thread who makes a drawing. */
    @Volatile var makes: (() -> Unit)? = null
    /** Gets the work on each copy of a window, and may hold it back. */
    @Volatile var copies: Executor? = null
    /** Hears of each picture of a window as it is made, on its thread. */
    @Volatile var pictures: ((Bitmap) -> Unit)? = null

    /** What the card's glass shows of what lies behind it. */
    fun behind(menu: PlainMenu) = menu.picture
    fun behind(dialog: CardDialog) = dialog.picture

    /** @param isOpaque true: all glass is opaque, as `-PlainOpaqueMaterial` of a test launch asks; false: none of it, on an emulator without blurs too; null: as the phone has it */
    fun set(isOpaque: Boolean?) { GlassSystem.shared.ofTest = isOpaque?.let { GlassSystem.FREE.copy(isForcedOpaque = it) } }
}
