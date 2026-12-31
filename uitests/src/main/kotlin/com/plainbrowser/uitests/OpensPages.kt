package com.plainbrowser.uitests

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import com.plainbrowser.testing.support.TestServer
import com.plainbrowser.uitests.IsolatedApp.Companion.ID

/** Every test of the class opens a page, so `scripts/lib/select_tests.py` keeps it off `phone:35`: its WebView 124 is below Plain's floor. */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS)
annotation class OpensPages

/** As a link of another app, which opens in the window in front. */
internal fun openAsALink(address: String) = IsolatedApp.startAsAnotherApp(
    Intent(Intent.ACTION_VIEW, Uri.parse(address)).setComponent(ComponentName(ID, "com.plainbrowser.app.RouterActivity")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
)

internal fun TestServer.open(path: String) = openAsALink("http://${address(path)}")
