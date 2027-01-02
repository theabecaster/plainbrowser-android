package com.plainbrowser.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import com.plainbrowser.core.browsercore.LaunchOptions
import com.plainbrowser.core.http.NetworkLog
import org.json.JSONObject

internal val acceptedArguments: Map<String, Int>? = trafficArguments

@Suppress("UNUSED_PARAMETER") internal fun startBuildProbes(context: Context) = Unit

/** The shell sends this when a part of the session is over. */
private const val END = "com.plainbrowser.app.NET_LOG_END"

/** And this with an address opens a tab there, a private one if it says so, in the only window. The browser has no control of its own for the first private one yet. */
private const val TAB = "com.plainbrowser.app.NET_LOG_TAB"
private var hasBegun = false

/**
 * `-PlainNetLog <part>`: each address that Plain asks or refuses is a line of the system's log, before anything of the app has asked (docs/plan/01, 2.4).
 * The first line says what this app is, by its own `composition.json`; the last one comes when the shell asks for it.
 */
internal fun startBuildLogs(context: Context, given: LaunchOptions) {
    val part = given.value("-PlainNetLog") ?: return
    // An activity that Android makes again starts no second log.
    if (hasBegun) return
    hasBegun = true
    val about = JSONObject(context.assets.open("composition.json").use { it.readBytes().decodeToString() }).put("type", BuildConfig.BUILD_TYPE)
    NetworkLog.open(part, "$about") { Log.i("PlainNet", it) }
    val asked = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == END) return NetworkLog.end()
            val store = (context.applicationContext as PlainApplication).services.windows.store
            val _ = store.open(url = intent.getStringExtra("address"), window = store.windows.single().id, isPrivate = intent.getBooleanExtra("private", false))
        }
    }
    // The shell holds DUMP, no ordinary app can.
    context.applicationContext.registerReceiver(asked, IntentFilter(END).apply { addAction(TAB) }, "android.permission.DUMP", null, Context.RECEIVER_EXPORTED)
}
