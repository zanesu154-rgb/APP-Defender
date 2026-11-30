package app.campussplit.core

import java.net.URI

object DomainRules {
    data class Normalized(val kind: DomainKind, val value: String)

    val campusPreset: List<String> = listOf(
        "*.edu.cn",
        "*.ac.cn",
        "*.cernet.net",
        "*.cernet.edu.cn",
        "*.cstnet.cn",
        "10.0.0.0/8",
        "172.16.0.0/12",
        "192.168.0.0/16",
    )

    fun normalize(raw: String): Normalized? {
        val text = raw.trim()
        if (text.isEmpty() || text.any { it.isWhitespace() }) return null
        if ("://" in text) {
            val host = runCatching { URI(text).host }.getOrNull()?.trim().orEmpty()
            if (host.isEmpty()) return null
            return hostRule(host)
        }
        if ("/" in text) {
            return cidr(text)
        }
        if (looksLikeIp(text)) {
            val bits = if (":" in text) 128 else 32
            return Normalized(DomainKind.CIDR, "$text/$bits")
        }
        return hostRule(text)
    }

    fun apex(suffixValue: String): String = suffixValue.trim().removePrefix(".")

    private fun hostRule(host: String): Normalized? {
        val cleaned = host.trim().trimEnd('.').lowercase()
        if (cleaned.isEmpty() || cleaned.contains('/')) return null
        val suffix = when {
            cleaned.startsWith("*.") -> cleaned.removePrefix("*")
            cleaned.startsWith(".") -> cleaned
            else -> ".$cleaned"
        }
        if (suffix.removePrefix(".").isEmpty() || ".." in suffix) return null
        return Normalized(DomainKind.SUFFIX, suffix)
    }

    private fun cidr(text: String): Normalized? {
        val parts = text.split("/")
        if (parts.size != 2) return null
        val prefix = parts[1].toIntOrNull() ?: return null
        val ip = parts[0]
        val ok = if (":" in ip) prefix in 0..128 else looksLikeIp(ip) && prefix in 0..32
        if (!ok) return null
        return Normalized(DomainKind.CIDR, text)
    }

    private fun looksLikeIp(text: String): Boolean {
        if (":" in text) return text.count { it == ':' } >= 2
        val parts = text.split(".")
        if (parts.size != 4) return false
        return parts.all { octet ->
            val n = octet.toIntOrNull() ?: return false
            n in 0..255 && (octet.length == 1 || !octet.startsWith("0"))
        }
    }
}
