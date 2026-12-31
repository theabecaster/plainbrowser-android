package com.plainbrowser.engine.web

/** The colour under a page, out of what the script `ground` says in the main frame's document [D]. It goes with its document. */
class PageGround<D : Any> {
    private var told: Pair<D, Int?>? = null

    /** @param json what the script said. Anything but one opaque colour, as `"#0a0b0c"`, is none. */
    fun told(document: D, json: String) {
        told = document to COLOR.matchEntire(json)?.let { OPAQUE or it.groupValues[1].toInt(16) }
    }

    fun of(document: D?) = told?.takeIf { it.first === document }?.second

    private companion object {
        val COLOR = Regex("\"#([0-9a-f]{6})\"")
        const val OPAQUE = 0xFF shl 24
    }
}
