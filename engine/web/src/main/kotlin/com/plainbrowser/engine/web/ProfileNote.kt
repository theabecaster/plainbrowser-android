package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.browsercore.replaceText
import com.plainbrowser.core.browsercore.uuidOrNull
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.security.MessageDigest

/**
 * Which name the engine has for each regular profile of Plain (docs/plan/02, 2.5). With the marks it tells whose a profile is. A profile stands here once its mark is on the disk, and no page
 * loads in it before that. Whatever does not stand here is nobody's.
 *
 * @property asked above every count that was ever given, and part of each name that a search makes
 * @property thrown the names of private sessions that are not known to be gone. Each stands here before its profile is made. And those that a start
 *   without a note loaded and nobody owns, whatever name they have: each may have been private
 * @property over the marks of regular profiles that were turned away from and are not known to be empty yet, each with the engine's name for it then
 */
internal data class ProfileNote(val asked: Int = 0, val regular: Map<ProfileID, Entry> = emptyMap(), val thrown: Set<String> = emptySet(), val over: Map<String, String> = emptyMap()) {
    /**
     * @property mark what the profile itself says, for good: the name that it was made with
     * @property name the engine's name for it now, which is another one after a search
     * @property count that of [asked] when it was made
     * @property made when that was, by the phone's clock, in milliseconds. Null: nobody knows
     */
    data class Entry(val mark: String, val name: String, val count: Int, val made: Long? = null)

    private val isSound get() = asked >= 0 && regular.all { (id, it) -> it.count in 1..asked && fits(id, it) } &&
        regular.values.run { distinctBy { it.name }.size == size && distinctBy { it.mark }.size == size && none { it.name in thrown || it.name in over.values || it.mark in over } } && thrown.all(names::matches) &&
        over.all { (mark, name) -> marks.matches(mark) && names.matches(name) }

    /** The last line tells whether all of the others are as they were written: a wrong name would be another profile. */
    val text get() = textIn(FORM)

    private fun textIn(form: String): String {
        val entries = regular.map { (id, it) -> "${id.iosText} ${it.count} ${it.mark} ${it.name}" + if (form == FORM) " ${it.made ?: UNKNOWN}" else "" }
        return (listOf(form, "$asked") + entries + over.map { (mark, name) -> "$OVER $mark $name" } + thrown).joinToString("\n").let { "$it\n${sumOf(it)}" }
    }

    companion object {
        private const val FORM = "2"

        /** Without the times and what is over. It is read still. */
        private const val FIRST_FORM = "1"
        private const val OVER = "over"
        private const val UNKNOWN = "-"

        private fun sumOf(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

        /** Every name that the gate makes. An entry may have any of them, for its mark says whose it is and not its name. */
        private val names = Regex("""regular\.[0-9A-F-]{36}\.\d+|regular-search\.\d+\.\d+|private-[0-9a-f]{16}-\d+""")

        private val marks = Regex("""regular\.[0-9A-F-]{36}\.\d+""")

        /** The mark says whose it is and which one of his. */
        private fun fits(id: ProfileID, entry: Entry) = entry.mark == "regular.${id.iosText}.${entry.count}" && names.matches(entry.name)

        /** Null when any of it is not as [text] writes it. */
        fun of(text: String): ProfileNote? {
            val lines = text.split('\n')
            if (lines.size < 3 || lines.first() !in setOf(FORM, FIRST_FORM)) return null
            val form = lines.first()
            val (thrown, others) = lines.subList(2, lines.size - 1).partition { ' ' !in it }
            val (ended, known) = others.partition { it.startsWith("$OVER ") }
            val over = ended.associate { line -> line.split(' ').takeIf { it.size == 3 }?.let { it[1] to it[2] } ?: return null }
            val regular = known.associate { line ->
                val words = line.split(' ')
                if (words.size != if (form == FORM) 5 else 4) return null
                val id = uuidOrNull(words[0]) ?: return null
                id to Entry(words[2], words[3], words[1].toIntOrNull() ?: return null, words.getOrNull(4)?.takeIf { it != UNKNOWN }?.let { it.toLongOrNull() ?: return null })
            }
            return ProfileNote(lines[1].toIntOrNull() ?: return null, regular, thrown.toSet(), over).takeIf { it.textIn(form) == text && it.isSound }
        }
    }
}

/** What was read. */
internal sealed interface NoteRead {
    data class Found(val note: ProfileNote) : NoteRead

    /** Also at the very first start. */
    data object Missing : NoteRead

    /** It is there and says nothing. */
    data object Unreadable : NoteRead
}

/** Where [ProfileNote] stands. Not on the main thread. */
internal interface ProfileNotes {
    fun read(): NoteRead

    /** On the disk when it returns. Throws an [IOException] when it is not. */
    fun write(note: ProfileNote)
}

/** @param folder one that no backup holds: the engine's folders are in none either */
internal class ProfileNoteFile(private val folder: () -> File) : ProfileNotes {
    private val file get() = folder().resolve(NAME)

    override fun read(): NoteRead = try {
        ProfileNote.of(Files.readAllBytes(file.toPath()).decodeToString())?.let { NoteRead.Found(it) } ?: NoteRead.Unreadable
    } catch (_: NoSuchFileException) {
        NoteRead.Missing
    } catch (_: IOException) {
        NoteRead.Unreadable
    }

    override fun write(note: ProfileNote) = file.replaceText(note.text)

    companion object { const val NAME = "engine-profiles" }
}
