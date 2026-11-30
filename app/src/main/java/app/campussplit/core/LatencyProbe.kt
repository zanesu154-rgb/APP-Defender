package app.campussplit.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

object LatencyProbe {
    suspend fun tcpPing(host: String, port: Int, timeoutMs: Int = 3000): Long = withContext(Dispatchers.IO) {
        require(host.isNotBlank())
        require(port in 1..65535)
        val started = System.nanoTime()
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), timeoutMs)
        }
        (System.nanoTime() - started) / 1_000_000L
    }
}
