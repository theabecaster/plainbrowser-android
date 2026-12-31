package com.plainbrowser.core.browsercore

import kotlin.math.min

/**
 * How a video is made small enough to send: the size and the bitrate its length leaves room for (2026-12-23). An encoder that picks
 * its own bitrate does not keep to a file limit (measured on the iPhone: 8 minutes asked to stay under 99 MB came out at 111), so a
 * long video's is chosen here, once, and the export runs once.
 *
 * @property longSide the picture's long side, in pixels
 * @property bitrate bits a second for the picture; the sound has `FixedChoices.messagesVideoSoundBitrate`
 */
data class VideoFit(val longSide: Int, val bitrate: Int) {
    companion object {
        /** Bits a second a picture may use so that [seconds] of it, with sound, stay in the limit. */
        internal fun room(seconds: Double): Double {
            if (!(seconds > 0)) return Double.POSITIVE_INFINITY
            val bits = FixedChoices.messagesVideoMaxBytes.toDouble() * 8 * FixedChoices.messagesVideoFill
            return bits / seconds - FixedChoices.messagesVideoSoundBitrate
        }

        /** The largest picture that still looks right at the bitrate the length leaves, null when none does. */
        fun plan(seconds: Double): VideoFit? {
            val room = room(seconds)
            val step = FixedChoices.messagesVideoSteps.firstOrNull { room >= it.least } ?: return null
            return VideoFit(longSide = step.longSide, bitrate = min(room, step.most.toDouble()).toInt())
        }

        /** Whether a picked video can be sent at all. One that is small enough already always can. */
        fun canSend(seconds: Double?, bytes: Long): Boolean {
            if (bytes <= FixedChoices.messagesVideoMaxBytes - FixedChoices.messagesSealingRoom) return true
            if (seconds == null || !(seconds > 0)) return true
            return plan(seconds) != null
        }
    }
}

/**
 * The sizes a long video is made in, largest first: `least` is where that size starts to show blocks in motion, so a smaller picture looks
 * better from there down; `most` is what more bits no longer improve. The last `least` is also the end: about 14 minutes. Past it a video
 * would arrive as a smear, and is refused where it is picked.
 */
val FixedChoices.messagesVideoSteps get() = messagesVideoStepsValue
private val messagesVideoStepsValue = listOf(
    VideoStep(longSide = 1280, least = 2_400_000, most = 8_000_000), VideoStep(longSide = 960, least = 1_400_000, most = 5_000_000),
    VideoStep(longSide = 640, least = 850_000, most = 2_500_000),
)
/** A video's sound: speech and phone recordings lose nothing at 96 kbit/s AAC. */
val FixedChoices.messagesVideoSoundBitrate get() = 96_000
/** How much of the limit a chosen bitrate aims for: encoders run a few percent over. */
val FixedChoices.messagesVideoFill get() = 0.92
/**
 * What encrypting adds to the largest file that fits: 16 bytes for each of its 1,600 chunks (`AttachmentCipher.sealedLength`; a test holds
 * the two together).
 */
val FixedChoices.messagesSealingRoom get() = 25_600L
