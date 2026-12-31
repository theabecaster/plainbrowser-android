package com.plainbrowser.spike.feel

import android.app.Activity
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibrationEffect.Composition
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

internal val PRIMITIVES = mapOf("CLICK" to Composition.PRIMITIVE_CLICK, "THUD" to Composition.PRIMITIVE_THUD, "TICK" to Composition.PRIMITIVE_TICK, "LOW_TICK" to Composition.PRIMITIVE_LOW_TICK)
private val EFFECTS = mapOf("TICK" to VibrationEffect.EFFECT_TICK, "CLICK" to VibrationEffect.EFFECT_CLICK, "HEAVY_CLICK" to VibrationEffect.EFFECT_HEAVY_CLICK, "DOUBLE_CLICK" to VibrationEffect.EFFECT_DOUBLE_CLICK)
private val TOUCH = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)

fun Activity.motor(): Vibrator = getSystemService(VibratorManager::class.java).defaultVibrator

/** [taps]: primitive, strength, milliseconds after the start of the one before. By start offsets (API 36), or by pauses worked out from the motor's own lengths. */
fun composition(motor: Vibrator, taps: List<Triple<String, Float, Int>>, byOffset: Boolean): VibrationEffect {
    val made = VibrationEffect.startComposition()
    var before = 0
    for ((name, strength, after) in taps) {
        val primitive = PRIMITIVES.getValue(name)
        if (byOffset && Build.VERSION.SDK_INT >= 36) made.addPrimitive(primitive, strength, after, Composition.DELAY_TYPE_RELATIVE_START_OFFSET)
        else made.addPrimitive(primitive, strength, maxOf(0, after - before))
        before = motor.getPrimitiveDurations(primitive)[0]
    }
    return made.compose()
}

/** SP-9: plays what the job says, one after the other, and writes down what the phone's own accelerometer felt. */
class MotorActivity : Activity(), SensorEventListener {
    private val thread = HandlerThread("motor").apply { start() }
    private val hand = Handler(thread.looper)
    private val times = ArrayList<Long>()
    private val felt = ArrayList<FloatArray>()
    private lateinit var record: Record

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(TextView(this).apply { text = "The motor is being measured."; gravity = Gravity.CENTER; setTextColor(Color.WHITE); setBackgroundColor(Color.BLACK) })
        record = Record(this, "motor.jsonl")
        val job = JSONArray(filesDir.resolve("job.json").readText())
        val motor = motor()
        report(motor)
        val sensors = getSystemService(SensorManager::class.java)
        sensors.registerListener(this, sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER), SensorManager.SENSOR_DELAY_FASTEST, hand)
        // The first second: the window has come up and the sensor runs.
        hand.postDelayed({ next(motor, job, 0) }, 1500)
    }

    private fun report(motor: Vibrator) {
        record.say("motor", "there" to motor.hasVibrator(), "strengths" to motor.hasAmplitudeControl(), "primitives" to JSONObject(PRIMITIVES.mapValues { motor.arePrimitivesSupported(it.value)[0] }),
            "lengths" to JSONObject(PRIMITIVES.mapValues { motor.getPrimitiveDurations(it.value)[0] }), "effects" to JSONObject(EFFECTS.mapValues { motor.areEffectsSupported(it.value)[0] }),
            "resonance" to motor.resonantFrequency.toString(), "q" to motor.qFactor.toString(), "envelopes" to (Build.VERSION.SDK_INT >= 36 && motor.areEnvelopeEffectsSupported()), "sdk" to Build.VERSION.SDK_INT)
    }

    /** Each case: [asks], each at its own time after the case's start; [ms] is how long the sensor's words are kept. */
    private fun next(motor: Vibrator, job: JSONArray, n: Int) {
        if (n == job.length()) {
            getSystemService(SensorManager::class.java).unregisterListener(this)
            record.say("over")
            return
        }
        val case = job.getJSONObject(n)
        val asks = case.getJSONArray("asks")
        times.clear(); felt.clear()
        val calls = JSONArray()
        // 150 ms of rest are part of the record.
        for (i in 0 until asks.length()) {
            val ask = asks.getJSONObject(i)
            val effect = if (ask.has("cancel") || ask.has("constant")) null else effect(motor, ask)
            hand.postDelayed({
                val from = SystemClock.elapsedRealtimeNanos()
                if (ask.has("cancel")) motor.cancel()
                else if (effect == null) runOnUiThread { window.decorView.performHapticFeedback(ask.getInt("constant")) }
                else motor.vibrate(effect, TOUCH)
                calls.put(JSONObject().put("ns", from).put("took", SystemClock.elapsedRealtimeNanos() - from))
            }, 150L + ask.optLong("at"))
        }
        hand.postDelayed({
            motor.cancel()
            val samples = JSONArray()
            for (i in times.indices) samples.put(JSONArray().put(times[i]).put(felt[i][0].toDouble()).put(felt[i][1].toDouble()).put(felt[i][2].toDouble()))
            record.say("case", "name" to case.getString("name"), "calls" to calls, "samples" to samples)
            hand.postDelayed({ next(motor, job, n + 1) }, 250)
        }, 150L + case.getLong("ms"))
    }

    private fun effect(motor: Vibrator, ask: JSONObject): VibrationEffect {
        if (ask.has("shot")) return VibrationEffect.createOneShot(ask.getLong("shot"), 255)
        if (ask.has("effect")) return VibrationEffect.createPredefined(EFFECTS.getValue(ask.getString("effect")))
        val taps = ask.getJSONArray("taps")
        return composition(motor, (0 until taps.length()).map { i -> taps.getJSONArray(i).let { Triple(it.getString(0), it.getDouble(1).toFloat(), it.getInt(2)) } }, ask.optBoolean("offsets", true))
    }

    override fun onSensorChanged(event: SensorEvent) { times += event.timestamp; felt += event.values.copyOf() }
    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
}
