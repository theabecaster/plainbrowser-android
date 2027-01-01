package com.plainbrowser.core.browsercore

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.READ
import java.nio.file.attribute.BasicFileAttributes

/** The steps of what follows. Their order is what a loss of power leaves. */
enum class DiskStep { Write, Sync, Move, Delete, MakeFolder, SyncFolder }

/** For a test: hears of each step that ended, and of the file it was about, for a move under the new name. */
@Volatile var diskWatch: ((DiskStep, File) -> Unit)? = null

/** Has the drive write down the names in a folder. Internal, so that nothing outside this module can take it away: only the tests' `UnflushedFolders` does. */
@Volatile internal var flushFolder: (File) -> Unit = { folder -> FileChannel.open(folder.toPath(), READ).use { it.force(true) } }

private inline fun <T> step(step: DiskStep, file: File, work: () -> T): T = work().also { diskWatch?.invoke(step, file) }

/** The file holds [text], or on an error what it held before. Whoever looks never finds a part of it. On the disk when this returns. */
fun File.replaceText(text: String) = prepareText(text).takesPlaceOf(this)

/** The same with bytes. */
fun File.replaceBytes(bytes: ByteArray) = prepareBytes(bytes).takesPlaceOf(this)

/** [text] in a file beside this one, on the disk. With [takesPlaceOf] it becomes this one. */
fun File.prepareText(text: String): File = prepareBytes(text.encodeToByteArray())

private fun File.prepareBytes(bytes: ByteArray): File {
    absoluteFile.parentFile.makeForGood()
    val next = absoluteFile.resolveSibling("$name.new")
    step(DiskStep.Write, next) {
        FileOutputStream(next).use { out ->
            out.write(bytes)
            step(DiskStep.Sync, next) { out.fd.sync() }
        }
    }
    return next
}

/** A folder that nobody would find after a loss of power has nothing in it either. */
private fun File.makeForGood() {
    if (isDirectory) return
    val parent: File? = parentFile
    if (parent != null && !parent.isDirectory) parent.makeForGood()
    step(DiskStep.MakeFolder, this) { Files.createDirectories(toPath()) }
    syncFolder()
}

/** One step, which needs no room on the disk. [within] does it, for whoever has to look at something in the same moment, and leaves it when that is so. What the drive then takes long for comes after it. */
fun File.takesPlaceOf(file: File, within: (move: () -> Unit) -> Unit = { it() }) {
    within { step(DiskStep.Move, file) { val _ = Files.move(toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING) } }
    file.syncFolder()
}

/** It is gone, also after a loss of power. */
fun File.deleteForGood() {
    if (step(DiskStep.Delete, this) { Files.deleteIfExists(toPath()) }) syncFolder()
}

private fun File.syncFolder() = absoluteFile.parentFile.syncNames()

/**
 * What the system says of this file, and of a link itself. Null: it is not there. When the system does not say, this throws, where [File.exists], [File.length] and
 * [File.lastModified] answer "no" and 0.
 */
fun File.facts(): BasicFileAttributes? = try {
    Files.readAttributes(toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
} catch (_: NoSuchFileException) {
    null
}

/** As [facts]. */
fun File.isThere(): Boolean = facts() != null

/** The names in this folder, none if it is not there. When it cannot be read, this throws, where [File.list] gives null. */
fun File.names(): List<String> = try {
    Files.newDirectoryStream(toPath()).use { all -> all.map { it.fileName.toString() } }
} catch (_: NoSuchFileException) {
    emptyList()
} catch (error: DirectoryIteratorException) {
    throw error.cause ?: IOException("the folder cannot be read")
}

/** The names in this folder are on the disk, for a loss of power: what was made, moved or deleted in it. */
fun File.syncNames() {
    try {
        step(DiskStep.SyncFolder, this) { flushFolder(this) }
    } catch (_: IOException) {
        // Not every file system does this for a folder. The end of a process takes nothing back.
    }
}
