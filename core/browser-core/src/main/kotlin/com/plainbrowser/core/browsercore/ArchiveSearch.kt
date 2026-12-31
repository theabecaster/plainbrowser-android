package com.plainbrowser.core.browsercore

/** What the archive's search asks the full-text index (iOS: `AppDatabase.archivePattern`). */
object ArchiveSearch {
    /**
     * Each typed word in quotes as the beginning of a phrase (`"recipes.ex"*`): that is always valid for FTS5, and finds the word's parts in their
     * order. Null when there is nothing to search for.
     */
    fun pattern(text: String): String? = text.splitToWords().filter(OpenTabSearch::hasLetterOrNumber).joinToString(" ") { word ->
        val clean = word.filterNot { Character.getType(it) == Character.CONTROL.toInt() || Character.getType(it) == Character.FORMAT.toInt() }
        "\"" + clean.replace("\"", "\"\"") + "\"*"
    }.ifEmpty { null }
}
