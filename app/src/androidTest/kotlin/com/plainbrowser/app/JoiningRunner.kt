package com.plainbrowser.app

import android.os.Bundle
import android.os.StrictMode
import androidx.test.runner.AndroidJUnitRunner

/** Can join a Plain that runs already (`am instrument --no-restart`). The runner looks for a folder on the main thread, and Plain's debug guards would end the process for that. */
class JoiningRunner : AndroidJUnitRunner() {
    override fun onCreate(arguments: Bundle) {
        val guards = StrictMode.allowThreadDiskWrites()
        try { super.onCreate(arguments) } finally { StrictMode.setThreadPolicy(guards) }
    }
}
