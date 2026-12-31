package com.plainbrowser.platform.android

import android.os.Looper
import android.os.StrictMode
import com.plainbrowser.core.signposts.MainThreadGuard
import com.plainbrowser.core.signposts.SignpostSink

/**
 * From here on disk and network work on the main thread ends the app, and so does a blocking entry point of ours that StrictMode does not
 * see (a database call goes through JNI). StrictMode ends it after the looper message that did the work, with the place in the crash; our
 * own check throws at the call. Call it on the main thread: StrictMode's rule holds for the thread that sets it. Twice is once.
 */
fun installDebugGuards() {
    val main = Looper.getMainLooper()
    check(main.isCurrentThread) { "the guards are installed on the main thread" }
    MainThreadGuard.install { main.isCurrentThread }
    StrictMode.setThreadPolicy(
        StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().detectNetwork().penaltyLog().penaltyDeath().build(),
    )
}

internal fun checked(sink: SignpostSink): SignpostSink = CheckedSink(sink)
