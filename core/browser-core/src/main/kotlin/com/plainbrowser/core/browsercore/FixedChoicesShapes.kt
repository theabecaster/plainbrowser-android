package com.plainbrowser.core.browsercore

import kotlin.time.Duration

// Values of a few parts, which are tuples in the iPhone's FixedChoices. The parts have its names.

/** One value for light mode and one for dark. */
data class LightDark(val light: Double, val dark: Double)

/** The same with Coal, the ground of a private tab. */
data class LightDarkCoal(val light: Double, val dark: Double, val coal: Double)

/** Where a value starts and where it ends. */
data class FromTo(val from: Double, val to: Double)

/** The speed a motion starts with and the one it ends with, in whole ways a second. */
data class StartEnd(val starts: Double, val ends: Double)

/** One value for the main wave and one for the second. */
data class MainSecond(val main: Double, val second: Double)

/** A swing: how long once there and back takes, and how fast it settles. */
data class PeriodSettles(val period: Duration, val settles: Duration)

/** Light on a surface, in shares of full. */
data class RimShadeHighlight(val rim: Double, val shade: Double, val highlight: Double)

/** A value at its lowest, and how much its cause adds at most. */
data class BaseSpan(val base: Double, val span: Double)

/** The first of a row, and what each next one adds. */
data class FirstStep(val first: Double, val step: Double)

/** A tick on the way up at [on], and one on the way down at [off]. */
data class OnOff(val on: Double, val off: Double)

/** One touch: how strong and how crisp, 0 to 1. */
data class Haptic(val intensity: Double, val sharpness: Double)

/** A touch with a short tail under it, of [body] seconds. */
data class HapticBurst(val intensity: Double, val sharpness: Double, val body: Double)

/** The last touch of the haptic music; [duration] and [decay] are seconds. */
data class HapticEnding(val duration: Double, val intensity: Double, val sharpness: Double, val decay: Double)

/** How crisp a note feels by its pitch: [low] at the MIDI note [lowPitch], [high] an [octave] of notes above it. */
data class PitchSharpness(val low: Double, val high: Double, val lowPitch: Int, val octave: Int)

/** Frames a second, at least and at most. */
data class RateRange(val minimum: Int, val maximum: Int)

/** One size of a sent video: its long side in pixels, and the bits a second it is worth. */
data class VideoStep(val longSide: Int, val least: Int, val most: Int)

/** A count in a narrow window and in a wide one. */
data class NarrowWide(val narrow: Int, val wide: Int)

/** The lowest and the highest height a card has, as a share of its width. */
data class AspectRange(val min: Double, val max: Double)

/** A popover's arrow: its size, then how round its shoulders and its tip are. */
data class PopoverArrow(val height: Double, val base: Double, val shoulder: Double, val tip: Double)

/** The room above the first row and under the last, and the least between rows. */
data class SheetSpacing(val top: Double, val bottom: Double, val minimumRows: Double)

/** How the progress bar moves on its own; [interval] and [quiet] are seconds, [ceiling] and [step] shares. */
data class ProgressCreep(val interval: Double, val quiet: Double, val ceiling: Double, val step: Double)

/** The ramp at a bar's edge: how wide, and how much of the page shows in it. */
data class Seam(val width: Double, val bleed: Double)

/** An address in the store's app, and one for the web when no app takes the first. */
data class StoreLinks(val first: String, val fallback: String)
