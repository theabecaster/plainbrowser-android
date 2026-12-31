package com.plainbrowser.core.signposts

/** Keeps what it is told, as text. */
class RecordingSink(override var isRecording: Boolean = true) : SignpostSink {
    val said = mutableListOf<String>()

    override fun begin(name: String, cookie: Int) { said += "begin $name $cookie" }
    override fun end(name: String, cookie: Int, detail: String?) { said += "end $name $cookie" + detail.orNothing() }
    override fun event(name: String, detail: String?) { said += "event $name" + detail.orNothing() }

    private fun String?.orNothing() = if (this == null) "" else " ($this)"
}
