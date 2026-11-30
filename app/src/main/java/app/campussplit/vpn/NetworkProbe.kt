package app.campussplit.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.NetworkInterface

object NetworkProbe {
    private val _ssid = MutableStateFlow("未连接 Wi-Fi")
    val ssid: StateFlow<String> = _ssid.asStateFlow()

    private val _localIp = MutableStateFlow("—")
    val localIp: StateFlow<String> = _localIp.asStateFlow()

    private val _dns = MutableStateFlow<List<String>>(emptyList())
    val dns: StateFlow<List<String>> = _dns.asStateFlow()

    private var appContext: Context? = null
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var libboxListener: InterfaceUpdateListener? = null

    fun start(context: Context) {
        if (callback != null) return
        val app = context.applicationContext
        appContext = app
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        val created = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = refresh()
            override fun onLinkPropertiesChanged(network: Network, linkProperties: android.net.LinkProperties) = refresh()
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = refresh()
            override fun onLost(network: Network) = refresh()
        }
        callback = created
        cm.registerNetworkCallback(request, created)
        refresh()
    }

    fun setLibboxListener(listener: InterfaceUpdateListener?) {
        libboxListener = listener
        refresh()
    }

    fun refresh() {
        val context = appContext ?: return
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        val network = pickUnderlying(cm)
        if (network == null) {
            _ssid.value = "未连接 Wi-Fi"
            _localIp.value = "—"
            _dns.value = emptyList()
            libboxListener?.updateDefaultInterface("", -1, false, false)
            return
        }
        val link = cm.getLinkProperties(network)
        val caps = cm.getNetworkCapabilities(network)
        val dns = link?.dnsServers.orEmpty().mapNotNull { address ->
            address.hostAddress?.substringBefore("%")
        }.filter { usable(it) }
        _dns.value = dns
        val ip = link?.linkAddresses.orEmpty().map { it.address }
            .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            ?.hostAddress
            ?: link?.linkAddresses.orEmpty().map { it.address }
                .firstOrNull { it is Inet6Address && !it.isLoopbackAddress }
                ?.hostAddress
                ?.substringBefore("%")
        _localIp.value = ip ?: "—"
        _ssid.value = readSsid(context, caps)
        val name = link?.interfaceName
        if (!name.isNullOrBlank()) {
            val index = runCatching { NetworkInterface.getByName(name)?.index ?: -1 }.getOrDefault(-1)
            val expensive = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == false
            libboxListener?.updateDefaultInterface(name, index, expensive, false)
        }
    }

    fun readWifiState(): io.nekohasekai.libbox.WIFIState? {
        val context = appContext ?: return null
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val network = pickUnderlying(cm) ?: return WIFI_EMPTY
        val caps = cm.getNetworkCapabilities(network)
        if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) return WIFI_EMPTY
        val ssid = _ssid.value
        if (ssid == "未连接 Wi-Fi" || ssid.startsWith("需要")) return WIFI_EMPTY
        return Libbox.newWIFIState(ssid, "")
    }

    private fun readSsid(context: Context, caps: NetworkCapabilities?): String {
        val fromCaps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (caps?.transportInfo as? WifiInfo)?.ssid
        } else {
            null
        }
        val raw = fromCaps ?: context.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid
        val cleaned = raw?.trim()?.removeSurrounding("\"")?.takeIf {
            it.isNotBlank() && it != "<unknown ssid>" && it != "0x"
        }
        return cleaned ?: "需要位置权限才能读取 SSID"
    }

    private fun pickUnderlying(cm: ConnectivityManager): Network? {
        var wifi: Network? = null
        var other: Network? = null
        for (network in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                wifi = network
            } else if (other == null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                other = network
            }
        }
        return wifi ?: other
    }

    private fun usable(ip: String): Boolean {
        if (ip.isBlank() || ip == "0.0.0.0" || ip == "::") return false
        if (ip.startsWith("fe80", ignoreCase = true)) return false
        return true
    }

    private val WIFI_EMPTY = Libbox.newWIFIState("", "")
}
