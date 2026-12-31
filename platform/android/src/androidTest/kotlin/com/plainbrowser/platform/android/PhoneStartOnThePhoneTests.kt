package com.plainbrowser.platform.android

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Asks in a process of its own. */
class PhoneStartService : Service() {
    override fun onBind(intent: Intent): IBinder = Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(message: Message) {
            val line = runBlocking { PhoneStart().line() }
            message.replyTo.send(Message.obtain().apply { arg1 = Process.myPid(); data = Bundle().apply { putString("line", line) } })
        }
    }).binder
}

@RunWith(AndroidJUnit4::class)
class PhoneStartOnThePhoneTests {
    /** An ordinary app may read it: were it refused, each process would have a line of its own. The line itself is in no message. */
    @Test fun twoProcessesSayTheSame() {
        val context: Context = InstrumentationRegistry.getInstrumentation().context
        val told = LinkedBlockingQueue<Pair<Int, String?>>()
        val replies = Messenger(object : Handler(Looper.getMainLooper()) {
            override fun handleMessage(message: Message) { told += message.arg1 to message.data.getString("line") }
        })
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) = Messenger(service).send(Message.obtain().apply { replyTo = replies })
            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        assertTrue(context.bindService(Intent(context, PhoneStartService::class.java), connection, Context.BIND_AUTO_CREATE))
        try {
            val (process, line) = checkNotNull(told.poll(20, TimeUnit.SECONDS)) { "the other process says nothing" }
            assertNotEquals(Process.myPid(), process)
            assertTrue("two processes differ", line == runBlocking { PhoneStart().line() })
            assertEquals(36, line!!.length)
        } finally { context.unbindService(connection) }
    }
}
