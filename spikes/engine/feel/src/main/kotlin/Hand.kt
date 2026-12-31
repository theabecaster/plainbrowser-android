package com.plainbrowser.spike.feel

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.view.HapticFeedbackConstants as Constants
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

private val TOUCH = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
private const val TICK = VibrationEffect.EFFECT_TICK
private const val CLICK = VibrationEffect.EFFECT_CLICK
private const val HEAVY = VibrationEffect.EFFECT_HEAVY_CLICK
private const val DOUBLE = VibrationEffect.EFFECT_DOUBLE_CLICK

/** Something that happens [at] ms after the button: on a motor with fine movements as [taps] (movement, strength, ms after the last one began); else as [ready], one of Android's own effects; or as [constant], the phone maker's. */
private class Moment(val at: Long, val taps: List<Triple<String, Float, Int>>, val ready: Int?, val constant: Int?)
private fun one(movement: String, strength: Float, ready: Int?, constant: Int?, at: Long = 0) = Moment(at, listOf(Triple(movement, strength, 0)), ready, constant)

private val SELECTION = one("TICK", .45f, TICK, Constants.SEGMENT_TICK)
private val THRESHOLD = one("CLICK", .85f, HEAVY, Constants.GESTURE_THRESHOLD_ACTIVATE)
private fun after(moment: Moment, at: Long, constant: Int? = moment.constant) = Moment(at, moment.taps, moment.ready, constant)

/** The splash's press at the pin (`SplashPress.grains`), and its fallback of plan 03, 2.9.15. */
private val GRAINS = listOf(0 to .17f, 43 to .22f, 71 to .15f, 112 to .27f, 137 to .20f, 168 to .31f, 186 to .24f, 214 to .35f, 231 to .28f, 255 to .39f, 268 to .33f, 288 to .42f, 300 to .45f)
    .map { (at, strength) -> at to .55f + .25f * (strength - .15f) / .30f }      // `felt`: on the crackle's own scale

private fun after(grains: List<Pair<Int, Float>>, movement: String) = grains.mapIndexed { i, (at, strength) -> Triple(movement, strength, if (i == 0) 0 else at - grains[i - 1].first) }

/** What Plain plays (`MotorPlay.kt`, docs/plan/03, 2.9.15) in the first two columns; the third is what the plan had for phones without fine movements. */
private val ROWS = listOf(
    "Selection" to listOf(SELECTION),
    "Tap" to listOf(one("CLICK", .55f, CLICK, Constants.VIRTUAL_KEY)),
    "Over a threshold, then back" to listOf(THRESHOLD, after(SELECTION, 700, Constants.GESTURE_THRESHOLD_DEACTIVATE)),
    "Drop" to listOf(one("TICK", 1f, TICK, Constants.SEGMENT_TICK)),
    "Close" to listOf(one("LOW_TICK", 1f, CLICK, Constants.CONTEXT_CLICK)),
    "Nothing there" to listOf(one("LOW_TICK", .5f, TICK, Constants.CLOCK_TICK)),
    "Nothing there, other movement" to listOf(one("TICK", .5f, null, null)),
    "Success" to listOf(Moment(0, listOf(Triple("CLICK", .6f, 0), Triple("CLICK", 1f, 90)), DOUBLE, Constants.CONFIRM)),
    "Failed" to listOf(Moment(0, listOf(Triple("CLICK", 1f, 0), Triple("TICK", .6f, 110)), DOUBLE, Constants.REJECT)),
    "Into private" to listOf(one("LOW_TICK", .35f, TICK, Constants.SEGMENT_TICK), one("CLICK", .6f, CLICK, Constants.GESTURE_THRESHOLD_ACTIVATE, 400)),
    "Out of private" to listOf(one("CLICK", .6f, CLICK, Constants.GESTURE_THRESHOLD_ACTIVATE), one("LOW_TICK", .35f, TICK, Constants.SEGMENT_TICK, 400)),
    "Into frameless, then back" to listOf(one("CLICK", .85f, HEAVY, Constants.GESTURE_THRESHOLD_ACTIVATE), one("TICK", .9f, null, null, 300), one("CLICK", 1f, CLICK, Constants.GESTURE_THRESHOLD_DEACTIVATE, 1200)),
    "A notice sticks" to listOf(one("LOW_TICK", .8f, TICK, Constants.CLOCK_TICK), one("TICK", .45f, null, null, 200)),
    "Splash crackle, 13 grains" to listOf(Moment(0, after(GRAINS, "TICK"), null, null)),
    "Splash crackle, 5 grains" to listOf(Moment(0, after(listOf(0, 2, 4, 7, 11).map { GRAINS[it] }, "TICK"), null, null)),
    "Splash crackle, softer grains" to listOf(Moment(0, after(GRAINS, "LOW_TICK"), null, null)),
    "Splash burst, and the mark lies down" to listOf(Moment(0, listOf(Triple("CLICK", 1f, 0), Triple("LOW_TICK", .65f, 300)), HEAVY, null)),
)

/** What only a hand can say: every moment of Plain with its ways side by side. A way that this phone or this moment has not is grey. */
class HandActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val motor = motor()
        val isRich = motor.hasAmplitudeControl() && motor.areAllPrimitivesSupported(*listOf("CLICK", "TICK", "LOW_TICK").map(PRIMITIVES::getValue).toIntArray())
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(36, 24, 36, 48) }
        fun say(text: String, size: Float) = list.addView(TextView(this).apply { this.text = text; textSize = size; setPadding(0, 28, 0, 4) })
        say("1  fine movements${if (isRich) "" else " (not on this phone)"}\n2  Android's effects\n3  the maker's own", 16f)
        for ((name, moments) in ROWS) {
            say(name, 18f)
            val row = LinearLayout(this)
            fun way(n: Int, has: Boolean, play: (Moment, View) -> Unit) = row.addView(Button(this).apply {
                text = "$n"
                isEnabled = has
                contentDescription = "$name, $n"
                setOnClickListener { for (moment in moments) postDelayed({ play(moment, this) }, moment.at) }
                // The button's own sound and buzz would be felt as well.
                isSoundEffectsEnabled = false
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            way(1, isRich) { moment, _ -> motor.vibrate(composition(motor, moment.taps, Build.VERSION.SDK_INT >= 36), TOUCH) }
            way(2, moments.any { it.ready != null }) { moment, _ -> moment.ready?.let { motor.vibrate(VibrationEffect.createPredefined(it), TOUCH) } }
            way(3, moments.any { it.constant != null }) { moment, view -> moment.constant?.let(view::performHapticFeedback) }
            list.addView(row)
        }
        setContentView(ScrollView(this).apply {
            addView(list)
            setOnApplyWindowInsetsListener { view, insets -> insets.also { val bars = it.getInsets(WindowInsets.Type.systemBars()); view.setPadding(0, bars.top, 0, bars.bottom) } }
        })
    }
}
