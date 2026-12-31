package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.AppIconChoice
import com.plainbrowser.core.browsercore.DiskStep
import com.plainbrowser.core.browsercore.LayoutSize
import com.plainbrowser.core.browsercore.SplashLayout
import com.plainbrowser.core.browsercore.SplashTheme
import com.plainbrowser.core.browsercore.SrgbColor
import com.plainbrowser.core.browsercore.diskWatch
import com.plainbrowser.ui.designsystem.SplashCache.Kind
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The splash's pictures between two starts. */
class SplashCacheTests {
    @get:Rule val temporary = TemporaryFolder()
    private lateinit var folder: File
    private lateinit var cache: SplashCache

    @Before fun make() {
        folder = File(temporary.root, "splash")
        cache = SplashCache(folder)
    }

    @After fun unwatch() { diskWatch = null }

    private val upright = SplashLayout(LayoutSize(411.0, 914.0), 2.625)
    private val sizes = listOf(3 to 2, 1 to 4)
    private fun pictures(first: Int) = sizes.map { (width, height) ->
        SplashCache.Picture(width, height, ByteBuffer.wrap(ByteArray(width * height * 4) { (first + it).toByte() }))
    }
    private fun name(kind: Kind = Kind.Art, theme: SplashTheme = SplashTheme.of(AppIconChoice.Dawn), layout: SplashLayout = upright) = cache.name(kind, theme, layout)
    private fun bytes(picture: SplashCache.Picture) = ByteArray(picture.pixels.remaining()).also { picture.pixels.duplicate().get(it) }.toList()
    private fun names() = folder.list().orEmpty().toSet()

    @Test fun `what was written is read back`() {
        assertNull(cache.read(name(), sizes))
        cache.write(Kind.Art, name(), pictures(7))
        val read = cache.read(name(), sizes)!!
        assertEquals(sizes, read.map { it.width to it.height })
        assertEquals(pictures(7).map(::bytes), read.map(::bytes))
        assertEquals(setOf(name()), names())
    }

    /** Each byte of the file, once with another value: no broken picture is shown, and none is met twice. */
    @Test fun `a broken file is not used and goes`() {
        cache.write(Kind.Art, name(), pictures(7))
        val file = File(folder, name())
        val whole = file.readBytes()
        for (at in whole.indices) {
            file.writeBytes(whole.copyOf().also { it[at] = (it[at] + 1).toByte() })
            assertNull("byte $at", cache.read(name(), sizes))
            assertTrue("byte $at", !file.exists())
        }
        for (length in listOf(0, 1, 23, 24, whole.size - 1)) {
            file.writeBytes(whole.copyOf(length))
            assertNull("$length bytes", cache.read(name(), sizes))
        }
        file.writeBytes(whole + 0)
        assertNull(cache.read(name(), sizes))
        file.writeBytes(whole)
        assertNull("another size", cache.read(name(), listOf(2 to 3, 1 to 4)))
    }

    /** The process ends at each step of the writing: the next start finds the old picture, the new one or none, and the write after it leaves one file. */
    @Test fun `an end while it writes leaves no half picture`() {
        class End : Error()
        for (hadOne in listOf(false, true)) for (step in listOf(DiskStep.Sync, DiskStep.Write, DiskStep.Move)) {
            if (hadOne) cache.write(Kind.Art, name(), pictures(1))
            diskWatch = { at, _ -> if (at == step) throw End() }
            try {
                cache.write(Kind.Art, name(), pictures(2))
                fail("$step did not come")
            } catch (_: End) {
            }
            diskWatch = null
            val found = cache.read(name(), sizes)?.map(::bytes)
            val wanted = if (step == DiskStep.Move) pictures(2) else if (hadOne) pictures(1) else null
            assertEquals("$step", wanted?.map(::bytes), found)
            // The one that is left belongs to another icon.
            val night = name(theme = SplashTheme.of(AppIconChoice.Night))
            cache.write(Kind.Art, night, pictures(3))
            assertEquals("$step", listOfNotNull(night, name().takeIf { wanted != null }).toSet(), names())
            names().forEach { File(folder, it).delete() }
        }
    }

    @Test fun `a full disk keeps nothing`() {
        diskWatch = { step, _ -> if (step == DiskStep.Sync) throw IOException("no space left") }
        cache.write(Kind.Art, name(), pictures(1))
        assertEquals(emptySet<String>(), names())
    }

    @Test fun `a name holds all that a picture depends on`() {
        val dawn = SplashTheme.of(AppIconChoice.Dawn)
        val other = SrgbColor(0x123456)
        val themes = listOf(
            dawn, dawn.copy(field = listOf(dawn.field[0], other)), dawn.copy(bloomNear = other), dawn.copy(bloomFar = other), dawn.copy(paper = List(3) { other }),
            dawn.copy(paperWarm = other), dawn.copy(flapShade = other), dawn.copy(highlight = 0.5), dawn.copy(curl = List(4) { other }), dawn.copy(sky = List(3) { other }),
            dawn.copy(planet = List(2) { other }), dawn.copy(rim = other), dawn.copy(sun = List(3) { other }), dawn.copy(glow = 0.5),
            dawn.copy(rim = dawn.rim.copy(a = 0.5)),
        )
        assertEquals(themes.size, themes.map { name(theme = it) }.toSet().size)
        assertEquals(Kind.entries.size, Kind.entries.map { name(it) }.toSet().size)
        val wide = SplashLayout(LayoutSize(914.0, 411.0), 2.625)
        val dense = SplashLayout(LayoutSize(411.0, 914.0), 2.626)
        for (kind in Kind.entries) {
            assertNotEquals("$kind", name(kind), name(kind, layout = dense))
            // The mark and the corner are the same in every window, the light on the field is not.
            assertEquals("$kind", kind == Kind.Art || kind == Kind.Fold, name(kind) == name(kind, layout = wide))
        }
        assertEquals("art-v${Kind.Art.recipe}-s2625-", name().dropLast(16))
        assertTrue(Regex("[0-9a-f]{16}").matches(name().takeLast(16)))
    }

    @Test fun `old recipes go and the newest stay`() {
        folder.mkdirs()
        fun old(name: String, age: Long) = File(folder, name).apply { writeText("x"); setLastModified(1_000_000_000_000 - age * 1000) }
        old("grain-v0-s2625-0000000000000000", 0)
        old("imprint-v0-s2625-0000000000000000", 0)
        val kept = (1..5).map { old("grain-v${Kind.Grain.recipe}-s2625-000000000000000$it", it.toLong()).name }
        val written = name(Kind.Grain)
        cache.write(Kind.Grain, written, pictures(1))
        assertEquals(setOf(written, "imprint-v0-s2625-0000000000000000") + kept.take(3), names())
    }
}
