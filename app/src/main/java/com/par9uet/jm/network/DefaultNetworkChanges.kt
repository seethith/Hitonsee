package com.par9uet.jm.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.LinkProperties
import android.net.Network
import android.net.ProxyInfo
import android.net.RouteInfo
import com.par9uet.jm.utils.log
import java.net.InetAddress

/** One process-lifetime observer for the path used by the app's default sockets. */
internal fun registerDefaultNetworkChanges(context: Context, onChanged: () -> Unit) {
    val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return
    try {
        connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            private var current = connectivity.activeNetwork
            private var path: NetworkPath? = null

            override fun onAvailable(network: Network) {
                if (network == current) return
                current = network
                path = null
                onChanged()
            }

            override fun onLost(network: Network) {
                if (network != current) return
                current = null
                path = null
                // Wait for a default route before probing again.
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                if (network != current) return
                val previous = path
                val updated = NetworkPath(linkProperties)
                path = updated
                if (previous != null && previous != updated) onChanged()
            }
        })
    } catch (error: RuntimeException) {
        log("Network", "监听默认网络失败 type=${error.javaClass.simpleName}")
    }
}

private data class NetworkPath(
    val interfaceName: String?,
    val hasIpv4: Boolean,
    val hasIpv6: Boolean,
    val defaultGateways: Set<InetAddress?>,
    val dnsServers: List<InetAddress>,
    val privateDnsActive: Boolean,
    val privateDnsName: String?,
    val proxy: ProxyInfo?,
) {
    constructor(properties: LinkProperties) : this(
        interfaceName = properties.interfaceName,
        hasIpv4 = properties.linkAddresses.any { it.address is java.net.Inet4Address },
        hasIpv6 = properties.linkAddresses.any { it.address is java.net.Inet6Address },
        // Compare default-route gateways rather than volatile SLAAC/privacy IPv6 addresses,
        // so routine IPv6 temporary address rotations never wipe DoH caches and connection pools.
        defaultGateways = properties.routes.filter { it.isDefaultRoute }.map { it.gateway }.toSet(),
        dnsServers = properties.dnsServers.toList(),
        privateDnsActive = properties.isPrivateDnsActive,
        privateDnsName = properties.privateDnsServerName,
        proxy = properties.httpProxy,
    )
}
