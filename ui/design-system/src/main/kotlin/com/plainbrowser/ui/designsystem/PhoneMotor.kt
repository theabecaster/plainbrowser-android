package com.plainbrowser.ui.designsystem

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibrationEffect.Composition
import android.os.Vibrator
import android.os.VibratorManager
import com.plainbrowser.core.signposts.HardwareProbe
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

private val Primitive.number get() = when (this) {
    Primitive.Tick -> Composition.PRIMITIVE_TICK
    Primitive.LowTick -> Composition.PRIMITIVE_LOW_TICK
    Primitive.Click -> Composition.PRIMITIVE_CLICK
}

private val Preset.number get() = when (this) {
    Preset.Tick -> VibrationEffect.EFFECT_TICK
    Preset.Click -> VibrationEffect.EFFECT_CLICK
    Preset.HeavyClick -> VibrationEffect.EFFECT_HEAVY_CLICK
    Preset.DoubleClick -> VibrationEffect.EFFECT_DOUBLE_CLICK
}

/** One thread for all of a process's calls to its motor, so an end always comes after what it ends. */
internal object VibrationThread : Later {
    private val calls by lazy {
        ScheduledThreadPoolExecutor(1) { work ->
            thread(start = false, isDaemon = true, name = "plain.haptics") {
                Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
                work.run()
            }
        }
    }

    override fun after(time: Duration, run: () -> Unit): () -> Unit {
        val item = calls.schedule(run, time.inWholeNanoseconds, TimeUnit.NANOSECONDS)
        return { item.cancel(false) }
    }
}

/** The phone's own motor. */
@SuppressLint("WrongConstant") // Lint does not follow the constants through `Primitive.number`.
internal class PhoneMotor(context: Context) : Motor {
    private val motor by lazy(LazyThreadSafetyMode.NONE) { context.getSystemService(VibratorManager::class.java).defaultVibrator }
    override val traits by lazy(LazyThreadSafetyMode.NONE) { if (motor.hasVibrator()) motor.ask().also { HardwareProbe.hapticEngineStarted() } else null }

    override fun begin(play: MotorPlay) {
        // For the answer to a touch: Android leaves it out when the person turned that off.
        motor.vibrate(play.effect(), TOUCH)
        HardwareProbe.hapticFired()
    }

    override fun end() = motor.cancel()

    private fun Vibrator.ask(): MotorTraits {
        val all = Primitive.entries.map { it.number }.toIntArray()
        val hasPrimitives = hasAmplitudeControl() && areAllPrimitivesSupported(*all)
        return MotorTraits(
            if (hasPrimitives) Primitive.entries.zip(getPrimitiveDurations(*all).map { it.milliseconds }).toMap() else null,
            areEffectsSupported(VibrationEffect.EFFECT_CLICK, VibrationEffect.EFFECT_TICK).any { it != Vibrator.VIBRATION_EFFECT_SUPPORT_NO },
        )
    }

    private fun MotorPlay.effect(): VibrationEffect = when (this) {
        is MotorPlay.Ready -> VibrationEffect.createPredefined(preset.number)
        is MotorPlay.Taps -> {
            val made = VibrationEffect.startComposition()
            val hasStarts = Build.VERSION.SDK_INT >= 36
            for ((tap, wait) in taps.zip(if (hasStarts) steps else pauses(traits!!.lengths!!))) {
                val ms = wait.inWholeMilliseconds.toInt()
                if (hasStarts) made.addPrimitive(tap.primitive.number, tap.strength.toFloat(), ms, Composition.DELAY_TYPE_RELATIVE_START_OFFSET)
                else made.addPrimitive(tap.primitive.number, tap.strength.toFloat(), ms)
            }
            made.compose()
        }
    }

    private companion object { val TOUCH = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH) }
}
