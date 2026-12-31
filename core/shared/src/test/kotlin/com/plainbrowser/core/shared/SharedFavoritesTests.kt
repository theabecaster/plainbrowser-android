package com.plainbrowser.core.shared

import com.plainbrowser.core.browsercore.DiskStep
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.browsercore.diskWatch
import java.io.File
import java.io.IOException
import kotlin.time.Duration.Companion.minutes
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir

/** The widget's file, written and read by the real code (iOS: PlainSharedTests, "SharedFavoritesTests"). This process is an isolated run. */
class SharedFavoritesTests {
    private val shared = SharedFavoritesFile.of { temporary.resolve("person") }
    private val a = SharedFavorite("https://a.example", "A")
    private val b = SharedFavorite("https://b.example", "B")
    private val picture = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 1, 2, 3)

    init { shared.file.parentFile.deleteRecursively() }

    private fun damage(text: String) {
        shared.file.parentFile.mkdirs()
        shared.file.writeText(text)
    }

    @Test fun writesAndReadsInOrder() {
        assertNull(shared.read(), "no file yet")
        val favorites = listOf(b, a, SharedFavorite("https://c.example/?q=\"\\", "Ren\u00e9 \uD83E\uDD86\n"))
        shared.write(favorites)
        assertEquals(favorites, shared.read())
        shared.write(emptyList())
        assertEquals(emptyList<SharedFavorite>(), shared.read())
    }

    /** Written by `JSONEncoder`, which escapes the slashes, and by a Plain from before the icons. */
    @Test fun theFormIsTheIPhones() {
        shared.write(listOf(a.copy(icon = "x.png"), b))
        assertEquals("""[{"url":"https://a.example","title":"A","icon":"x.png"},{"url":"https://b.example","title":"B"}]""", shared.file.readText())
        damage("""[{"icon":"x.png","title":"A","url":"https:\/\/a.example"},{"title":"B","url":"https:\/\/b.example"}]""")
        assertEquals(listOf(a.copy(icon = "x.png"), b), shared.read())
    }

    @Test fun aFileThatCannotBeReadIsNoEmptyList() {
        for (text in listOf("", "{damaged", "{}", "[1]", """[{"url":"https://a.example"}]""", """[{"title":"A"}]""")) {
            damage(text)
            assertThrows<IOException>(text) { shared.read() }
        }
        assertTrue(shared.file.delete() && shared.file.mkdirs())
        assertThrows<IOException>("a folder in its place") { shared.read() }
    }

    @Test fun anUntitledFavoriteHasTheNameOfItsSite() {
        val apple = SharedFavorite.of("https://www.apple.com/iphone", "  ")
        assertEquals("apple.com", apple.title)
        assertEquals("A", apple.monogram)
        assertEquals("b.example", SharedFavorite.of("https://b.example/", null).title)
        assertEquals("A title", SharedFavorite.of("https://b.example/", " A title\n").title)
        assertEquals("mailto:a@b.example", SharedFavorite.of("mailto:a@b.example", null).title)
        fun monogram(title: String) = SharedFavorite("https://x.example", title).monogram
        assertEquals(listOf("9", "\u00c9", "E\u0301", "\u2022"), listOf("\u201c9to5Mac\u201d", "\u00e9t\u00e9", "- e\u0301t\u00e9", "\u2014 !").map(::monogram))
    }

    @Test fun anIconHasTheKeyOfItsSite() {
        assertEquals("a.example", SharedFavorite("https://WWW.A.example/x", "A").iconSite)
        assertNull(SharedFavorite("ftp://a.example/x", "A").iconSite)
    }

    @Test fun iconsGoThereAndBackWithTheList() {
        val name = shared.writeIcon(picture)
        val place = shared.icons.resolve(name)
        assertTrue(place.setLastModified(1_000_000))
        assertEquals(name, shared.writeIcon(picture), "the same picture is one file")
        assertEquals(1_000_000, place.lastModified(), "written once")
        assertEquals("ba7816bf8f01cfea414140de.png", shared.writeIcon("abc".encodeToByteArray()), "the iPhone's name")
        shared.write(listOf(a.copy(icon = name), b))
        val read = shared.read()!!
        assertArrayEquals(picture, shared.icon(read[0]))
        assertNull(shared.icon(read[1]))
        assertEquals(listOf(a.url), shared.widget().icons.keys.toList())
        assertArrayEquals(picture, shared.widget().icons[a.url])

        shared.removeIcons(setOf(name))
        assertEquals(listOf(name), shared.icons.list()!!.toList(), "the other one is gone")
        shared.removeIcons(emptySet())
        assertNull(shared.icon(read[0]))
    }

    @Test fun anIconsNameLeadsNowhereElse() {
        shared.writeIcon(picture)
        val beside = shared.file.resolveSibling("beside.png").apply { writeBytes(picture) }
        val hidden = shared.icons.resolve(".png").apply { writeBytes(picture) }
        val other = shared.icons.resolve("x.json").apply { writeBytes(picture) }
        assertTrue(shared.icons.resolve("x").mkdir() && listOf(beside, hidden, other).all(File::exists))
        for (name in listOf("../beside.png", "x/../../beside.png", ".png", "x.json")) assertNull(shared.icon(a.copy(icon = name)), name)
    }

    @Test fun theWidgetShowsTheFirstFour() {
        val name = shared.writeIcon(picture)
        shared.write((0 until 6).map { SharedFavorite("https://$it.example", "$it", name) })
        val content = shared.widget()
        assertEquals(listOf("0", "1", "2", "3"), content.favorites.map { it.title })
        assertEquals(content.favorites.map { it.url }.toSet(), content.icons.keys)
    }

    /** The widget may read between any two steps of the disk. */
    @Test fun aReadDuringTheReplacementFindsOneWholeList() {
        shared.write(listOf(a))
        val seen = ArrayList<List<SharedFavorite>?>()
        val steps = ArrayList<DiskStep>()
        diskWatch = { step, _ ->
            steps += step
            seen += shared.widget().also { assertFalse(it.readFailed, "$step") }.favorites
        }
        try { shared.write(listOf(b, a)) } finally { diskWatch = null }
        assertTrue(DiskStep.Write in steps && DiskStep.Move in steps, "$steps")
        for ((step, list) in steps.zip(seen)) assertEquals(if (steps.indexOf(step) < steps.indexOf(DiskStep.Move)) listOf(a) else listOf(b, a), list, "$step")
    }

    @Test fun aFailedReadKeepsTheLastList() {
        assertFalse(shared.widget().readFailed, "no file yet")
        assertNull(shared.widget().readAgainIn)
        shared.write(listOf(a.copy(icon = shared.writeIcon(picture)), b))
        val last = shared.widget()
        damage("{damaged")
        val kept = shared.widget(last)
        assertTrue(kept.readFailed)
        assertEquals(last.favorites, kept.favorites)
        assertArrayEquals(picture, kept.icons[a.url])
        assertEquals(15.minutes, kept.readAgainIn)
        assertEquals(kept.favorites, shared.widget(kept).favorites, "and the next one too")
        assertTrue(shared.widget().run { readFailed && favorites.isEmpty() }, "nothing was shown before")
        shared.write(emptyList())
        assertTrue(shared.widget(last).run { !readFailed && favorites.isEmpty() }, "an empty list is one")
    }

    @Test fun anIsolatedRunHasAListOfItsOwn() {
        assertEquals(TestIsolation.directory!!.resolve("widget/favorites.json"), shared.file)
        assertEquals("widget/favorites.json", SharedFavoritesFile.PATH)
        assertEquals(shared.file.resolveSibling("icons"), shared.icons)
    }

    private companion object {
        @JvmStatic @TempDir lateinit var temporary: File

        @JvmStatic @org.junit.jupiter.api.BeforeAll fun isolate() {
            TestIsolation.start(listOf(TestIsolation.IN_MEMORY), temporary, restored = false)
            TestIsolation.prepare()
        }
    }
}
