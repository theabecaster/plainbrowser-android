package com.plainbrowser.ui.designsystem

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** The numbers of the splash's pictures. A class of its own, so that the breaks of scripts/splash-mutants.py are held against the iPhone's samples. */
class SplashRecipeTests {
    /**
     * A phone keeps its pictures over an update, and only the number says that they are old. So the number stands here beside what it draws, every
     * pixel of every icon: a change of the light, the paper, a colour or a shape needs the next one in `SplashCache.Kind`.
     */
    @Test fun `a picture that comes out otherwise has another recipe`() {
        val sets = SplashPicturesFile(File("../../parity/held/vectors/browser/splash-pictures.json").readText()).sets
        val tiles = PaperTexture.Sheet.entries.associateWith { PaperTexture.pixels(it) }
        val drawn = sets.map { set ->
            val sheet = SplashImprint.sheet(set.theme)
            val imprint = SplashImprint.draw(set.theme, set.layout, tiles.getValue(sheet))
            listOf(SplashField(set.theme).picture()) to
                (listOf(SplashGrain.tile(sheet, tiles.getValue(sheet), SplashField(set.theme).under(set.layout.center, set.layout))) to listOf(imprint.shade, imprint.sheen))
        }
        assertEquals(
            listOf("Art 1: 473d84196f5cbf09", "Grain 1: 72d8df73a3172ecf", "Imprint 1: 152be7e0043392a0"),
            listOf(
                "Art ${SplashCache.Kind.Art.recipe}: ${hash(drawn.flatMap { it.first })}",
                "Grain ${SplashCache.Kind.Grain.recipe}: ${hash(drawn.flatMap { it.second.first })}",
                "Imprint ${SplashCache.Kind.Imprint.recipe}: ${hash(drawn.flatMap { it.second.second })}",
            )
        )
    }
}
