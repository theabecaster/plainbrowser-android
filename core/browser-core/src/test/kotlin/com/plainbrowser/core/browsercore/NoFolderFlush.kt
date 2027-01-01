package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.extension.AfterAllCallback
import org.junit.jupiter.api.extension.BeforeAllCallback
import org.junit.jupiter.api.extension.ExtensionContext

/**
 * For the walks that change thousands of folders: no folder is flushed to the drive until [close], and each step is told to [diskWatch] all the same. Their deaths are those of a process, which
 * take nothing back that the system has. A test of a loss of power keeps the flush.
 */
class UnflushedFolders : AutoCloseable {
    private val real = flushFolder
    init { flushFolder = {} }
    override fun close() { flushFolder = real }
}

/** [UnflushedFolders] while the class runs. */
class NoFolderFlush : BeforeAllCallback, AfterAllCallback {
    private var folders: UnflushedFolders? = null
    override fun beforeAll(context: ExtensionContext) { folders = UnflushedFolders() }
    override fun afterAll(context: ExtensionContext) { folders?.close() }
}
