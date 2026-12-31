package com.plainbrowser.spike.google

import android.app.ActivityManager
import android.app.Application
import android.app.DownloadManager
import android.net.TrafficStats
import android.net.Uri
import android.os.Process
import android.os.SystemClock
import android.util.Log

/** What driver/traffic.py reads: one line for each thing that happens, with the time since the process began and all bytes of this app so far. */
fun say(what: String) {
    val uid = Process.myUid()
    Log.i("SP6", "at=${SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()} pid=${Process.myPid()} sent=${TrafficStats.getUidTxBytes(uid)} got=${TrafficStats.getUidRxBytes(uid)} $what")
}

class SpikeApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Before any library can ask for something, in a process that a job started too. It is this device's own address, which adb leads to the
        // driver: from Android 17 on the emulator's computer, 10.0.2.2, is behind the permission for the local network.
        for (scheme in listOf("http", "https")) {
            System.setProperty("$scheme.proxyHost", "127.0.0.1")
            System.setProperty("$scheme.proxyPort", "18080")
        }
        val start = getSystemService(ActivityManager::class.java).getHistoricalProcessStartReasons(1).firstOrNull()
        say("process reason=${start?.reason}")
    }

    /** Android's own service fetches these in its process, past the proxy. */
    fun downloads() {
        val found = getSystemService(DownloadManager::class.java).query(DownloadManager.Query()) ?: return say("downloads none")
        found.use {
            if (it.count == 0) say("downloads none")
            while (it.moveToNext()) {
                fun long(name: String) = it.getLong(it.getColumnIndexOrThrow(name))
                val uri = Uri.parse(it.getString(it.getColumnIndexOrThrow(DownloadManager.COLUMN_URI)))
                say("download host=${uri.host} path=${uri.path} status=${long(DownloadManager.COLUMN_STATUS)} bytes=${long(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)}")
            }
        }
    }
}
