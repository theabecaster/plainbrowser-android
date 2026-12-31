package com.plainbrowser.platform.android

import android.app.ActivityManager
import android.content.Context
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.WindowTable
import java.util.UUID

/** Plain's own tasks, as Android names them now: those with no Activity alive too. It asks the system once, and once more for each task.
 * @param besides Activities whose tasks are no windows, by class name */
fun openTasks(context: Context, besides: Set<String> = emptySet()): List<WindowTable.Task> = context.getSystemService(ActivityManager::class.java).appTasks.mapNotNull { task ->
    // A task may go between the list and its own answer.
    val info = try { task.taskInfo } catch (_: IllegalArgumentException) { null } ?: return@mapNotNull null
    if (info.baseIntent.component?.className in besides) return@mapNotNull null
    WindowTable.Task(info.taskId, windowNamed(info.baseIntent.dataString))
}

/** The window that a first intent names by its address, `plain-window:<id>` (docs/plan/03, 2.3 item 7). */
internal fun windowNamed(address: String?): WindowID? =
    address?.takeIf { it.startsWith(SCHEME) }?.let { runCatching { UUID.fromString(it.removePrefix(SCHEME)) }.getOrNull() }

private const val SCHEME = "plain-window:"
