package com.plainbrowser.engine.web

/** The same with the main thread that the app has. */
class TabPicturesAtOnceTests : TabPicturesTests() {
    override val isImmediate = true
}
