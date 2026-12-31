package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.browsercore.uuidOrNull
import com.plainbrowser.core.sqlite.Database

/**
 * The task each window last claimed from: one value of the `setting` table under a name of Android's own, because the tables equal the iPhone's
 * (docs/plan/04, D8). It is a hint of this phone's and of nobody else: never in a backup, in no sync. The iPhone's reader takes the names it knows
 * and passes over this one.
 *
 * The text: the start of the phone in which the ids were given, then a line `<window id> <task id>` for each window. After another start, or on
 * another phone, the system gives the same numbers to other tasks, so the ids count in their own start only. A text that is damaged anywhere, or
 * names a window or a task twice, is no ids at all.
 */
internal object WindowTasks {
    fun read(db: Database, phoneStart: String): Map<WindowID, Int> =
        SettingKey.WindowTasks.read(db)?.let { decode(it, phoneStart) }.orEmpty()

    fun write(db: Database, tasks: Map<WindowID, Int>, phoneStart: String) =
        if (tasks.isEmpty()) SettingKey.WindowTasks.delete(db) else SettingKey.WindowTasks.write(db, encode(tasks, phoneStart))

    fun encode(tasks: Map<WindowID, Int>, phoneStart: String): String {
        require('\n' !in phoneStart) { "the start of the phone is one line" }
        return (listOf(phoneStart) + tasks.map { (window, task) -> "${window.iosText} $task" }).joinToString("\n")
    }

    fun decode(text: String, phoneStart: String): Map<WindowID, Int> {
        val lines = text.split("\n")
        if (lines[0] != phoneStart) return emptyMap()
        val tasks = LinkedHashMap<WindowID, Int>()
        for (line in lines.drop(1)) {
            val window = uuidOrNull(line.substringBefore(' ')) ?: return emptyMap()
            val task = line.substringAfter(' ').toIntOrNull()?.takeIf { it >= 0 && it !in tasks.values } ?: return emptyMap()
            if (tasks.put(window, task) != null) return emptyMap()
        }
        return tasks
    }
}
