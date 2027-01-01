package com.plainbrowser.engine.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** `BlankThumbnailTests` of the iPhone, and the edges of the parts. */
class BlankPictureTests {
    private fun isBlank(width: Int, height: Int, isNearly: Boolean = false, pixel: (x: Int, y: Int) -> Int) =
        BlankPicture.isBlank(width, height, isNearly) { y, into -> for (x in 0 until width) into[x] = pixel(x, y) or (0xFF shl 24) }

    @Test fun oneColourIsBlank() {
        for (colour in listOf(0x000000, 0xFFFFFF, 0x1C1C1E, 0xFF0000)) for ((w, h) in listOf(1 to 1, 31 to 33, 32 to 32, 780 to 1500)) assertEquals(true, isBlank(w, h) { _, _ -> colour }, "$colour, $w x $h")
    }

    /** Six in 255 are the noise of a picture that was made small, in each channel and to both sides. */
    @Test fun aLittleNoiseIsBlankToo() {
        for (shift in listOf(0, 8, 16)) for ((by, blank) in listOf(6 to true, 7 to false, -6 to true, -7 to false))
            assertEquals(blank, isBlank(64, 64) { x, y -> 0x808080 + if (x < 2 && y >= 62) by shl shift else 0 }, "$by at $shift")
    }

    /** What stands in any one part shows, also in the last one and where the parts are of two sizes. */
    @Test fun anythingInOnePartIsAPage() {
        for ((w, h) in listOf(64 to 64, 70 to 45, 20 to 10)) for ((x0, y0) in listOf(0 to 0, w - 1 to 0, 0 to h - 1, w - 1 to h - 1, w / 2 to h / 2))
            assertEquals(false, isBlank(w, h) { x, y -> if (x == x0 && y == y0) 0 else 0xFFFFFF }, "$w x $h at $x0, $y0")
    }

    /** Of a page that draws itself without its map: 51 of its 1,024 parts may be something else, wherever they are. */
    @Test fun nearlyOneColourHasLittleElse() {
        fun parts(count: Int, fromTheEnd: Boolean) = { x: Int, y: Int -> if ((if (fromTheEnd) 1023 - y * 32 - x else y * 32 + x) < count) 0 else 0xFFFFFF }
        for (fromTheEnd in listOf(false, true)) for ((count, blank) in listOf(0 to true, 51 to true, 52 to false, 400 to false)) {
            assertEquals(blank, isBlank(32, 32, isNearly = true, parts(count, fromTheEnd)), "$count, from the end: $fromTheEnd")
            assertEquals(count == 0, isBlank(32, 32, pixel = parts(count, fromTheEnd)), "a copy with $count")
        }
    }

    /** Pixels of a wide part are not weighed as those of a narrow one: one colour stays one. */
    @Test fun linesOfTextAreAPage() = assertEquals(false, isBlank(780, 1500) { x, y -> if (y in 700..712 && x in 60..500 && x % 9 < 4) 0x111111 else 0xFFFFFF })
}
