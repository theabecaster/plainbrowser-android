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

    override val closed: StateFlow<ClosedNetwork?> by lazy {
        // Android tells it nowhere else: a closed network looks like none.
        MutableStateFlow<ClosedNetwork?>(null).also { found ->
            manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                private var kind = ClosedNetwork.OTHER
                private var isBlocked = false

                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    kind = kindOf(capabilities::hasTransport)
                    tell()
                }

                override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
                    isBlocked = blocked
                    tell()
                }

                override fun onLost(network: Network) {
                    isBlocked = false
                    tell()
                }

                private fun tell() { found.value = kind.takeIf { isBlocked } }
            })
        }
    }
}

internal fun kindOf(isOver: (transport: Int) -> Boolean) = when {
    isOver(NetworkCapabilities.TRANSPORT_VPN) -> ClosedNetwork.OTHER
    isOver(NetworkCapabilities.TRANSPORT_CELLULAR) -> ClosedNetwork.MOBILE
    isOver(NetworkCapabilities.TRANSPORT_WIFI) -> ClosedNetwork.WIFI
    else -> ClosedNetwork.OTHER
}
