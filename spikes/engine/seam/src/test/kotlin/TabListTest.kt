package com.plainbrowser.spike.engine

import com.plainbrowser.spike.engine.TabList.Entry
import com.plainbrowser.spike.engine.TabList.Kind
import com.plainbrowser.spike.engine.TabList.Step
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The merged list of docs/plan/02, 2.7. Step 7.6 takes these tests over, not the code they are for. */
class TabListTest {
    private fun page(n: Int) = Entry("http://a/$n", "Page $n", Kind.PAGE)
    private val form = Entry("http://a/3", "Form", Kind.FORM)

    /** Five pages that were walked through, the third a form result; the engine has them all. */
    private fun five() = TabList().apply { engineHas(listOf(page(1), page(2), form, page(4), page(5)), 4) }
    private fun relaunched(list: TabList) = TabList.read(list.write())

    /** The current page is loaded by its address, and the engine is left with it alone. */
    private fun TabList.opened() {
        assertTrue(landed())
        engineHas(listOf(entries[current]), 0)
    }

    @Test fun `the engine's list is the tab's as long as nothing was lost`() {
        val list = five()
        assertEquals(5, list.entries.size)
        assertEquals(Step.Engine(-2), list.step(-2))
        list.engineHas(listOf(page(1), page(2), form, page(4), page(5)), 2)
        assertEquals(2, list.current)
        assertEquals(5, list.entries.size)
    }

    @Test fun `a new page drops what came after`() {
        val list = five()
        list.engineHas(listOf(page(1), page(2), form, page(4), page(5)), 1)
        list.engineHas(listOf(page(1), page(2), page(9)), 2)
        assertEquals(listOf(page(1), page(2), page(9)), list.entries)
    }

    @Test fun `a page that replaces its entry drops nothing before it`() {
        val list = five()
        list.engineHas(listOf(page(1), page(2), form, page(4), page(6)), 4)
        assertEquals(listOf(page(1), page(2), form, page(4), page(6)), list.entries)
    }

    @Test fun `after a relaunch the list is whole and the current page is loaded`() {
        val list = relaunched(five())
        assertEquals(five().entries, list.entries)
        assertEquals(4, list.current)
        assertEquals(Step.Load("http://a/5"), list.step(0))
        list.opened()
        assertEquals(five().entries, list.entries)
        assertEquals(4, list.current)
    }

    @Test fun `back twice from the fifth reaches the form, and it is never loaded`() {
        val list = relaunched(five()).apply { opened() }
        assertEquals(Step.Load("http://a/4"), list.step(-1))
        list.opened()
        assertEquals(Step.Form, list.step(-1))
        assertEquals(2, list.current)
        assertTrue(list.canGoBack && list.canGoForward)
        assertEquals(Step.Load("http://a/2"), list.step(-1))
        list.opened()
        for (n in listOf(Step.Form, Step.Load("http://a/4"), Step.Load("http://a/5"))) {
            assertEquals(n, list.step(1))
            if (n is Step.Load) list.opened()
        }
        assertEquals(4, list.current)
        assertNull(list.step(1))
        assertEquals(five().entries, list.entries)
    }

    @Test fun `a link on the second page drops the rest`() {
        val list = relaunched(five()).apply { opened() }
        assertEquals(Step.Load("http://a/2"), list.step(-3))
        list.opened()
        list.engineHas(listOf(page(2), page(9)), 1)
        assertEquals(listOf(page(1), page(2), page(9)), list.entries)
        assertEquals(2, list.current)
        // Inside the window the engine moves, past it Plain does.
        assertEquals(Step.Engine(-1), list.step(-1))
        list.engineHas(listOf(page(2), page(9)), 0)
        assertEquals(1, list.current)
        assertEquals(Step.Load("http://a/1"), list.step(-1))
    }

    @Test fun `what the engine still tells while a page is on its way changes nothing`() {
        val list = relaunched(five()).apply { opened() }
        list.step(-1)
        list.engineHas(listOf(page(5)), 0)
        assertEquals(3, list.current)
        list.landed()
        // The engine has not let go of the page before yet.
        list.engineHas(listOf(page(5), page(4)), 1)
        assertEquals(five().entries, list.entries)
        list.engineHas(listOf(page(4)), 0)
        assertEquals(five().entries, list.entries)
        assertEquals(3, list.current)
    }

    @Test fun `a page past the window that leads elsewhere takes the entry's place`() {
        val list = relaunched(five()).apply { opened() }
        list.step(-1)
        list.landed()
        list.engineHas(listOf(page(8)), 0)
        assertEquals(listOf(page(1), page(2), form, page(8), page(5)), list.entries)
    }

    @Test fun `a second relaunch in the middle`() {
        val list = relaunched(five()).apply { opened() }
        list.step(-1)
        val again = relaunched(list)
        assertEquals(3, again.current)
        assertEquals(Step.Load("http://a/4"), again.step(0))
        assertEquals(five().entries, again.entries)
    }

    @Test fun `a local page is gone after a relaunch`() {
        val list = TabList().apply { engineHas(listOf(page(1), Entry("blob:x", "", Kind.LOCAL), page(2)), 2) }
        val again = relaunched(list).apply { opened() }
        assertEquals(Step.Gone, again.step(-1))
        assertEquals(Step.Load("http://a/1"), again.step(-1))
    }

    @Test fun `the kind of an entry outlives a word of the engine that does not know it`() {
        val list = five()
        list.engineHas(listOf(page(1), page(2), Entry(form.address, form.title, null), page(4), page(5)), 3)
        assertEquals(Kind.FORM, list.entries[2].kind)
    }

    @Test fun `an unknown version or half a file is no list`() {
        val text = five().write()
        assertThrows(IllegalArgumentException::class.java) { TabList.read("2" + text.drop(1)) }
        assertThrows(IllegalArgumentException::class.java) { TabList.read(text.dropLast(9)) }
    }

    @Test fun `an empty tab goes nowhere`() {
        val list = TabList()
        assertFalse(list.canGoBack || list.canGoForward)
        assertNull(list.step(0))
    }
}

class SettledTest {
    private var now = "first"
    private val settled = Settled { now }

    @Test fun `while a page is on its way the one on screen is saved`() {
        settled.look()
        settled.began("a")
        now = "on its way"
        settled.look()
        assertEquals("first", settled.value)
    }

    @Test fun `a second navigation keeps the same page`() {
        settled.look()
        settled.began("a")
        now = "a"
        settled.began("b")
        // The end of the one that was replaced settles nothing.
        settled.ended("a")
        assertEquals("first", settled.value)
        now = "b"
        settled.ended("b")
        assertEquals("b", settled.value)
    }

    @Test fun `a move inside the page is seen when nothing is on its way`() {
        settled.look()
        now = "pushed"
        settled.look()
        settled.began("a")
        now = "a"
        assertEquals("pushed", settled.value)
    }

    @Test fun `without the safeguard the page on its way is saved`() {
        val open = Settled(isOff = true) { now }
        open.look()
        open.began("a")
        now = "a"
        open.look()
        assertEquals("a", open.value)
    }
}
