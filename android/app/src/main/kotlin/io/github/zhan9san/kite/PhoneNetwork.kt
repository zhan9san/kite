package io.github.zhan9san.kite

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class NetworkKind { Wifi, Cellular, Other, None }

/** The network the phone uses now. Calls [onChange], on the main thread, when it moves to another one. */
class PhoneNetwork(context: Context, private val onChange: () -> Unit) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private var current: Network? = manager.activeNetwork
    private val _kind = MutableStateFlow(kindOf(current?.let { manager.getNetworkCapabilities(it) }))
    val kind: StateFlow<NetworkKind> = _kind

    private val callback = object : ConnectivityManager.NetworkCallback() {
        // Also called on registering, with the network already in use.
        override fun onAvailable(network: Network) {
            if (network == current) return
            current = network
            onChange()
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            _kind.value = kindOf(capabilities)
        }

        override fun onLost(network: Network) {
            current = null
            _kind.value = NetworkKind.None
        }
    }

    init {
        manager.registerDefaultNetworkCallback(callback, Handler(Looper.getMainLooper()))
    }

    fun close() = manager.unregisterNetworkCallback(callback)

    private fun kindOf(capabilities: NetworkCapabilities?): NetworkKind = when {
        capabilities == null -> NetworkKind.None
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkKind.Wifi
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkKind.Cellular
        else -> NetworkKind.Other
    }
}
