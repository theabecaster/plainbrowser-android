package com.plainbrowser.ui.shell

import com.plainbrowser.core.browsercore.FixedChoices
import kotlin.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageFadeTests {
    private class Stage : PageFade.Stage<String> {
        val told = ArrayList<String>()
        val pictures = LinkedHashMap<Int, (String?) -> Unit>()
        val waits = ArrayList<Pair<Duration, () -> Unit>>()
        var faded: (() -> Unit)? = null
        override fun picture(pane: Int, then: (String?) -> Unit) { pictures[pane] = then }
        override fun lay(pane: Int, picture: String) { told += "lay $pane $picture" }
        override fun fade(then: () -> Unit) {
            told += "fade"
            faded = then
        }
        override fun clear() { told += "clear" }
        override fun after(time: Duration, run: () -> Unit): () -> Unit {
            val wait = time to run
            waits += wait
            return { waits -= wait }
        }
        fun timeOut() {
            assertEquals("its one wait", listOf(FixedChoices.darkPagesCrossfadeTimeout), waits.map { it.first })
            waits.single().second()
        }
    }

    private val stage = Stage()
    private val fade = PageFade(stage)
    private var drawn: ((Boolean) -> Unit)? = null
    private fun begin(vararg panes: Int, name: String = "change") = fade.begin(panes.toList()) {
        stage.told += name
        drawn = it
    }

    @Test fun thePageChangesUnderItsPictureWhichThenFades() {
        begin(0)
        assertEquals("its picture comes first", emptyList<String>(), stage.told)
        stage.pictures.getValue(0)("old")
        assertEquals(listOf("lay 0 old", "change"), stage.told)
        drawn!!(true)
        assertEquals(listOf("lay 0 old", "change", "fade"), stage.told)
        stage.faded!!()
        assertEquals(listOf("lay 0 old", "change", "fade", "clear"), stage.told)
        assertTrue(stage.waits.isEmpty())
    }

    @Test fun twoPanesWaitForBothPictures() {
        begin(0, 1)
        stage.pictures.getValue(1)("right")
        assertEquals(listOf("lay 1 right"), stage.told)
        stage.pictures.getValue(0)(null)
        assertEquals("one without a picture changes at once", listOf("lay 1 right", "change"), stage.told)
    }

    @Test fun aPageThatDoesNotAnswerFadesInTime() {
        begin(0)
        stage.pictures.getValue(0)("old")
        drawn!!(false)
        assertEquals(listOf("lay 0 old", "change"), stage.told)
        stage.timeOut()
        drawn!!(true)
        assertEquals("once", listOf("lay 0 old", "change", "fade"), stage.told)
    }

    @Test fun aPictureThatDoesNotComeHoldsUpNothing() {
        begin(0)
        stage.timeOut()
        assertEquals(listOf("change"), stage.told)
        stage.pictures.getValue(0)("late")
        assertEquals("it would cover the new look", listOf("change"), stage.told)
    }

    @Test fun withoutAPageItChangesAtOnce() {
        begin()
        assertEquals(listOf("change"), stage.told)
    }

    /** Wherever it is thrown away, the change is made once and no picture stays. */
    @Test fun thrownAwayAtAnyMoment() {
        val steps = listOf<Stage.() -> Unit>({ }, { pictures.getValue(0)("old") }, { drawn!!(true) }, { faded!!() })
        for (count in 1..steps.size) {
            val stage = Stage()
            val fade = PageFade(stage)
            fade.begin(listOf(0)) {
                stage.told += "change"
                drawn = it
            }
            steps.take(count).forEach { it(stage) }
            fade.drop()
            val after = stage.told.toList()
            assertEquals("after $count", 1, after.count { it == "change" })
            assertEquals("after $count", 1, after.count { it == "clear" })
            assertTrue("after $count", stage.waits.isEmpty())
            // What comes later does nothing any more.
            stage.pictures.values.forEach { it("late") }
            drawn?.invoke(true)
            stage.faded?.invoke()
            assertEquals("after $count", after, stage.told)
        }
    }

    @Test fun aSecondChoiceTakesThePlaceOfTheFirst() {
        begin(0, name = "first")
        begin(0, name = "second")
        assertEquals(listOf("clear", "first"), stage.told)
        stage.pictures.getValue(0)("old")
        assertEquals(listOf("clear", "first", "lay 0 old", "second"), stage.told)
    }
}
