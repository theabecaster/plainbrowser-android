package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.extension.AfterAllCallback
import org.junit.jupiter.api.extension.BeforeAllCallback
import org.junit.jupiter.api.extension.ExtensionContext

/**
 * For the walks that change thousands of folders: no folder is flushed to the drive while the class runs, and each step is told to [diskWatch] all the same. Their deaths are those of a process,
 * which take nothing back that the system has. A test of a loss of power keeps the flush.
 */
class NoFolderFlush : BeforeAllCallback, AfterAllCallback {
    private val real = flushFolder
    override fun beforeAll(context: ExtensionContext) { flushFolder = {} }
    override fun afterAll(context: ExtensionContext) { flushFolder = real }
}
