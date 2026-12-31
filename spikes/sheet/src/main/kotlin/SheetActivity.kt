package com.plainbrowser.spike.sheet

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Bundle
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import com.plainbrowser.ui.designsystem.compose.PlainTheme

/**
 * One window with a page and a sheet. `kind`: `ours` (content made in the tap, then the first frame), `late` (the empty paper moves with the first
 * frame and the content comes in the next), `views` (as ours, the content in Views), `material` (ModalBottomSheet). `warm`: a hidden composition of
 * other content is made at idle after the start, and thrown away.
 */
class SheetActivity : ComponentActivity() {
    private lateinit var root: FrameLayout
    private var sheet: SpikeSheet? = null
    /** The root of the window that the sheet is in. */
    private var watched: View? = null
    private var materialIsUp by mutableStateOf(false)
    private val kind by lazy { intent.getStringExtra("kind") ?: "ours" }

    private val marks = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            Meter.mark(intent.getStringExtra("name") ?: "?")
            Meter.say(fieldPlace())
            Meter.say("state ime=${watched?.rootWindowInsets?.isVisible(WindowInsets.Type.ime())} open=${sheet != null || materialIsUp}")
            sheet?.report()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Meter.id = intent.getStringExtra("id") ?: "0"
        window.setDecorFitsSystemWindows(false)
        root = FrameLayout(this)
        val page = TextView(this).apply {
            text = "A page"
            textSize = 40f
            gravity = Gravity.CENTER
            setBackgroundColor(Color.rgb(214, 226, 214))
            setOnClickListener { open() }
        }
        root.addView(page)
        setContentView(root)
        Meter.say("start kind=$kind warm=${intent.getBooleanExtra("warm", false)} tall=${intent.getBooleanExtra("tall", true)}")
        Meter.follow(window)
        Meter.watch(root)
        watched = root
        registerReceiver(marks, IntentFilter("sp11.mark"), RECEIVER_EXPORTED)
        if (intent.getBooleanExtra("warm", false)) root.postDelayed({ Looper.myQueue().addIdleHandler { warm(); false } }, 300)
    }

    override fun onDestroy() {
        unregisterReceiver(marks)
        super.onDestroy()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) Meter.tapped(event.eventTimeNanos)
        return super.dispatchTouchEvent(event)
    }

    private fun warm() {
        val start = System.nanoTime()
        val hidden = ComposeView(this).apply {
            setContent { PlainTheme { OtherContent() } }
            visibility = View.INVISIBLE
        }
        root.addView(hidden, 0)
        root.post { root.post {
            root.removeView(hidden)
            Meter.say("warm ms=${(System.nanoTime() - start) / 1_000_000}")
        } }
    }

    private fun open() {
        Meter.step("click")
        val isTall = intent.getBooleanExtra("tall", true)
        if (kind == "material") return openMaterial(isTall)
        val sheet = SpikeSheet(this, isTall)
        this.sheet = sheet
        root.addView(sheet)
        sheet.closed = {
            root.removeView(sheet)
            this.sheet = null
            Meter.say("closed kind=$kind")
        }
        Meter.opens(from = root.height.toFloat()) { sheet.place }
        val content = if (kind == "views") viewContent(this, isTall) else ComposeView(this).apply { setContent { PlainTheme { SheetContent(isTall, sheet.foot, isInViews = true) } } }
        Meter.step("made")
        sheet.open(content, isLate = kind == "late")
        Meter.step("measured")
    }

    private fun openMaterial(isTall: Boolean) {
        materialIsUp = true
        val host = ComposeView(this)
        host.setContent {
            PlainTheme {
                if (!materialIsUp) return@PlainTheme
                val state = rememberBottomSheetState(SheetValue.Hidden, if (isTall) setOf(SheetValue.Hidden, SheetValue.PartiallyExpanded, SheetValue.Expanded) else setOf(SheetValue.Hidden, SheetValue.Expanded))
                fun where() = runCatching { state.requireOffset() }.getOrNull()
                remember { Meter.opens(from = null, ::where) }
                ModalBottomSheet(onDismissRequest = { materialIsUp = false; Meter.say("closed kind=material"); root.removeView(host) }, sheetState = state) {
                    val view = LocalView.current
                    DisposableEffect(view) {
                        val dialog = generateSequence(view as Any?) { (it as? View)?.parent }.filterIsInstance<DialogWindowProvider>().firstOrNull()?.window
                        if (dialog != null) {
                            Meter.follow(dialog)
                            Meter.watch(dialog.decorView)
                            watched = dialog.decorView
                        } else Meter.say("no dialog window")
                        onDispose {}
                    }
                    PlainTheme { SheetContent(isTall, foot = null, isInViews = false, modifier = if (isTall) Modifier.fillMaxHeight(0.94f) else Modifier) }
                }
            }
        }
        root.addView(host, 0)
    }
}

internal fun View.imeTop(): Int = rootView.height - (rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0)
