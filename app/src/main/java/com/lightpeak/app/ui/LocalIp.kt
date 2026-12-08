package com.lightpeak.app.ui

import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * 当前局域网 IPv4 地址（如 192.168.1.23）。
 *
 * 直接读网卡地址，不依赖 WifiManager：Wi-Fi、以太网、热点都能拿到，
 * 也不需要额外权限。只接受私有网段（site-local），并跳过 tun / ppp，
 * 避免把 VPN 隧道地址或蜂窝公网地址误当成局域网地址。
 */
internal fun readLocalIpv4(): String? {
    val interfaces = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
    }.getOrElse { return null }

    return interfaces
        .filter { it.isUp && !it.isLoopback }
        .filterNot { it.name.startsWith("tun", ignoreCase = true) || it.name.startsWith("ppp", ignoreCase = true) }
        .sortedBy { nic ->
            when {
                nic.name.startsWith("wlan", ignoreCase = true) -> 0
                nic.name.startsWith("eth", ignoreCase = true) -> 1
                else -> 2
            }
        }
        .asSequence()
        .flatMap { it.inetAddresses.asSequence() }
        .filterIsInstance<Inet4Address>()
        .filter { it.isSiteLocalAddress && !it.isLoopbackAddress && !it.isLinkLocalAddress }
        .mapNotNull { it.hostAddress }
        .firstOrNull()
}

/** 网络切换（Wi-Fi/以太网/热点）后自动刷新局域网 IP。 */
@Composable
internal fun rememberLocalIpv4(): String? {
    val context = LocalContext.current
    var address by remember { mutableStateOf(readLocalIpv4()) }
    DisposableEffect(context) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val main = Handler(Looper.getMainLooper())
        val callback = object : ConnectivityManager.NetworkCallback() {
            private fun refresh() {
                main.post { address = readLocalIpv4() }
            }

            override fun onAvailable(network: Network) = refresh()
            override fun onLost(network: Network) = refresh()
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = refresh()
        }
        runCatching { manager?.registerDefaultNetworkCallback(callback) }
        onDispose { runCatching { manager?.unregisterNetworkCallback(callback) } }
    }
    return address
}
