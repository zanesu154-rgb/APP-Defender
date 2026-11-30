package app.campussplit.vpn

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.IpPrefix
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.app.NotificationCompat
import app.campussplit.BuildConfig
import app.campussplit.CampusApp
import app.campussplit.MainActivity
import app.campussplit.R
import app.campussplit.core.ConfigBuilder
import app.campussplit.data.SplitRepository
import io.nekohasekai.libbox.CommandClient
import io.nekohasekai.libbox.CommandClientHandler
import io.nekohasekai.libbox.CommandClientOptions
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.Connection
import io.nekohasekai.libbox.ConnectionEvents
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LogIterator
import io.nekohasekai.libbox.OutboundGroupItemIterator
import io.nekohasekai.libbox.OutboundGroupIterator
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.RoutePrefix
import io.nekohasekai.libbox.SetupOptions
import io.nekohasekai.libbox.StatusMessage
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.TunOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class CampusVpnService : VpnService(), CommandServerHandler {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val session = AtomicBoolean(false)
    private val stopping = AtomicBoolean(false)
    private var commandServer: CommandServer? = null
    private var commandClient: CommandClient? = null
    private var tunFd: ParcelFileDescriptor? = null
    private var disallowedPackages: Set<String> = emptySet()
    private val pendingDirect = AtomicInteger()
    private val pendingBlocked = AtomicInteger()
    private var shownDirect = 0
    private var shownBlocked = 0
    private var flushJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        VpnRuntime.onDirect = { pendingDirect.incrementAndGet() }
        VpnRuntime.onBlocked = { pendingBlocked.incrementAndGet() }
        flushJob = serviceScope.launch {
            while (isActive) {
                delay(1000)
                flushCounts()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopBox()
            return START_NOT_STICKY
        }
        createChannel()
        enterForeground(buildNotification(if (commandServer == null) "正在连接" else statusLine()))
        if (intent?.action == ACTION_RELOAD) {
            if (commandServer != null) serviceScope.launch { reload() }
            return START_STICKY
        }
        val requested = intent?.action == ACTION_START || (intent == null && userStarted())
        if (!requested) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf()
            return START_NOT_STICKY
        }
        startBox()
        return START_STICKY
    }

    override fun onBind(intent: Intent) = super.onBind(intent)

    override fun onRevoke() {
        stopBox()
    }

    override fun onDestroy() {
        VpnRuntime.onDirect = null
        VpnRuntime.onBlocked = null
        flushJob?.cancel()
        serviceScope.coroutineContext[Job]?.cancel()
        super.onDestroy()
    }

    internal fun protectSocket(fd: Int) {
        if (!protect(fd)) Log.w(TAG, "protect fd $fd failed")
    }

    internal fun openTun(options: TunOptions): Int {
        if (prepare(this) != null) error("缺少 VPN 授权")
        val builder = Builder()
            .setSession("CampusSplit")
            .setMtu(options.mtu)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
        }
        var has4 = false
        var has6 = false
        val inet4 = options.inet4Address
        while (inet4 != null && inet4.hasNext()) {
            val address = inet4.next()
            builder.addAddress(address.address(), address.prefix())
            has4 = true
        }
        val inet6 = options.inet6Address
        while (inet6 != null && inet6.hasNext()) {
            val address = inet6.next()
            builder.addAddress(address.address(), address.prefix())
            has6 = true
        }
        val dnsMode = options.dnsMode?.value.orEmpty()
        if (dnsMode != Libbox.DNSModeDisabled) {
            val dns = options.dnsServerAddress
            while (dns != null && dns.hasNext()) {
                builder.addDnsServer(dns.next())
            }
        }
        if (options.autoRoute) {
            addRoutes(builder, options.inet4RouteAddress, options.inet4RouteRange, has4, ipv6 = false)
            addRoutes(builder, options.inet6RouteAddress, options.inet6RouteRange, has6, ipv6 = true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val exclude4 = options.inet4RouteExcludeAddress
                while (exclude4 != null && exclude4.hasNext()) {
                    builder.excludeRoute(exclude4.next().asIpPrefix())
                }
                val exclude6 = options.inet6RouteExcludeAddress
                while (exclude6 != null && exclude6.hasNext()) {
                    builder.excludeRoute(exclude6.next().asIpPrefix())
                }
            }
            val include = options.includePackage
            while (include != null && include.hasNext()) {
                val packageName = include.next()
                runCatching { builder.addAllowedApplication(packageName) }
            }
            val seen = HashSet<String>()
            val exclude = options.excludePackage
            while (exclude != null && exclude.hasNext()) {
                addDisallowed(builder, exclude.next(), seen)
            }
            disallowedPackages.forEach { addDisallowed(builder, it, seen) }
            addDisallowed(builder, packageName, seen)
        }
        val pfd = builder.establish() ?: error("系统未建立 VPN 接口")
        val previous = tunFd
        tunFd = pfd
        previous?.close()
        return pfd.fd
    }

    private fun addRoutes(
        builder: Builder,
        addressIterator: io.nekohasekai.libbox.RoutePrefixIterator?,
        rangeIterator: io.nekohasekai.libbox.RoutePrefixIterator?,
        hasAddress: Boolean,
        ipv6: Boolean,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (addressIterator != null && addressIterator.hasNext()) {
                while (addressIterator.hasNext()) {
                    builder.addRoute(addressIterator.next().asIpPrefix())
                }
            } else if (hasAddress) {
                builder.addRoute(if (ipv6) "::" else "0.0.0.0", 0)
            }
        } else {
            val ranges = rangeIterator
            if (ranges != null && ranges.hasNext()) {
                while (ranges.hasNext()) {
                    val prefix = ranges.next()
                    builder.addRoute(prefix.address(), prefix.prefix())
                }
            } else if (hasAddress) {
                builder.addRoute(if (ipv6) "::" else "0.0.0.0", 0)
            }
        }
    }

    private fun addDisallowed(builder: Builder, packageName: String, seen: MutableSet<String>) {
        if (!seen.add(packageName)) return
        try {
            builder.addDisallowedApplication(packageName)
        } catch (_: PackageManager.NameNotFoundException) {
            Log.w(TAG, "package missing: $packageName")
        } catch (_: IllegalArgumentException) {
        }
    }

    private fun startBox() {
        if (!session.compareAndSet(false, true)) return
        VpnRuntime.setPhase(VpnPhase.Starting)
        markUserStarted(true)
        serviceScope.launch {
            try {
                bringUp(reload = false)
            } catch (error: Exception) {
                Log.e(TAG, "start failed", error)
                fail(error.message ?: "启动失败")
            }
        }
    }

    private suspend fun reload() {
        try {
            bringUp(reload = true)
            VpnRuntime.setError(null)
        } catch (error: Exception) {
            Log.e(TAG, "reload failed", error)
            VpnRuntime.setError(error.message ?: "重载失败")
        }
    }

    private suspend fun bringUp(reload: Boolean) {
        LibboxSetup.ensure(this)
        NetworkProbe.refresh()
        val repository = repository()
        val existing = repository.counters(SplitRepository.today()).let {
            // one-shot read
            app.campussplit.data.AppDatabase.get(this).counters().get(SplitRepository.today())
        }
        if (!reload) {
            shownDirect = existing?.campusDirect ?: 0
            shownBlocked = existing?.blockedFallback ?: 0
        }
        val plan = repository.snapshot(NetworkProbe.dns.value)
        disallowedPackages = (plan.campusPackages + packageName).toSet()
        val config = ConfigBuilder.build(plan)
        Libbox.checkConfig(config)
        val overrides = OverrideOptions().apply {
            excludePackage = StringArray(disallowedPackages)
        }
        val server = commandServer ?: CommandServer(this, LibboxPlatform(this)).also {
            it.start()
            commandServer = it
        }
        server.startOrReloadService(config, overrides)
        if (server.needWIFIState()) {
            runCatching { server.updateWIFIState() }
        }
        if (commandClient == null) {
            val client = CommandClient(LogHandler(), clientOptions())
            client.connect()
            commandClient = client
        }
        VpnRuntime.setPhase(VpnPhase.Running)
        withContext(Dispatchers.Main) {
            enterForeground(buildNotification(statusLine()))
        }
    }

    private fun clientOptions(): CommandClientOptions = CommandClientOptions().apply {
        addCommand(Libbox.CommandLog)
        addCommand(Libbox.CommandConnections)
        statusInterval = 2_000_000_000L
    }

    private suspend fun fail(message: String) {
        VpnRuntime.setError(message)
        VpnRuntime.setPhase(VpnPhase.Stopped)
        markUserStarted(false)
        session.set(false)
        closeBox()
        withContext(Dispatchers.Main) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun stopBox() {
        if (!stopping.compareAndSet(false, true)) return
        VpnRuntime.setPhase(VpnPhase.Stopping)
        markUserStarted(false)
        serviceScope.launch {
            flushCounts()
            closeBox()
            session.set(false)
            withContext(Dispatchers.Main) {
                VpnRuntime.setPhase(VpnPhase.Stopped)
                runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                stopSelf()
            }
        }
    }

    private fun closeBox() {
        runCatching { commandClient?.disconnect() }
        commandClient = null
        runCatching { commandServer?.closeService() }
        runCatching { commandServer?.close() }
        commandServer = null
        runCatching { tunFd?.close() }
        tunFd = null
    }

    private suspend fun flushCounts() {
        val direct = pendingDirect.getAndSet(0)
        val blocked = pendingBlocked.getAndSet(0)
        if (direct == 0 && blocked == 0) return
        shownDirect += direct
        shownBlocked += blocked
        runCatching {
            repository().addCounts(SplitRepository.today(), direct, blocked)
        }
        if (VpnRuntime.phase.value == VpnPhase.Running) {
            withContext(Dispatchers.Main) {
                notificationManager().notify(NOTIFICATION_ID, buildNotification(statusLine()))
            }
        }
    }

    private fun statusLine(): String = "运行中 · 今日直连 $shownDirect · 拦截回退 $shownBlocked"

    private fun repository(): SplitRepository = (application as CampusApp).repository

    override fun serviceStop() {
        stopBox()
    }

    override fun serviceReload() {
        serviceScope.launch { reload() }
    }

    override fun getSystemProxyStatus(): SystemProxyStatus = SystemProxyStatus().apply {
        available = false
        enabled = false
    }

    override fun setSystemProxyEnabled(isEnabled: Boolean) = Unit

    override fun triggerNativeCrash() = Unit

    override fun writeDebugMessage(message: String?) {
        Log.d(TAG, message.orEmpty())
    }

    override fun connectSSHAgent(): Int = -1

    internal fun showLibboxNotification(notification: io.nekohasekai.libbox.Notification) {
        val id = 10_000 + notification.typeID
        val built = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_split)
            .setContentTitle(notification.title ?: "CampusSplit")
            .setContentText(notification.body.orEmpty())
            .setAutoCancel(true)
            .build()
        notificationManager().notify(id, built)
    }

    internal fun cancelLibboxNotification(typeID: Int) {
        notificationManager().cancel(10_000 + typeID)
    }

    private fun enterForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, CampusVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_split)
            .setContentTitle("校园网分流")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "断开", stop)
            .build()
    }

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "校园网分流", NotificationManager.IMPORTANCE_LOW)
        channel.description = "分流 VPN 正在运行"
        notificationManager().createNotificationChannel(channel)
    }

    private fun notificationManager(): NotificationManager =
        getSystemService(NotificationManager::class.java)

    @SuppressLint("NewApi")
    private fun RoutePrefix.asIpPrefix(): IpPrefix = IpPrefix(InetAddress.getByName(address()), prefix())

    private fun markUserStarted(started: Boolean) {
        File(filesDir, "vpn-user-started").writeText(if (started) "1" else "0")
    }

    private fun userStarted(): Boolean =
        runCatching { File(filesDir, "vpn-user-started").readText().trim() == "1" }.getOrDefault(false)

    private class LogHandler : CommandClientHandler {
        override fun clearLogs() = Unit
        override fun connected() = Unit
        override fun disconnected(message: String?) = Unit
        override fun initializeClashMode(modeList: StringIterator?, currentMode: String?) = Unit
        override fun setDefaultLogLevel(level: Int) = Unit
        override fun updateClashMode(mode: String?) = Unit
        override fun writeGroups(groups: OutboundGroupIterator?) = Unit
        override fun writeOutbounds(outbounds: OutboundGroupItemIterator?) = Unit
        override fun writeStatus(status: StatusMessage?) = Unit

        override fun writeLogs(messageList: LogIterator?) {
            if (messageList == null) return
            while (messageList.hasNext()) {
                val message = messageList.next()?.message ?: continue
                if (VpnRuntime.isProxyFailure(message)) VpnRuntime.recordProxyFailure(message)
            }
        }

        override fun writeConnectionEvents(events: ConnectionEvents?) {
            val iterator = events?.iterator() ?: return
            while (iterator.hasNext()) {
                val event = iterator.next() ?: continue
                val type = event.type.toLong()
                if (type != Libbox.ConnectionEventNew && type != Libbox.ConnectionEventUpdate) continue
                val connection = event.connection ?: continue
                if (isDns(connection)) continue
                val outbound = connection.outbound.orEmpty()
                val destination = connection.domain?.takeIf { it.isNotBlank() }
                    ?: connection.displayDestination()?.takeIf { it.isNotBlank() }
                    ?: connection.destination.orEmpty()
                VpnRuntime.recordConnection(
                    id = connection.id?.ifBlank { null } ?: "$destination#$outbound#${connection.createdAt}",
                    packageName = packageOf(connection),
                    destination = destination,
                    outbound = outbound,
                )
            }
        }

        private fun isDns(connection: Connection): Boolean {
            val protocol = connection.protocol.orEmpty()
            val destination = connection.destination.orEmpty()
            return protocol.equals("dns", ignoreCase = true) || destination.endsWith(":53")
        }

        private fun packageOf(connection: Connection): String {
            val info = connection.processInfo ?: return ""
            return runCatching {
                val names = buildList {
                    val iterator = info.packageNames()
                    while (iterator != null && iterator.hasNext()) add(iterator.next())
                }
                names.firstOrNull { it.isNotBlank() } ?: info.userName.orEmpty()
            }.getOrDefault("")
        }
    }

    companion object {
        const val ACTION_START = "app.campussplit.START"
        const val ACTION_STOP = "app.campussplit.STOP"
        const val ACTION_RELOAD = "app.campussplit.RELOAD"
        private const val CHANNEL_ID = "campus_vpn"
        private const val NOTIFICATION_ID = 42
        private const val TAG = "CampusVpn"
    }
}

private object LibboxSetup {
    private val lock = Any()

    @Volatile
    private var ready = false

    fun ensure(context: android.content.Context) {
        if (ready) return
        synchronized(lock) {
            if (ready) return
            val base = context.filesDir
            val work = File(base, "work").apply { mkdirs() }
            context.cacheDir.mkdirs()
            runCatching { Libbox.setLocale("zh-CN") }
            val options = SetupOptions()
            options.basePath = base.absolutePath
            options.workingPath = work.absolutePath
            options.tempPath = context.cacheDir.absolutePath
            options.fixAndroidStack = true
            options.logMaxLines = 800
            options.debug = BuildConfig.DEBUG
            options.crashReportSource = "CampusSplit"
            options.appVersion = BuildConfig.VERSION_CODE.toString()
            options.appMarketingVersion = BuildConfig.VERSION_NAME
            options.platformMetadata = "{\"app\":\"campussplit\"}"
            Libbox.setup(options)
            ready = true
        }
    }
}
