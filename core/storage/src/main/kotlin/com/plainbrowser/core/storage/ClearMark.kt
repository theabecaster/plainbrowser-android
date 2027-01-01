package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.browsercore.uuidOrNull
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Instant

/** A part of Clear History and Data. Each can be done twice without harm. */
internal data class ClearPart(val kind: Kind, val profile: ProfileID? = null) {
    /** In the order of the work. */
    enum class Kind(val text: String, val hasProfile: Boolean = false) {
        Suggestion("suggestion"),
        LaunchRecords("launch"),
        MainDatabase("main"),
        ProfileDatabase("profile", hasProfile = true),
        WebsiteData("website", hasProfile = true),
        TabFiles("tabs"),
        Hearts("hearts"),
        CommentMentions("mentions"),
        AppealWords("appeals"),
        CopiedPicture("clip");

        val isDatabase get() = this == MainDatabase || this == ProfileDatabase
    }

    val text get() = if (profile == null) kind.text else "${kind.text} ${profile.iosText}"

    companion object {
        fun of(text: String): ClearPart? {
            val kind = Kind.entries.find { it.text == text.substringBefore(' ') } ?: return null
            val profile = if (kind.hasProfile) uuidOrNull(text.substringAfter(' ')) ?: return null else null
            return ClearPart(kind, profile).takeIf { it.text == text }
        }
    }
}

/**
 * What a clear that began at [begun] still has to do, as its file holds it: a line for the form of the file, one for the time, one for each part, and an end.
 *
 * The file is [RUNNING] while the clear runs, and [FAILED] once somebody was told that it failed.
 */
internal data class ClearMark(val begun: Instant, val parts: List<ClearPart>) {
    val text get() = (listOf(FORM, "${(begun + HALF).toEpochMilliseconds()}") + parts.map { it.text } + END).joinToString("\n")

    companion object {
        const val RUNNING = "clear-in-progress"
        const val FAILED = "clear-failed"

        /** The time is rounded to the millisecond as the database rounds the dates that are compared with it. */
        private val HALF = 500.microseconds
        private const val FORM = "1"
        private const val END = "end"

        /** Null when any of it is not as [text] writes it. One without parts would have been deleted. */
        fun of(text: String): ClearMark? {
            val lines = text.split('\n')
            if (lines.size < 4 || lines.first() != FORM || lines.last() != END) return null
            val begun = lines[1].toLongOrNull() ?: return null
            val parts = lines.subList(2, lines.size - 1).map { ClearPart.of(it) ?: return null }
            return ClearMark(Instant.fromEpochMilliseconds(begun), parts)
        }
    }
}
