package com.plainbrowser.core.sqlitenative

/**
 * Loads `plainsqlite` with `System.loadLibrary`: on the phone from the APK, on a host from `java.library.path`, which the
 * build points at the library it made for that host.
 */
object NativeLibraryLoader {
    private val loaded: Unit by lazy { System.loadLibrary("plainsqlite") }

    fun load() = loaded
}
