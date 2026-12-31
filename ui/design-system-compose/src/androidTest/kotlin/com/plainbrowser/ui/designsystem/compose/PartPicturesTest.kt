package com.plainbrowser.ui.designsystem.compose

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.view.ContextThemeWrapper
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.ui.designsystem.GlassForTests
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Paper
import com.plainbrowser.ui.designsystem.withPrivateLook
import java.io.File
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Pictures of the samples of the chrome's parts, for a person to look at: one after another in `files/parts` of this test app. Only our own window is in
 * them, never the phone's bars or what lies over it.
 */
@RunWith(AndroidJUnit4::class)
class PartPicturesTest {
    @get:Rule val byDay = PhoneByDay()

    @After fun glassAsThePhoneHasIt() = onMain { GlassForTests.set(isOpaque = null) }

    @Test fun day() = pictures("day", Look.Day)
    @Test fun night() = pictures("night", Look.Night)
    @Test fun dayContrast() = pictures("day-contrast", Look(isDark = false, isHighContrast = true))
    @Test fun nightContrast() = pictures("night-contrast", Look(isDark = true, isHighContrast = true))
    @Test fun coal() = pictures("private", Look.Coal)
    @Test fun coalContrast() = pictures("private-contrast", Look(isDark = true, isPrivate = true, isHighContrast = true))
    @Test fun dayLarge() = pictures("day-large", Look.Day, isLarge = true)
    @Test fun dayMirrored() = pictures("day-mirrored", Look.Day, isMirrored = true)
    @Test fun nightLargeMirrored() = pictures("night-large-mirrored", Look.Night, isLarge = true, isMirrored = true)

    private fun pictures(name: String, look: Look, isLarge: Boolean = false, isMirrored: Boolean = false) {
        setNight(if (look.isDark) "yes" else "no")
        setContrast(if (look.isHighContrast) "1.0" else "0.0")
        onMain { GlassForTests.set(isOpaque = false) }
        val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "parts").apply { mkdirs() }
        inWindow { activity ->
            eventually("the look", look) { Look.of(activity.withPrivateLook(look.isPrivate)) }
            val scroll = onMain {
                val scaled = if (!isLarge) activity else ContextThemeWrapper(
                    activity.createConfigurationContext(Configuration(activity.resources.configuration).apply { fontScale = 2f }), android.R.style.Theme_DeviceDefault_NoActionBar,
                )
                show(activity, scaled.withPrivateLook(look.isPrivate), isMirrored)
            }
            eventually("laid out", true) { scroll.isShown && scroll.height > 0 && scroll.windowVisibility == View.VISIBLE && activity.hasWindowFocus() }
            var number = 0
            do {
                frames(6)
                File(folder, "$name-${++number}.png").outputStream().use { activity.picture().compress(Bitmap.CompressFormat.PNG, 100, it) }
                val before = onMain { scroll.scrollY }
                onMain { scroll.scrollBy(0, scroll.height * 4 / 5) }
            } while (number < MOST && onMain { scroll.scrollY } > before)
        }
    }

    private fun show(activity: ComponentActivity, place: Context, isMirrored: Boolean): ScrollView {
        val column = LinearLayout(place).apply { orientation = LinearLayout.VERTICAL }
        val gap = (16 * place.resources.displayMetrics.density).toInt()
        for (view in listOf(toastSamples(place), progressSamples(place), toggleSamples(place), WaitingSample(place), glassSamples(place), pageSamples(place, isDark = false), pageSamples(place, isDark = true), menuSamples(place), sheetSamples(place))) {
            column.addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
        }
        val scroll = ScrollView(place).apply { addView(column) }
        val ground = FrameLayout(place).apply {
            Paper.applyTo(this)
            layoutDirection = if (isMirrored) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            addView(scroll)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left + gap, bars.top, bars.right + gap, bars.bottom)
                WindowInsets.CONSUMED
            }
        }
        activity.setContentView(ground)
        return scroll
    }

    private companion object { const val MOST = 16 }
}
