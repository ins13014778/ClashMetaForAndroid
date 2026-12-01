package com.github.kr328.clash.service.clash.module

import android.app.Service
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import androidx.core.content.getSystemService
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.service.util.asSocketAddressText
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import java.net.InetAddress

class NetworkObserveModule(service: Service) : Module<Network?>(service) {
    private val connectivity = service.getSystemService<ConnectivityManager>()!!
    private val updates = Channel<Unit>(Channel.CONFLATED)
    private val request = NetworkRequest.Builder().apply {
        addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            addCapability(NetworkCapabilities.NET_CAPABILITY_FOREGROUND)
        }
        addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
    }.build()

    private class NetworkInfo {
        var capabilities: NetworkCapabilities? = null
        var dns: List<InetAddress> = emptyList()
        var losing = false
        var blocked = false

        fun usable(): Boolean = !blocked && (Build.VERSION.SDK_INT < 28 ||
            capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED) != false)

        fun priority(): Int {
            val caps = capabilities
            val transport = when {
                caps == null -> 30
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 0
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 1
                Build.VERSION.SDK_INT >= 31 && caps.hasTransport(NetworkCapabilities.TRANSPORT_USB) -> 2
                caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> 3
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 4
                Build.VERSION.SDK_INT >= 35 && caps.hasTransport(NetworkCapabilities.TRANSPORT_SATELLITE) -> 5
                else -> 20
            }
            val validated = Build.VERSION.SDK_INT < 23 ||
                caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            return transport + (if (validated) 0 else 40) + (if (losing) 100 else 0)
        }
    }

    private val networks = linkedMapOf<Network, NetworkInfo>()

    private fun update(change: () -> Unit) {
        synchronized(networks) { change() }
        updates.trySend(Unit)
    }

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = update {
            networks[network] = NetworkInfo()
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = update {
            networks[network]?.capabilities = capabilities
        }

        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) = update {
            networks[network]?.dns = properties.dnsServers.toList()
        }

        override fun onBlockedStatusChanged(network: Network, blocked: Boolean) = update {
            networks[network]?.blocked = blocked
        }

        override fun onLosing(network: Network, maxMsToLive: Int) = update {
            networks[network]?.losing = true
        }

        override fun onLost(network: Network) = update {
            networks.remove(network)
        }
    }

    override suspend fun run() {
        try {
            connectivity.registerNetworkCallback(request, callback)
        } catch (e: Exception) {
            Log.w("Network observer registration failed", e)
            return
        }

        var currentNetwork: Network? = null
        var currentDns = emptyList<String>()
        try {
            for (signal in updates) {
                val selected = synchronized(networks) {
                    networks.entries.asSequence()
                        .filter { it.value.usable() && it.value.dns.isNotEmpty() }
                        .minWithOrNull(compareBy<Map.Entry<Network, NetworkInfo>> { it.value.priority() }
                            .thenBy { if (it.key == currentNetwork) 0 else 1 })
                        ?.let { it.key to it.value.dns }
                }
                val network = selected?.first
                val dns = selected?.second.orEmpty().map { it.asSocketAddressText(53) }.distinct()
                val switched = network != currentNetwork
                if (switched || dns != currentDns) {
                    currentDns = dns
                    Clash.notifyDnsChanged(dns)
                }
                if (switched) {
                    currentNetwork = network
                    Log.i("Underlying network changed to $network")
                    enqueueEvent(network)
                }
            }
        } finally {
            withContext(NonCancellable) {
                runCatching { connectivity.unregisterNetworkCallback(callback) }
                if (currentDns.isNotEmpty()) Clash.notifyDnsChanged(emptyList())
            }
        }
    }
}
