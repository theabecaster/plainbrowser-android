package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.SplashLayout
import com.plainbrowser.core.browsercore.SplashTheme
import com.plainbrowser.core.browsercore.SrgbColor
import com.plainbrowser.core.browsercore.names
import com.plainbrowser.core.browsercore.replaceBytes
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.security.MessageDigest
import kotlin.math.floor

/**
 * The splash's pictures between two starts (iOS `SplashDiskCache`), in a folder that the system may empty. A file is whole or not there: it is written
 * beside its name and moved. One that is broken all the same, or from another recipe, is not used. Never on the main thread.
 */
internal class SplashCache(private val folder: File) {
    /** [recipe]: raised whenever a picture of the kind comes out otherwise, so that nobody sees the old one after an update. */
    enum class Kind(val recipe: Int, private val most: Int) {
        /** Field, mark and view. */
        Art(1, 8),
        /** The mark without its fold, the fold's shadow, the corner's two sides. */
        Fold(1, 8),
        Grain(1, 4),
        /** Shade and sheen. */
        Imprint(1, 4);

        internal val prefix get() = name.lowercase() + "-"
        /** Files that stay: the icons and the windows somebody goes back to. */
        internal val limit get() = most
    }

    /** One picture's pixels, as a bitmap holds them. */
    class Picture(val width: Int, val height: Int, val pixels: ByteBuffer)

    /** Holds everything that a picture depends on. [Kind.Grain] and [Kind.Imprint] take their colours from the field under the mark, so from the window's size too. */
    fun name(kind: Kind, theme: SplashTheme, layout: SplashLayout): String {
        val hash = Fnv()
        hash.mix(layout.scale)
        if (kind == Kind.Grain || kind == Kind.Imprint) listOf(layout.size.width, layout.size.height).forEach(hash::mix)
        for (colors in with(theme) { listOf(field, listOf(bloomNear, bloomFar), paper, listOf(paperWarm, flapShade), curl, sky, planet, listOf(rim), sun) }) hash.mix(colors)
        hash.mix(theme.highlight)
        hash.mix(theme.glow)
        return "${kind.prefix}v${kind.recipe}-s${floor(layout.scale * 1000 + 0.5).toInt()}-${hash.text}"
    }

    /** Null: not there, or not whole or not of these [sizes]; such a file is deleted. */
    fun read(name: String, sizes: List<Pair<Int, Int>>): List<Picture>? {
        val file = File(folder, name)
        val bytes = try {
            file.readBytes()
        } catch (_: IOException) {
            return null
        }
        return decoded(bytes, sizes) ?: null.also { file.delete() }
    }

    fun has(name: String): Boolean = File(folder, name).exists()

    /** Keeps [pictures] for the next start and clears away what no start will read. A disk that is full keeps nothing. */
    fun write(kind: Kind, name: String, pictures: List<Picture>) {
        try {
            File(folder, name).replaceBytes(encoded(pictures))
        } catch (_: IOException) {
            // The next start draws them. What was written of them goes with the rest.
        } catch (_: OutOfMemoryError) {
        }
        clear(kind, name)
    }

    private fun clear(kind: Kind, written: String) {
        val names = try {
            folder.names().filter { it.startsWith(kind.prefix) && it != written }
        } catch (_: IOException) {
            return
        }
        // What a process left that ended while it wrote, and other recipes.
        val (current, old) = names.partition { it.startsWith("${kind.prefix}v${kind.recipe}-") && !it.endsWith(".new") }
        val surplus = current.sortedByDescending { File(folder, it).lastModified() }.drop(kind.limit - 1)
        for (name in old + surplus) File(folder, name).delete()
    }

    private fun encoded(pictures: List<Picture>): ByteArray {
        val total = header + pictures.sumOf { 8 + it.width * it.height * 4 }
        val out = ByteBuffer.allocate(total).order(LITTLE_ENDIAN).putInt(magic).putInt(format).putInt(pictures.size).putInt(total).putLong(0)
        for (picture in pictures) out.putInt(picture.width).putInt(picture.height).put(picture.pixels.duplicate())
        return out.putLong(header - 8, checksum(out.array())).array()
    }

    private fun decoded(bytes: ByteArray, sizes: List<Pair<Int, Int>>): List<Picture>? {
        if (bytes.size != header + sizes.sumOf { (width, height) -> 8 + width * height * 4 }) return null
        val read = ByteBuffer.wrap(bytes).order(LITTLE_ENDIAN)
        if (read.getInt() != magic || read.getInt() != format || read.getInt() != sizes.size || read.getInt() != bytes.size) return null
        if (read.getLong() != checksum(bytes)) return null
        return sizes.map { (width, height) ->
            if (read.getInt() != width || read.getInt() != height) return null
            val pixels = read.slice(read.position(), width * height * 4)
            read.position(read.position() + width * height * 4)
            Picture(width, height, pixels)
        }
    }

    /** Of everything after the header. */
    private fun checksum(bytes: ByteArray): Long {
        val digest = MessageDigest.getInstance("SHA-256").apply { update(bytes, header, bytes.size - header) }.digest()
        return ByteBuffer.wrap(digest).getLong()
    }

    /** FNV-1a with 64 bits: the same on every start, unlike `hashCode` of an enum. */
    private class Fnv {
        private var state = -0x340D_631B_7BDD_DCDBL

        fun mix(value: Double) {
            val bits = value.toRawBits()
            for (shift in 0 until 64 step 8) state = (state xor (bits ushr shift and 0xFF)) * 0x100_0000_01B3
        }

        fun mix(colors: List<SrgbColor>) {
            mix(colors.size.toDouble())
            for (color in colors) listOf(color.r, color.g, color.b, color.a).forEach(::mix)
        }

        val text get() = "%016x".format(state)
    }

    private companion object {
        const val magic = 0x4253_4C50
        const val format = 1
        const val header = 24
    }
}
