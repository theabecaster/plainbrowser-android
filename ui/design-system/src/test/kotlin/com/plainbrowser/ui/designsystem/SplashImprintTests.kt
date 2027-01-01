package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.AppIconChoice
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pictures of the pressed paper that are worked out pixel by pixel, beside the pinned iPhone's. */
class SplashImprintTests {
    private val tiles = PaperTexture.Sheet.entries.associateWith { PaperTexture.pixels(it) }
    private val sets = SplashPicturesFile(File("../../parity/held/vectors/browser/splash-pictures.json").readText()).sets

    @Test fun `every icon is on an iPhone's density and on one between`() {
        assertEquals(AppIconChoice.entries.flatMap { icon -> listOf(3.0, 2.625).map { icon to it } }, sets.map { it.icon to it.layout.scale })
    }

    /** Core Graphics scatters its gradients by up to two steps, and the look of the light is worked out from one such pixel. */
    @Test fun `the field is the iPhone's`() = none(sets.flatMap { set ->
        set.faults("field", SplashField(set.theme).picture(), most = 3, mean = 0.02)
    })

    @Test fun `the grain is the iPhone's`() = none(sets.flatMap { set ->
        val sheet = SplashImprint.sheet(set.theme)
        set.faults("grain", SplashGrain.tile(sheet, tiles.getValue(sheet), SplashField(set.theme).under(set.layout.center, set.layout)), most = 1, mean = 0.005)
    })

    @Test fun `the light on the pressed mark is the iPhone's`() = none(sets.flatMap { set ->
        val pictures = SplashImprint.draw(set.theme, set.layout, tiles.getValue(SplashImprint.sheet(set.theme)))
        set.faults("shade", pictures.shade, most = 2, mean = 0.05) + set.faults("sheen", pictures.sheen, most = 3, mean = 0.08)
    })

    private fun none(faults: List<String>) = assertEquals("", faults.joinToString("\n"))

    @Test fun `flat paper gets exactly its own light`() {
        assertEquals(1f, PaperLight.lit(0f, 0f), 0f)
        // Paper that falls to the right and down turns away from the light.
        assertTrue(PaperLight.lit(-0.2f, 0f) < 1 && PaperLight.lit(0f, -0.2f) < 1 && PaperLight.lit(0.2f, 0f) > 1)
    }
}
