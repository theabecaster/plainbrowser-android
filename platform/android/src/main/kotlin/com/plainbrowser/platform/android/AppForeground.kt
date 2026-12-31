package com.plainbrowser.platform.android

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Whether any window of Plain is on the screen. A turn of the phone is not a way out: Android's owner waits 700 ms before it says so. From any thread. */
object AppForeground {
    private val state get() = ProcessLifecycleOwner.get().lifecycle.currentStateFlow

    val isForeground: Boolean get() = state.value.isAtLeast(Lifecycle.State.STARTED)

    /** The present answer first, then each change. */
    val changes: Flow<Boolean> get() = state.map { it.isAtLeast(Lifecycle.State.STARTED) }.distinctUntilChanged()
}

/** A network that Android has reached the internet through. Not the question whether Android lets Plain use one: that is [SystemAccess]'s. */
fun hasNetwork(context: Context): Boolean {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    return manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
}
