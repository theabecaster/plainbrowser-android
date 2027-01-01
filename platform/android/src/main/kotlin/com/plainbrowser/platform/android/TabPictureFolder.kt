package com.plainbrowser.platform.android

import android.content.Context
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.signposts.MainThreadGuard
import java.io.File

/** For the pictures of regular tabs. In the cache, which no backup holds. Android may empty it, and each comes again when its tab is next shown. No other app is handed a file from here ([HandedFiles]). */
fun tabPictureFolder(context: Context): File {
    MainThreadGuard.check()
    return TestIsolation.folder("TabPictures") ?: context.cacheDir.resolve("TabPictures")
}
