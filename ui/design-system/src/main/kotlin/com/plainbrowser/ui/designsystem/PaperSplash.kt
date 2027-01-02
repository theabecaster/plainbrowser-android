package com.plainbrowser.ui.designsystem

import android.opengl.GLES30.*
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.SplashFold
import com.plainbrowser.core.browsercore.SplashRise
import kotlin.time.DurationUnit

/** Which pieces of the splash a figure has before the dive, and when each begins, in seconds from the figure's start. Without an imprint it folds at once. */
internal class PaperPieces(rises: Boolean, folds: Boolean) {
    val fold = if (rises) SplashRise.duration + FixedChoices.splashFoldHandoff.toDouble(DurationUnit.SECONDS) else 0.0
    val dive = fold + if (folds) SplashFold.added else 0.0
    val length = dive + PaperDive.duration
}

/**
 * The splash's sheet: press and burst if [rises], the fold if [folds], and the dive (iOS `SplashRenderer`; what the iPhone's layers play before the fold is drawn
 * here too). A piece needs its pictures in the set. [shaders] lets a test paint flat colours.
 */
internal class PaperSplash(gl: PaperGl, set: SplashSet, private val rises: Boolean, private val folds: Boolean, shaders: (String) -> String = { it }) : PaperFigure {
    private val pieces = PaperPieces(rises, folds)
    private val dive = PaperDive(set.layout, set.theme)
    private val hole = gl.program(PaperShaders.holeVertex, shaders(PaperShaders.holeFragment), PaperDive.names + "dawn")
    private val sheet = gl.program(PaperShaders.sheetVertex, shaders(PaperShaders.sheetFragment), PaperDive.names + listOf("mark", "field", "paper"))
    private val field = gl.texture(set.field)
    private val mark = gl.texture(set.mark)
    private val dawn = gl.texture(set.view)
    private val grain = gl.texture(set.grain, wrap = GL_REPEAT)
    private val corner = if (folds) Corner(gl, set, checkNotNull(set.fold), shaders) else null
    private val rise = if (rises) Rise(gl, set, checkNotNull(set.imprint), checkNotNull(corner), shaders) else null

    init {
        gl.check()
        // What is drawn later lies on top.
        glDisable(GL_DEPTH_TEST)
        glDisable(GL_CULL_FACE)
        glBindVertexArray(0)
    }

    override fun draw(t: Double) {
        glClear(GL_COLOR_BUFFER_BIT)
        if (rise != null && t < SplashRise.duration) return rise.draw(t)
        val folding = corner != null && t - pieces.fold < SplashFold.duration
        // Until the dive begins the sheet lies still.
        val numbers = dive.numbers(if (t < pieces.dive) -1.0 else t - pieces.dive)
        hole.use(numbers, PaperDive.names, "dawn" to dawn)
        quad()
        sheet.use(numbers, PaperDive.names, "mark" to (if (folding) checkNotNull(corner).base else mark), "field" to field, "paper" to grain)
        quad()
        if (folding) checkNotNull(corner).draw(SplashFold.progress(t - pieces.fold))
    }

    /** The corner over the ring that is drawn already: the paper that faces the viewer, the shadows, then the paper that hangs over them. */
    private class Corner(gl: PaperGl, set: SplashSet, fold: SplashSet.Fold, shaders: (String) -> String) {
        private val timeline = PaperFold(set.layout, set.theme)
        private val paper = gl.program(PaperShaders.cornerVertex, shaders(PaperShaders.cornerFragment), PaperFold.names + listOf("rows", "paper"))
        private val rest = gl.program(PaperShaders.quadVertex, shaders(PaperShaders.restFragment), PaperFold.names + "resting")
        private val cast = gl.program(PaperShaders.quadVertex, shaders(PaperShaders.castFragment), PaperFold.names + "rows")
        val base = gl.texture(fold.base)
        val front = gl.texture(fold.front)
        private val resting = gl.texture(fold.shadow)

        fun draw(progress: Double) {
            val frame = timeline.frame(progress)
            val rows = frame.rows.size / 4
            strip(frame, 0, frame.rising)
            if (frame.rest > 0) {
                rest.use(frame.numbers, PaperFold.names, "resting" to resting)
                quad()
            }
            if (frame.cast > 0) {
                cast.use(frame.numbers, PaperFold.names)
                cast.set("rows", frame.casters)
                quad()
            }
            if (frame.rising < rows) strip(frame, frame.rising - 1, rows)
        }

        private fun strip(frame: PaperFold.Frame, from: Int, until: Int) {
            paper.use(frame.numbers.copyOf().also { it[PaperFold.FIRST] = from.toFloat() }, PaperFold.names, "paper" to front)
            paper.set("rows", frame.rows)
            glDrawArrays(GL_TRIANGLE_STRIP, 0, (until - from) * 2)
        }
    }

    private inner class Rise(gl: PaperGl, set: SplashSet, imprint: SplashSet.Imprint, private val corner: Corner, shaders: (String) -> String) {
        private val timeline = PaperRise(set.layout, set.theme, set.imprintFrame)
        private val ground = gl.program(PaperShaders.groundVertex, shaders(PaperShaders.groundFragment), PaperRise.names + listOf("field", "paper"))
        private val view = gl.program(PaperShaders.dawnVertex, shaders(PaperShaders.dawnFragment), PaperRise.names + "dawn")
        private val ring = gl.program(PaperShaders.markVertex, shaders(PaperShaders.markFragment), PaperRise.names + listOf("base", "corner"))
        private val press = gl.program(PaperShaders.pressVertex, shaders(PaperShaders.pressFragment), PaperRise.names + listOf("dark", "bright"))
        private val shade = gl.texture(imprint.shade)
        private val sheen = gl.texture(imprint.sheen)

        fun draw(t: Double) {
            val numbers = timeline.numbers(t)
            ground.use(numbers, PaperRise.names, "field" to field, "paper" to grain)
            quad()
            if (SplashRise.dawn(t) > 0) {
                view.use(numbers, PaperRise.names, "dawn" to dawn)
                quad()
            }
            if (SplashRise.ring(t) > 0) {
                ring.use(numbers, PaperRise.names, "base" to corner.base, "corner" to corner.front)
                quad()
            }
            press.use(numbers, PaperRise.names, "dark" to shade, "bright" to sheen)
            quad()
        }
    }

    private companion object { fun quad() = glDrawArrays(GL_TRIANGLE_STRIP, 0, 4) }
}
