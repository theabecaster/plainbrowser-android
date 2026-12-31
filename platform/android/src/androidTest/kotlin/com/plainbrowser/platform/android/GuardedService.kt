package com.plainbrowser.platform.android

import android.app.Activity
import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import com.plainbrowser.core.signposts.MainThreadGuard
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.concurrent.thread

/** An empty window for the tests of the idle probe. */
class BareActivity : Activity()

/** Does one forbidden thing when it is told to, in a process of its own, so that a test can see that process die. */
abstract class GuardedService(private val guarded: Boolean = true) : Service() {
    protected lateinit var file: File
    @Volatile protected var read = ""

    protected abstract fun perform()

    override fun onCreate() {
        file = File(filesDir, "guarded").apply { writeText("x") }
    }

    override fun onBind(intent: Intent): IBinder {
        if (guarded) {
            installDebugGuards()
            installDebugGuards()
        }
        return Messenger(object : Handler(Looper.getMainLooper()) {
            override fun handleMessage(message: Message) {
                val answer = message.replyTo
                perform()
                // In a message of its own: StrictMode ends the process after the message that did the deed, not at the deed.
                post { answer.send(Message.obtain()) }
            }
        }).binder
    }
}

class ReadDisk : GuardedService() {
    override fun perform() { read = file.readText() }
}

class WriteDisk : GuardedService() {
    override fun perform() = file.writeText("y")
}

class UseNetwork : GuardedService() {
    override fun perform() = try { Socket().connect(InetSocketAddress("127.0.0.1", 9), 100) } catch (_: java.io.IOException) { }
}

class PassBoundary : GuardedService() {
    override fun perform() = MainThreadGuard.check()
}

class ReadDiskElsewhere : GuardedService() {
    override fun perform() = thread { read = file.readText(); MainThreadGuard.check() }.join()
}

class ReadDiskUnguarded : GuardedService(guarded = false) {
    override fun perform() { read = file.readText() }
}
