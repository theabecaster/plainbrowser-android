package com.plainbrowser.ui.designsystem

import android.graphics.Bitmap
import android.os.Process
import com.plainbrowser.core.browsercore.AppIconChoice
import com.plainbrowser.core.browsercore.LaunchDecision
import com.plainbrowser.core.browsercore.LayoutRect
import com.plainbrowser.core.browsercore.SplashLayout
import com.plainbrowser.core.browsercore.SplashTheme
import com.plainbrowser.ui.designsystem.SplashCache.Kind
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder.nativeOrder
import java.nio.IntBuffer
import kotlin.concurrent.thread

/**
 * Makes the launch splash's pictures and keeps them for the next start: one for the process (docs/plan/03, 2.9.5). [folder] is one of its own in the
 * app's cache, asked for off the main thread. No call waits.
 */
class SplashPictures(folder: () -> File) {
    /** [isStill]: animations are removed, so the mark neither rises nor folds. [presses]: whether this launch has the imprint, asked off the main thread. */
    class Request(val icon: AppIconChoice, val layout: SplashLayout, val isStill: Boolean, internal val presses: () -> Boolean = { true }) {
        internal val kinds get() = if (isStill) listOf(Kind.Art, Kind.Grain) else Kind.entries
    }

    private val cache = lazy { SplashCache(folder()) }
    private var asked: Request? = null
    private val work = SplashWork<Request, Bitmap>({ CanvasPainter(cache, it) }) { isWaitedFor, body ->
        thread(name = "splash-pictures") {
            Process.setThreadPriority(if (isWaitedFor) Process.THREAD_PRIORITY_DISPLAY else Process.THREAD_PRIORITY_BACKGROUND)
            body()
        }
    }

    /** What the launch decision asks about. */
    val state: LaunchDecision.Pictures get() = work.state

    /** As the first window is made, if this launch shows a splash once it has its pictures. */
    fun begin(request: Request, isFirstRun: Boolean) {
        asked = request
        work.begin(request, request.kinds, reads = !isFirstRun)
    }

    /** All of them, or null. They are the caller's to show until it calls [atIdle], and it frees none of them. */
    fun take(): SplashSet? = work.take()?.let { SplashSet(checkNotNull(asked), it) }

    /** The deadline of a first run has passed. The answer says whether they came in this moment. */
    fun giveUp(): LaunchDecision.Pictures = work.giveUp()

    /** The first frame and the engine's start are through, and nothing on the screen shows a picture of the splash any more. They are kept and freed. */
    fun atIdle() = work.atIdle()

    /** At idle: this launch had no splash, another icon was picked, or the window has got its new size. */
    fun prepare(request: Request) = work.prepare(request, request.kinds)
}

/** The pictures of one splash, in the places of [layout]. Every one is a bitmap in memory: the same one is drawn by a view and uploaded as a texture. */
class SplashSet internal constructor(request: SplashPictures.Request, private val made: Map<Kind, List<Bitmap>>) {
    val layout = request.layout
    val theme = SplashTheme.of(request.icon)
    /** The icon's field, to stretch over the window. */
    val field = made.getValue(Kind.Art)[0]
    /** The ring, the stem and the fold with their shadow, in `layout.tileRect`. */
    val mark = made.getValue(Kind.Art)[1]
    /** The dawn, in `layout.viewRect`. */
    val view = made.getValue(Kind.Art)[2]
    /** The paper's fibres, as a tile from the mark's corner. A pixel without opacity adds its colour. */
    val grain = made.getValue(Kind.Grain)[0]
    val fold = made[Kind.Fold]?.let(::Fold)
    val imprint = made[Kind.Imprint]?.let(::Imprint)

    class Fold internal constructor(made: List<Bitmap>) {
        /** The mark up to where its paper can bend, without its fold, and what the fold throws on it, in `layout.tileRect`. */
        val base = made[0]
        val shadow = made[1]
        /** The rest of the ring's paper, lying flat, in `SplashLayout.capFrame`. */
        val front = made[2]
    }

    /** What the light takes from the field and gives to it where the mark is pressed into it, in `SplashSet.imprintFrame`. */
    class Imprint internal constructor(made: List<Bitmap>) {
        val shade = made[0]
        val sheen = made[1]
    }

    /** From the mark's corner. */
    val imprintFrame = SplashImprint.part(SplashImprint.sheet(theme)).pictureFrame(layout.scale)

    val bytes: Int get() = made.values.flatten().sumOf { it.allocationByteCount }
}

/** Two threads may ask it, each for its own kinds. */
private class CanvasPainter(cache: Lazy<SplashCache>, request: SplashPictures.Request) : SplashPainter<Bitmap> {
    private val cache by cache
    private val presses = request.presses
    private val theme = SplashTheme.of(request.icon)
    private val layout = request.layout
    private val scale = layout.scale
    // Each of the two is asked for by one thread alone.
    private val shadow by lazy(LazyThreadSafetyMode.NONE) { SplashArt.shadow(theme, scale) }
    private val paper by lazy(LazyThreadSafetyMode.NONE) { PaperTexture.pixels(SplashImprint.sheet(theme)) }

    private fun name(kind: Kind) = cache.name(kind, theme, layout)
    override fun wants(kind: Kind) = kind != Kind.Imprint || presses()
    override fun isKept(kind: Kind) = cache.has(name(kind))

    override fun read(kind: Kind): List<Bitmap>? = cache.read(name(kind), sizes(kind))?.map { picture ->
        Bitmap.createBitmap(picture.width, picture.height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(picture.pixels) }
    }

    override fun keep(kind: Kind, pictures: List<Bitmap>) = cache.write(kind, name(kind), pictures.map { bitmap ->
        val pixels = ByteBuffer.allocate(bitmap.width * bitmap.height * 4).order(nativeOrder())
        bitmap.copyPixelsToBuffer(pixels)
        pixels.flip()
        SplashCache.Picture(bitmap.width, bitmap.height, pixels)
    })

    override fun free(picture: Bitmap) = picture.recycle()

    override fun draw(kind: Kind): List<Bitmap> = when (kind) {
        Kind.Art -> listOf(bitmap(SplashField(theme).picture()), SplashArt.mark(theme, scale, shadow), SplashArt.view(theme, scale))
        Kind.Fold -> listOf(SplashArt.base(theme, scale), shadow, SplashArt.front(theme, scale))
        Kind.Grain -> listOf(bitmap(SplashGrain.tile(SplashImprint.sheet(theme), paper, SplashField(theme).under(layout.center, layout))))
        Kind.Imprint -> SplashImprint.draw(theme, layout, paper).let { listOf(bitmap(it.shade), bitmap(it.sheen)) }
    }

    private fun sizes(kind: Kind): List<Pair<Int, Int>> {
        fun size(frame: LayoutRect) = ReliefArt.pixels(frame.width, scale) to ReliefArt.pixels(frame.height, scale)
        val tile = size(SplashLayout.tileFrame(scale))
        val cap = size(SplashLayout.capFrame(scale))
        return when (kind) {
            Kind.Art -> listOf(SplashField.side to SplashField.side, tile, size(SplashLayout.viewFrame(scale)))
            Kind.Fold -> listOf(tile, tile, cap)
            Kind.Grain -> listOf(PaperTexture.side to PaperTexture.side)
            Kind.Imprint -> size(SplashImprint.part(SplashImprint.sheet(theme)).pictureFrame(scale)).let { listOf(it, it) }
        }
    }

    private fun bitmap(pixels: SplashPixels) = Bitmap.createBitmap(pixels.width, pixels.height, Bitmap.Config.ARGB_8888).apply {
        copyPixelsFromBuffer(IntBuffer.wrap(pixels.rgba))
    }
}
