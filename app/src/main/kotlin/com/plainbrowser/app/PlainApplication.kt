package com.plainbrowser.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import android.util.Log
import com.plainbrowser.core.signposts.HasLaunch
import com.plainbrowser.core.signposts.LaunchIntervals
import com.plainbrowser.platform.android.installDebugGuards
import com.plainbrowser.platform.android.installSignposts
import com.plainbrowser.ui.designsystem.Haptics

/** What must be there before a push can arrive, in the builds that carry Messages; nothing in the others. */
fun interface PushBootstrap { fun start(context: Context) }

/**
 * Every start of the process passes here, also one without a window, and the first frame waits for all of it. So it makes what others will open and
 * opens nothing: no file, no engine, no WorkManager.
 */
class PlainApplication : EditionApplication(), HasLaunch {
    override val launch = LaunchIntervals()

    init {
        installSignposts()
        launch.begin()
    }

    override val services = AppServices(this, launch)

    override fun onCreate() {
        super.onCreate()
        // That of [CoverActivity] shows a colour and does nothing else.
        if (getProcessName() != packageName) return
        installDebugGuards()
        // A debug build that was asked for so (-Pplain.blocker=none); no other can be made.
        if (!BuildConfig.HAS_BLOCKER) Log.w("Plain", "this build has no content blocker: nothing is blocked")
        Haptics.install(this)
        // Android hands over the window it started the process for while this runs, so the queue is never empty before that window has come.
        Looper.myQueue().addIdleHandler {
            launch.withoutWindow()
            false
        }
        pushBootstrap.start(this)
    }

    /**
     * WebView asks this before a page's `navigator.vibrate` moves the phone (read in Chromium 140 to 160; `HapticsOnThePhoneTest`
     * notices when a later one asks in another way). Pages have none, as in WebKit. Plain's own calls are checked by Android itself.
     */
    override fun checkCallingOrSelfPermission(permission: String) =
        if (permission == Manifest.permission.VIBRATE) PackageManager.PERMISSION_DENIED else super.checkCallingOrSelfPermission(permission)
}
