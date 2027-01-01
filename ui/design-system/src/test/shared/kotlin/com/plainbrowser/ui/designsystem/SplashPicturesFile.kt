package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.AppIconChoice
import com.plainbrowser.core.browsercore.JsonText
import com.plainbrowser.core.browsercore.LayoutSize
import com.plainbrowser.core.browsercore.SplashLayout
import com.plainbrowser.core.browsercore.SplashTheme
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.math.abs

/** `parity/held/vectors/browser/splash-pictures.json`, given as text: samples of what the pinned iPhone paints. For the JVM and for a phone. */
@Suppress("UNCHECKED_CAST")
internal class SplashPicturesFile(text: String) {
    class Set(val icon: AppIconChoice, val layout: SplashLayout, private val pictures: Map<String, Map<String, Any?>>) {
        val theme = SplashTheme.of(icon)

        /**
         * What is wrong: a sample that is more than [most] steps of 8 bits off, or a mean of the whole picture that is more than [mean] off. Of an outline's
         * pixels two canvases cover shares that differ a little: [edges] of the samples may be [edgeMost] off.
         */
        fun faults(name: String, ours: SplashPixels, most: Int, mean: Double, edges: Int = 0, edgeMost: Int = most): List<String> {
            val theirs = pictures.getValue(name)
            val what = "$icon ${layout.scale} $name"
            val size = "${theirs["width"]} x ${theirs["height"]}"
            if (size != "${ours.width} x ${ours.height}") return listOf("$what is ${ours.width} x ${ours.height}, not $size")
            val step = theirs["step"].toString().toInt()
            val rows = theirs["rows"] as List<String>
            val far = mutableListOf<Pair<Int, String>>()
            for ((j, row) in rows.withIndex()) for (i in 0 until row.length / 8) {
                val x = step / 2 + i * step
                val y = step / 2 + j * step
                val pixel = ours.rgba[y * ours.width + x]
                val wanted = List(4) { row.substring(i * 8 + it * 2, i * 8 + it * 2 + 2).toInt(16) }
                val got = List(4) { pixel ushr it * 8 and 255 }
                val off = wanted.zip(got).maxOf { (a, b) -> abs(a - b) }
                if (off > most) far += off to "($x, $y) $wanted is $got"
            }
            val sums = LongArray(4)
            for (pixel in ours.rgba) for (part in 0..3) sums[part] += (pixel ushr part * 8 and 255).toLong()
            val means = sums.map { it.toDouble() / ours.rgba.size }
            val wanted = (theirs["means"] as List<String>).map(String::toDouble)
            val off = means.zip(wanted).maxOf { (a, b) -> abs(a - b) }
            if (far.size <= edges && far.all { it.first <= edgeMost } && off <= mean) return emptyList()
            val worst = far.sortedByDescending { it.first }.take(3)
            return listOf("$what: ${far.size} of ${rows.sumOf { it.length / 8 }} samples are off by more than $most, $worst; the means are $means, not $wanted")
        }
    }

    val sets: List<Set> = ((JsonText(text).read() as Map<String, Any?>)["sets"] as List<Map<String, Any?>>).map { set ->
        val (width, height) = (set["size"] as List<String>).map(String::toDouble)
        Set(
            AppIconChoice.valueOf(set["icon"] as String), SplashLayout(LayoutSize(width, height), (set["scale"] as String).toDouble()),
            (set["pictures"] as List<Map<String, Any?>>).associateBy { it["name"] as String }
        )
    }
}

/** The first digits of the hash of every pixel, to see that a picture comes out otherwise. */
internal fun hash(pictures: List<SplashPixels>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    for (picture in pictures) digest.update(ByteBuffer.allocate(picture.rgba.size * 4).apply { asIntBuffer().put(picture.rgba) }.array())
    return digest.digest().toHexString().take(16)
}
