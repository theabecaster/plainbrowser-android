package com.plainbrowser.engine.web.scripts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class ShippedScriptsTests {
    private val files = mapOf(
        "index.tsv" to "a\tPlainEngine\tdocument start\tmain\tplainA\t00\nb\tpage\tdocument start\tall\t-\t00\nc\tPlainTranslate\tdocument end\tmain\tplainT\t00\na\tPlainEngine\tevaluate\tasking\t-\t00\n",
        "orders.tsv" to "regular tab\tb,c,a\nprivate tab\ta\n",
        "handlers.tsv" to "PlainEngine\tplainA\t-\nPlainEngine\tplainB\t-\nPlainTranslate\tplainT\treplies\n",
        "scripts/a.js" to "1", "scripts/b.js" to "2", "scripts/c.js" to "3",
    )
    private val scripts = ShippedScripts(files::getValue)

    /** `a` is called for frames that ask too: that must not make its document form run there. */
    @Test fun theScriptsOfATabComeInTheirOrder() {
        assertEquals(
            listOf("b PAGE false false 2", "c TRANSLATE true true 3", "a ENGINE false true 1"),
            scripts.of(TabScripts.REGULAR).map { "${it.name} ${it.world} ${it.atEnd} ${it.mainFrameOnly} ${it.source}" },
        )
        assertEquals(listOf("a"), scripts.of(TabScripts.PRIVATE).map { it.name })
        assertThrows(IllegalStateException::class.java) { scripts.of(TabScripts.REGULAR_WITHOUT_PASSKEYS) }
    }

    @Test fun aHandlerBelongsToItsWorld() =
        assertEquals(mapOf(ScriptWorld.ENGINE to mapOf("plainA" to false, "plainB" to false), ScriptWorld.TRANSLATE to mapOf("plainT" to true)), scripts.handlers)
}
