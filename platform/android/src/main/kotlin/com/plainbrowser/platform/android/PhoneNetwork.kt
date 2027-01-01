package com.plainbrowser.platform.android

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A network that is there and that Android keeps from Plain. */
enum class ClosedNetwork { MOBILE, WIFI, OTHER }

/** Why a page may not come for want of a network. */
interface PhoneNetwork {
    /** Android gives Plain a network, also one that leads no further, as before the sign-in page of a hotel. */
    val isConnected: Boolean

    /** The same as it changes. Like [closed] it listens from the first look on. */
    val connected: StateFlow<Boolean>

    /**
     * Null: none is closed, or Android does not say so. It listens from the first look on, and its first answer comes a moment later.
     *
     * Android gives no reason: the person's own switch for Plain, or a VPN that may let nothing past it. Data Saver never closes the network of an app in front.
     */
    val closed: StateFlow<ClosedNetwork?>
}

fun phoneNetwork(context: Context): PhoneNetwork = AndroidNetwork(context.applicationContext)

internal class AndroidNetwork(context: Context) : PhoneNetwork {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    override val isConnected get() = manager.activeNetwork != null

    override val connected get() = said.connected
    override val closed get() = said.closed

    private val said by lazy { Said(isConnected).also { manager.registerDefaultNetworkCallback(it) } }

    /** Android tells of a closed network nowhere else: it looks like none. */
    private class Said(isConnected: Boolean) : ConnectivityManager.NetworkCallback() {
        val connected = MutableStateFlow(isConnected)
        val closed = MutableStateFlow<ClosedNetwork?>(null)
        private var kind = ClosedNetwork.OTHER

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            kind = kindOf(capabilities::hasTransport)
            if (closed.value != null) closed.value = kind
        }

        /** Also once for each network that comes, after its capabilities. */
        override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
            closed.value = kind.takeIf { blocked }
            connected.value = !blocked
        }

        override fun onLost(network: Network) {
            closed.value = null
            connected.value = false
        }
    }
}

internal fun kindOf(isOver: (transport: Int) -> Boolean) = when {
    isOver(NetworkCapabilities.TRANSPORT_VPN) -> ClosedNetwork.OTHER
    isOver(NetworkCapabilities.TRANSPORT_CELLULAR) -> ClosedNetwork.MOBILE
    isOver(NetworkCapabilities.TRANSPORT_WIFI) -> ClosedNetwork.WIFI
    else -> ClosedNetwork.OTHER
}
