package com.plainbrowser.spike.google

import android.app.Activity
import android.app.Application
import android.graphics.Color
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.View
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.mlkit.common.MlKit
import java.io.File
import kotlin.concurrent.thread

/** What a cold start does stands in a file that the start before left: the application begins before any intent is read. */
class StartApplication : Application() {
    val next get() = File(noBackupFilesDir, "next")
    val kept get() = File(noBackupFilesDir, "starts")
    lateinit var how: String
    val lines = java.util.Collections.synchronizedList(mutableListOf<String>())

    override fun onCreate() {
        super.onCreate()
        how = runCatching { next.readText() }.getOrDefault("none")
        when (how) {
            "main" -> timed("firebase", ::firebase)
            "thread" -> { val begun = SystemClock.elapsedRealtimeNanos(); thread(name = "firebase") { timed("firebase", ::firebase); since("firebaseDone", begun) }; since("firebaseHandedOver", begun) }
        }
    }

    /** No project of anybody's: invented words, with which nothing could sign in, in an app without the permission for the network. */
    private fun firebase() {
        FirebaseApp.initializeApp(this, FirebaseOptions.Builder().setApplicationId("1:1:android:1").setApiKey("none").setProjectId("none").build())
    }

    fun timed(name: String, work: () -> Unit) { val begun = SystemClock.elapsedRealtimeNanos(); work(); since(name, begun) }
    fun since(name: String, begun: Long) { lines += "$name=${(SystemClock.elapsedRealtimeNanos() - begun) / 1000}" }
}

/** One plain view. Keeps one line in microseconds once everything is over, so that nothing is written while something is measured; `tell` logs them all. */
class StartActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val app = application as StartApplication
        val view = View(this).apply { setBackgroundColor(Color.WHITE) }
        setContentView(view)
        view.viewTreeObserver.registerFrameCommitCallback {
            app.lines += "firstFrame=${(SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()) * 1000}"
            view.post {
                if (app.how == "mlkit") app.timed("mlkitOnMain") { MlKit.initialize(app) }
                if (app.how == "mlkitThread") thread(name = "mlkit") { app.timed("mlkitOnThread") { MlKit.initialize(app) } }
                view.postDelayed({
                    if (intent.hasExtra("tell")) app.kept.readLines().forEach { Log.i("SP6", it) }
                    else app.kept.appendText("start how=${app.how} ${app.lines.toList().joinToString(" ")} end\n")
                    app.next.writeText(intent.getStringExtra("next") ?: "none")
                }, 600)
            }
        }
    }
}
