package com.plainbrowser.platform.android

import java.util.Locale

/** The phone's own recogniser, which keeps speech on the phone. Main thread, the answers too. */
interface OnPhoneSpeech {
    /** What it can do. The answer may take long. @return whoever asked wants it no more, and is held no longer */
    fun ask(answer: (SpeechAnswer) -> Unit): () -> Unit

    /** Brings [language] to the phone, once however many ask. @return as for [ask]: the download goes on */
    fun download(language: String, answer: (Download) -> Unit): () -> Unit

    /** Opens the microphone. One listens at a time: the one before it hears [SpeechListener.lost]. */
    fun listen(language: String, to: SpeechListener): Listening

    enum class Download {
        Done,
        Failed,
        /** Nothing was heard of it for long: only the languages tell. */
        Unheard,
    }

    interface Listening {
        /** After [SpeechListener.ended]: listens on. */
        fun goOn()
        /** The microphone is given back. Nothing is told after it. */
        fun end()
    }
}

interface SpeechListener {
    /** @param endsUtterance what comes next has none of these words */
    fun heard(text: String, endsUtterance: Boolean)
    /** It stopped by itself, as after a pause. */
    fun ended(why: SpeechEnd)
    /** A call took the microphone, or another window of Plain listens now. */
    fun lost()
}

enum class SpeechEnd { Over, Failed, NoPermission, LanguageMissing, LanguageUnknown }

sealed interface SpeechAnswer {
    /** No recogniser of the phone's own. */
    data object None : SpeechAnswer

    /** There is one, and it does not say which languages it has. */
    data object Unsaid : SpeechAnswer

    /** As language tags. [supported] are still to be downloaded. */
    data class Languages(val installed: List<String>, val pending: List<String>, val supported: List<String>) : SpeechAnswer
}

/** The language that a person speaks, among those of a recogniser. */
object SpeechLanguage {
    /** The one of [there] for [wanted]: the same region before another one. */
    fun of(wanted: Locale, there: List<String>): String? {
        val same = there.filter { language(Locale.forLanguageTag(it)) == language(wanted) }
        return same.firstOrNull { Locale.forLanguageTag(it).country == wanted.country } ?: same.firstOrNull()
    }

    /** Chinese is written in two ways, and a recogniser of one is no help with the other. */
    private fun language(of: Locale): String = when (val name = of.language) {
        "zh", "cmn" -> if (of.script == "Hant" || (of.script.isEmpty() && of.country in TRADITIONAL)) "zh-Hant" else "zh-Hans"
        "nb" -> "no"
        else -> name
    }

    private val TRADITIONAL = setOf("TW", "HK", "MO")
}
