package com.plainbrowser.engine.web.scripts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ScriptWorldTests {
    private val all = mapOf(
        ScriptWorld.ENGINE to mapOf("media" to false), ScriptWorld.TRANSLATE to mapOf("translate" to true), ScriptWorld.AUTO_FILL to mapOf("fill" to false),
        ScriptWorld.COOKIE_BANNERS to mapOf("consent" to true), ScriptWorld.READER to mapOf("article" to false), ScriptWorld.PAGE to mapOf("popup" to false), ScriptWorld.EMBED to mapOf("embed" to false),
    )

    @Test fun whatAPersonFillsInAndThirdPartiesStandApartFromOurScripts() {
        val homes = ScriptView.TAB.worlds.groupBy { ScriptView.TAB.home(it) }
        for (world in listOf(ScriptWorld.PAGE, ScriptWorld.AUTO_FILL)) assertEquals(listOf(world), homes[world])
        val thirdParties = listOf(ScriptWorld.COOKIE_BANNERS, ScriptWorld.READER)
        assertEquals(thirdParties, homes[ScriptWorld.COOKIE_BANNERS], "theirs are one")
        assertEquals(ScriptView.TAB.worlds - thirdParties - ScriptWorld.PAGE - ScriptWorld.AUTO_FILL, homes[ScriptWorld.ENGINE])
        assertEquals(ScriptWorld.READER, ScriptView.HIDDEN.home(ScriptWorld.READER))
        assertNull(ScriptView.HIDDEN.home(ScriptWorld.AUTO_FILL))
    }

    @Test fun aHandlerAnswersItsOwnWorldAlone() {
        fun of(view: ScriptView, home: ScriptWorld) = view.handlers(home, all)
        assertEquals(mapOf("media" to false, "translate" to true), of(ScriptView.TAB, ScriptWorld.ENGINE))
        assertEquals(mapOf("fill" to false), of(ScriptView.TAB, ScriptWorld.AUTO_FILL))
        assertEquals(mapOf("consent" to true, "article" to false), of(ScriptView.TAB, ScriptWorld.COOKIE_BANNERS))
        assertEquals(emptyMap<String, Boolean>(), of(ScriptView.TAB, ScriptWorld.READER))
        assertEquals(emptyMap<String, Boolean>(), of(ScriptView.TAB, ScriptWorld.PAGE))
        assertEquals(mapOf("translate" to true), of(ScriptView.READER, ScriptWorld.TRANSLATE))
    }
}
