package com.plainbrowser.ui.designsystem

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Picture
import android.graphics.Shader
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.AppIconChoice
import com.plainbrowser.core.browsercore.LaunchDecision.Pictures
import com.plainbrowser.core.browsercore.LayoutSize
import com.plainbrowser.core.browsercore.SplashLayout
import java.io.File
import java.nio.IntBuffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The launch splash's pictures on Android's canvas, beside the pinned iPhone's, and the whole way of a set: made, kept, read. */
@RunWith(AndroidJUnit4::class)
class SplashArtTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val sets = SplashPicturesFile(instrumentation.context.assets.open("splash-pictures.json").use { it.readBytes().decodeToString() }).sets
    private val folder = File(instrumentation.targetContext.cacheDir, "splash-test")

    @After fun clear() { folder.deleteRecursively() }

    private fun pixels(bitmap: Bitmap) = SplashPixels(bitmap.width, bitmap.height, IntArray(bitmap.width * bitmap.height).also { bitmap.copyPixelsToBuffer(IntBuffer.wrap(it)) })

    private fun painted(set: SplashPicturesFile.Set): Map<String, SplashPixels> {
        val scale = set.layout.scale
        val shadow = SplashArt.shadow(set.theme, scale)
        return mapOf(
            "base" to SplashArt.base(set.theme, scale), "shadow" to shadow, "mark" to SplashArt.mark(set.theme, scale, shadow),
            "front" to SplashArt.front(set.theme, scale), "view" to SplashArt.view(set.theme, scale),
        ).mapValues { pixels(it.value) }
    }

    /** Core Graphics cuts the dawn once for each of its layers, so its edge, which lies under the ring, differs more. The corner's free edge lies a twelfth of a pixel off at most. */
    @Test fun thePicturesAreTheIPhones() {
        val faults = sets.flatMap { set ->
            painted(set).flatMap { (name, picture) -> set.faults(name, picture, most = 3, mean = 0.2, edges = 24, edgeMost = when (name) { "view" -> 40; "front" -> 24; else -> 16 }) }
        }
        assertEquals("", faults.joinToString("\n"))
    }

    /** As `SplashRecipeTests` on the JVM, for what the canvas paints. Another Android or another processor may round otherwise, so it is asked on one of each. */
    @Test fun aPictureThatComesOutOtherwiseHasAnotherRecipe() {
        assumeTrue(Build.VERSION.SDK_INT == 37 && Build.SUPPORTED_ABIS[0] == "arm64-v8a")
        val drawn = sets.map(::painted)
        fun hash(vararg names: String) = hash(drawn.flatMap { set -> names.map(set::getValue) })
        assertEquals(
            listOf("Art 2: 2701c8a16e08d63d", "Fold 2: cfedf564e4655dd5"),
            listOf("Art ${SplashCache.Kind.Art.recipe}: ${hash("mark", "view")}", "Fold ${SplashCache.Kind.Fold.recipe}: ${hash("base", "shadow", "front")}")
        )
    }

    /** A lighter fleck of the paper has a colour and no opacity: it has to add to the field, on both of Android's canvases. */
    @Test fun aFleckAddsItsLight() {
        val fleck = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(IntBuffer.wrap(IntArray(16) { 0x00060504 })) }
        fun draw(canvas: Canvas) {
            canvas.drawColor(0xFF203040.toInt())
            canvas.drawBitmap(fleck, 0f, 0f, null)
            canvas.drawRect(4f, 0f, 8f, 4f, Paint().apply { shader = BitmapShader(fleck, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) })
        }
        val software = Bitmap.createBitmap(8, 4, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }
        val picture = Picture()
        draw(picture.beginRecording(8, 4))
        picture.endRecording()
        val hardware = Bitmap.createBitmap(picture, 8, 4, Bitmap.Config.HARDWARE).copy(Bitmap.Config.ARGB_8888, false)
        for (bitmap in listOf(software, hardware)) for (x in listOf(1, 6)) assertEquals("%08x".format(0xFF243546.toInt()), "%08x".format(bitmap.getPixel(x, 2)))
    }

    /** What a phone does: a first start draws and keeps them, the next one reads the very same. */
    @Test fun aSetIsMadeKeptAndRead() {
        val metrics = instrumentation.targetContext.resources.displayMetrics
        val scale = metrics.density.toDouble()
        val layout = SplashLayout(LayoutSize(metrics.widthPixels / scale, metrics.heightPixels / scale), scale)
        val request = SplashPictures.Request(AppIconChoice.Dawn, layout, isStill = false)
        val made = started(request, isFirstRun = true)
        assertEquals("nothing is written while they show", emptyList<String>(), folder.list().orEmpty().toList())
        val first = all(made.second)
        made.first.atIdle()
        until("they are kept") { folder.list().orEmpty().count { !it.endsWith(".new") } == 4 }
        until("all nine are let go") { made.second.bytes == 0 }
        assertNull(made.first.take())
        val read = started(request, isFirstRun = false)
        assertEquals(first, all(read.second))
        assertEquals(LayoutSize(read.second.mark.width / scale, read.second.mark.height / scale), layout.tileRect.let { LayoutSize(it.width, it.height) })
        note("a set at density $scale: ${read.second.bytes} bytes in memory, ${folder.listFiles().orEmpty().sumOf { it.length() }} on the disk")
        read.first.atIdle()
        until("all nine are let go") { read.second.bytes == 0 }
    }

    /** `LaunchDecisionTests` has what the person sees instead: the intro with the mark at rest, or the last tab, and no wait. */
    @Test fun aPhoneThatIsTooSlowHasThemAtTheNextStart() {
        val scale = 3.0
        val request = SplashPictures.Request(AppIconChoice.Night, SplashLayout(LayoutSize(411.0, 914.0), scale), isStill = false)
        val slow = SplashPictures({ folder })
        slow.begin(request, isFirstRun = true)
        assertEquals(Pictures.TooLate, slow.giveUp())
        slow.atIdle()
        until("they are finished and kept") { folder.list().orEmpty().count { !it.endsWith(".new") } == 4 }
        assertEquals(Pictures.TooLate, slow.state)
        assertNull("no part of them shows", slow.take())
        val next = started(request, isFirstRun = false)
        note("a set at density $scale: ${next.second.bytes} bytes")
        next.first.atIdle()
        until("all nine are let go") { next.second.bytes == 0 }
    }

    private fun started(request: SplashPictures.Request, isFirstRun: Boolean): Pair<SplashPictures, SplashSet> {
        val pictures = SplashPictures({ folder })
        val began = SystemClock.elapsedRealtimeNanos()
        pictures.begin(request, isFirstRun)
        until("they are ready") { pictures.state == Pictures.Ready }
        note("first run $isFirstRun: ready after ${(SystemClock.elapsedRealtimeNanos() - began) / 1_000_000} ms")
        return pictures to pictures.take()!!
    }

    private fun all(set: SplashSet) = with(set) {
        hash(listOf(field, mark, view, grain, fold!!.base, fold.shadow, fold.front, imprint!!.shade, imprint.sheen).map(::pixels))
    }

    private fun until(what: String, happened: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 20_000
        while (!happened()) {
            assertTrue("it never happened: $what", SystemClock.elapsedRealtime() < end)
            // The step of a bounded wait: nothing tells when a set is ready, and `begin` to `Ready` is timed.
            SystemClock.sleep(1)
        }
    }

    private fun note(text: String) = instrumentation.sendStatus(2, Bundle().apply { putString("plainNote", text) })
}
