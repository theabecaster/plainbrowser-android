package com.plainbrowser.ui.shell

import com.plainbrowser.core.browsercore.Localized

/** A text is said by the name of its resource. */
internal object Names : MenuWords {
    private val names = listOf(com.plainbrowser.platform.strings.R.string::class.java, com.plainbrowser.platform.strings.R.plurals::class.java)
        .flatMap { it.fields.toList() }.associate { it.getInt(null) to it.name.removePrefix("s_").substringBeforeLast('_') }

    override fun text(id: Int, vararg arguments: Any) = (listOf(names.getValue(id)) + arguments).joinToString(" ")
    override fun count(id: Int, count: Int) = "$count ${names.getValue(id)}"
    override fun percent(whole: Int) = "$whole%"
    override fun read(word: Localized) = word.english
}
