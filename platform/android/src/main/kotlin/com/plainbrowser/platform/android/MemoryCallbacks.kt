package com.plainbrowser.platform.android

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import com.plainbrowser.core.storage.MemoryRelease

/** Frees the databases' memory whenever Android asks for some, and when Plain leaves the screen: that comes the same way. For the life of the process. */
fun releaseMemoryWhenAsked(context: Context, release: MemoryRelease) = context.applicationContext.registerComponentCallbacks(object : ComponentCallbacks2 {
    override fun onTrimMemory(level: Int) = release.request()

    @Deprecated("Android's own word; it still calls it")
    override fun onLowMemory() = release.request()

    override fun onConfigurationChanged(newConfig: Configuration) = Unit
})
