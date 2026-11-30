package app.campussplit.vpn

import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Process
import android.system.OsConstants
import android.util.Log
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NeighborUpdateListener
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.Notification
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import java.net.Inet6Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import io.nekohasekai.libbox.NetworkInterface as LibboxInterface

internal class LibboxPlatform(
    private val service: CampusVpnService,
) : PlatformInterface {
    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    override fun autoDetectInterfaceControl(fd: Int) {
        service.protectSocket(fd)
    }

    override fun openTun(options: TunOptions): Int = service.openTun(options)

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): ConnectionOwner {
        val owner = ConnectionOwner()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val uid = connectivity().getConnectionOwnerUid(
                    ipProtocol,
                    InetSocketAddress(sourceAddress, sourcePort),
                    InetSocketAddress(destinationAddress, destinationPort),
                )
                owner.userId = uid
                val packages = service.packageManager.getPackagesForUid(uid)?.toList().orEmpty()
                owner.userName = packages.firstOrNull().orEmpty()
                owner.setAndroidPackageNames(StringArray(packages))
            } else {
                owner.userId = Process.INVALID_UID
                owner.userName = ""
            }
        } catch (error: Exception) {
            Log.d(TAG, "findConnectionOwner: ${error.message}")
            owner.userId = Process.INVALID_UID
            owner.userName = ""
        }
        return owner
    }

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        NetworkProbe.setLibboxListener(listener)
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        NetworkProbe.setLibboxListener(null)
    }

    override fun getInterfaces(): NetworkInterfaceIterator {
        val interfaces = mutableListOf<LibboxInterface>()
        val cm = runCatching { connectivity() }.getOrNull() ?: return InterfaceArray(interfaces)
        val byName = runCatching { NetworkInterface.getNetworkInterfaces().toList() }.getOrDefault(emptyList())
        for (network in cm.allNetworks) {
            val link = cm.getLinkProperties(network) ?: continue
            val caps = cm.getNetworkCapabilities(network) ?: continue
            val name = link.interfaceName ?: continue
            val javaInterface = byName.find { it.name == name } ?: continue
            val box = LibboxInterface()
            box.name = name
            box.index = javaInterface.index
            runCatching { box.mtu = javaInterface.mtu }
            box.dnsServer = StringArray(link.dnsServers.mapNotNull { it.hostAddress?.substringBefore("%") })
            box.gateway = StringArray(
                link.routes
                    .filter { it.destination.prefixLength == 0 }
                    .mapNotNull { it.gateway?.hostAddress?.substringBefore("%") }
                    .filter { it.isNotBlank() },
            )
            box.type = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Libbox.InterfaceTypeWIFI
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Libbox.InterfaceTypeCellular
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Libbox.InterfaceTypeEthernet
                else -> Libbox.InterfaceTypeOther
            }
            box.addresses = StringArray(javaInterface.interfaceAddresses.map { address ->
                val host = if (address.address is Inet6Address) {
                    Inet6Address.getByAddress(address.address.address).hostAddress?.substringBefore("%")
                } else {
                    address.address.hostAddress
                }
                "$host/${address.networkPrefixLength}"
            })
            var flags = 0
            if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                flags = flags or OsConstants.IFF_UP or OsConstants.IFF_RUNNING
            }
            if (javaInterface.isLoopback) flags = flags or OsConstants.IFF_LOOPBACK
            if (javaInterface.isPointToPoint) flags = flags or OsConstants.IFF_POINTOPOINT
            if (javaInterface.supportsMulticast()) flags = flags or OsConstants.IFF_MULTICAST
            box.flags = flags
            box.metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            interfaces += box
        }
        return InterfaceArray(interfaces)
    }

    override fun underNetworkExtension(): Boolean = false

    override fun includeAllNetworks(): Boolean = false

    override fun clearDNSCache() = Unit

    override fun readWIFIState(): WIFIState? = NetworkProbe.readWifiState()

    override fun localDNSTransport(): LocalDNSTransport? = null

    override fun startNeighborMonitor(listener: NeighborUpdateListener?) = Unit

    override fun closeNeighborMonitor(listener: NeighborUpdateListener?) = Unit

    override fun registerMyInterface(name: String?) = Unit

    override fun usePlatformShell(): Boolean = false

    override fun checkPlatformShell() {
        throw IllegalStateException("shell is disabled")
    }

    override fun openShellSession(
        user: PlatformUser?,
        command: String?,
        environ: StringIterator?,
        term: String?,
        rows: Int,
        cols: Int,
    ): ShellSession = throw IllegalStateException("shell is disabled")

    override fun readSystemSSHHostKey(): String = throw IllegalStateException("ssh is disabled")

    override fun lookupSFTPServer(): String = throw IllegalStateException("sftp is disabled")

    override fun tailscaleHostname(): String = Build.MODEL ?: "android"

    override fun usePlatformBridge(): Boolean = false

    override fun createBridge(options: io.nekohasekai.libbox.BridgeOptions?): io.nekohasekai.libbox.BridgeSession =
        throw IllegalStateException("bridge is disabled")

    override fun lookupUser(username: String?): PlatformUser = throw IllegalStateException("user lookup is disabled")

    override fun sendNotification(notification: Notification) {
        service.showLibboxNotification(notification)
    }

    override fun cancelNotification(identifier: String, typeID: Int) {
        service.cancelLibboxNotification(typeID)
    }

    private fun connectivity(): ConnectivityManager =
        service.getSystemService(ConnectivityManager::class.java)

    private companion object {
        const val TAG = "LibboxPlatform"
    }
}
