package com.plainbrowser.engine.web

import java.util.UUID

/**
 * What the phone's notification may say of the downloads that run. Whoever holds the phone reads it, so it has neither a name nor a number of a private one.
 *
 * @property name of the one file. Null when there are several, and of a private one
 * @property files that the list shows. None: only hidden ones run, and nothing but that is said
 * @property bytes of all of them together. Null as soon as a private one is among them
 * @property size of all of them together. Null while one is unknown
 */
data class RunningDownloads(val name: String?, val files: Set<UUID>, val bytes: Long?, val size: Long?) {
    /** From 0 to 100. */
    val percent: Int? get() = if (bytes == null) null else size?.takeIf { it > 0 }?.let { (bytes.coerceIn(0, it) * 100.0 / it).toInt() }

    override fun toString() = "RunningDownloads(${files.size})"

    companion object {
        /** Null: none runs. @param hasHidden one runs that [list] does not show */
        fun of(list: List<Download>, hasHidden: Boolean = false): RunningDownloads? {
            val running = list.filter { it.state == Download.State.Running }
            if (running.isEmpty() && !hasHidden) return null
            val files = running.mapTo(LinkedHashSet()) { it.id }
            if (running.isEmpty() || running.any { it.isPrivate }) return RunningDownloads(null, files, null, null)
            val sizes = running.map { it.size }
            return RunningDownloads(running.singleOrNull()?.name, files, running.sumOf { it.bytes }, if (null in sizes) null else sizes.sumOf { it!! })
        }
    }
}
