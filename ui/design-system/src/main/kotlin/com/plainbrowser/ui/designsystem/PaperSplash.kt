package com.plainbrowser.ui.designsystem

import android.opengl.GLES30.*

/**
 * The splash's sheet and its corner (iOS `SplashRenderer`): the fold, if [folds], and the dive, or the dive alone. The corner is drawn from the pictures of
 * `SplashSet.fold`, which a set for a still splash lacks. [shaders] lets a test paint flat colours.
 */
internal class PaperSplash(gl: PaperGl, set: SplashSet, private val folds: Boolean, shaders: (String) -> String = { it }) : PaperFigure {
    private val layout = set.layout
    private val dive = PaperDive(layout, set.theme)
    private val hole = gl.program(PaperShaders.holeVertex, shaders(PaperShaders.holeFragment), PaperDive.names + "dawn")
    private val sheet = gl.program(PaperShaders.sheetVertex, shaders(PaperShaders.sheetFragment), PaperDive.names + listOf("mark", "field", "paper"))
    private val field = gl.texture(set.field)
    private val mark = gl.texture(set.mark)
    private val dawn = gl.texture(set.view)
    private val grain = gl.texture(set.grain, wrap = GL_REPEAT)
    private val ringIndices = PaperMesh.ringIndices()
    private val rings = gl.mesh(PaperMesh.vertices(layout), ringIndices)
    private val corner = if (folds) Corner(gl, checkNotNull(set.fold), shaders) else null

    init { gl.check() }

    override fun draw(t: Double) {
        val folding = folds && t < PaperFold.duration
        // Until the dive begins the sheet lies still.
        val numbers = dive.numbers(if (!folds) t else if (folding) -1.0 else t - PaperFold.added)
        glDepthMask(true)
        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)

        depth(GL_ALWAYS, writes = false)
        hole.use(numbers, PaperDive.names, "dawn" to dawn)
        glBindVertexArray(0)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)

        depth(GL_LESS, writes = true)
        sheet.use(numbers, PaperDive.names, "mark" to (if (folding) checkNotNull(corner).base else mark), "field" to field, "paper" to grain)
        glBindVertexArray(rings)
        glDrawElements(GL_TRIANGLES, ringIndices.size, GL_UNSIGNED_SHORT, 0)
        if (folding) checkNotNull(corner).draw(PaperFold.numbers(t, layout))
    }

    private class Corner(gl: PaperGl, fold: SplashSet.Fold, shaders: (String) -> String) {
        private val paper = gl.program(PaperShaders.cornerVertex, shaders(PaperShaders.cornerFragment), PaperFold.names + listOf("paper", "under"))
        private val shadow = gl.program(PaperShaders.shadowVertex, shaders(PaperShaders.shadowFragment), PaperFold.names + "paper")
        private val quad = gl.program(PaperShaders.quadVertex, shaders(PaperShaders.quadFragment), PaperFold.names + "contact")
        val base = gl.texture(fold.base)
        private val contact = gl.texture(fold.shadow)
        private val front = gl.texture(fold.front, isMipmapped = true)
        private val back = gl.texture(fold.back)
        private val indices = PaperMesh.gridIndices()
        private val grid = gl.mesh(null, indices)

        fun draw(numbers: FloatArray) {
            glBindVertexArray(0)
            depth(GL_ALWAYS, writes = false)
            quad.use(numbers, PaperFold.names, "contact" to contact)
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)

            glBindVertexArray(grid)
            depth(GL_LEQUAL, writes = true)
            paper.use(numbers, PaperFold.names, "paper" to front, "under" to back)
            glDrawElements(GL_TRIANGLES, indices.size, GL_UNSIGNED_SHORT, 0)

            depth(GL_LESS, writes = false)
            shadow.use(numbers, PaperFold.names, "paper" to front)
            glDrawElements(GL_TRIANGLES, indices.size, GL_UNSIGNED_SHORT, 0)
        }
    }

    companion object {
        /** Seconds from the figure's start to its end. */
        fun length(folds: Boolean) = PaperDive.duration + if (folds) PaperFold.added else 0.0

        private fun depth(compare: Int, writes: Boolean) {
            glDepthFunc(compare)
            glDepthMask(writes)
        }
    }
}
