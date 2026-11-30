package app.campussplit.vpn

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class VpnPhase {
    Stopped,
    Starting,
    Running,
    Stopping,
}

enum class HitKind {
    DIRECT,
    PROXY,
    BLOCKED,
}

data class TrafficEvent(
    val timeMillis: Long,
    val packageName: String,
    val destination: String,
    val hit: HitKind,
)

object VpnRuntime {
    private const val MAX_EVENTS = 200
    private val lock = Any()
    private val buffer = ArrayDeque<TrafficEvent>()
    private val seenConnections = LinkedHashSet<String>()
    private var lastBlockKey = ""
    private var lastBlockAt = 0L

    private val _events = MutableStateFlow<List<TrafficEvent>>(emptyList())
    val events: StateFlow<List<TrafficEvent>> = _events.asStateFlow()

    private val _phase = MutableStateFlow(VpnPhase.Stopped)
    val phase: StateFlow<VpnPhase> = _phase.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _latency = MutableStateFlow<String>("未测试")
    val latency: StateFlow<String> = _latency.asStateFlow()

    var onDirect: (() -> Unit)? = null
    var onBlocked: (() -> Unit)? = null

    fun setPhase(phase: VpnPhase) {
        _phase.value = phase
        if (phase == VpnPhase.Running) _error.value = null
    }

    fun setError(message: String?) {
        _error.value = message
    }

    fun setLatency(label: String) {
        _latency.value = label
    }

    fun recordConnection(id: String, packageName: String, destination: String, outbound: String) {
        if (outbound.isBlank() || destination.isBlank()) return
        synchronized(lock) {
            if (!seenConnections.add(id)) return
            if (seenConnections.size > 800) {
                val drop = seenConnections.take(200)
                drop.forEach { seenConnections.remove(it) }
            }
        }
        val hit = when (outbound) {
            "direct" -> HitKind.DIRECT
            "block" -> HitKind.BLOCKED
            else -> HitKind.PROXY
        }
        push(TrafficEvent(System.currentTimeMillis(), packageName.ifBlank { "—" }, destination, hit))
        when (hit) {
            HitKind.DIRECT -> onDirect?.invoke()
            HitKind.BLOCKED -> onBlocked?.invoke()
            HitKind.PROXY -> Unit
        }
    }

    fun recordProxyFailure(message: String) {
        val now = System.currentTimeMillis()
        val key = message.take(180)
        synchronized(lock) {
            if (key == lastBlockKey && now - lastBlockAt < 1000L) return
            lastBlockKey = key
            lastBlockAt = now
        }
        val dest = Regex("""to (\S+)""").find(message)?.groupValues?.getOrNull(1) ?: "代理节点不可用"
        push(TrafficEvent(now, "内核", dest, HitKind.BLOCKED))
        onBlocked?.invoke()
    }

    fun isProxyFailure(message: String): Boolean {
        if ("[proxy]" !in message && "outbound/proxy" !in message) return false
        val lower = message.lowercase()
        return listOf(
            "timeout",
            "refused",
            "unreachable",
            "reset by",
            "no route",
            "i/o timeout",
            "closed pipe",
            "network is unreachable",
            "connection refused",
        ).any { it in lower }
    }

    private fun push(event: TrafficEvent) {
        synchronized(lock) {
            buffer.addFirst(event)
            while (buffer.size > MAX_EVENTS) buffer.removeLast()
            _events.value = buffer.toList()
        }
    }
}
