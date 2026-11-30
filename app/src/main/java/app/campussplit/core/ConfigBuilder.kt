package app.campussplit.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Builds a sing-box 1.14 config.
 *
 * Strict-proxy flows are routed only to outbound/endpoint tag "proxy".
 * There is no direct detour and no route rule that sends those flows to direct.
 * A down or timed-out proxy fails the dial (sing-box drops it). The block
 * outbound is present for explicit rejects and is not a silent direct fallback.
 * Campus domains are resolved by the Wi-Fi/DHCP DNS server, never fake-ip.
 */
object ConfigBuilder {
    const val TAG_DIRECT = "direct"
    const val TAG_PROXY = "proxy"
    const val TAG_BLOCK = "block"
    const val DNS_LOCAL = "local"
    const val DNS_REMOTE = "remote"

    private val printer = Json { prettyPrint = true }

    fun build(plan: SplitPlan): String {
        val root = buildJsonObject {
            put("log", buildJsonObject {
                put("level", "info")
                put("timestamp", true)
            })
            put("dns", dns(plan))
            put("inbounds", buildJsonArray { add(tunInbound()) })
            val proxy = sanitizeProxy(plan.proxyPiece)
            if (plan.proxyPiece.endpoint) {
                put("endpoints", buildJsonArray { add(proxy) })
                put("outbounds", buildJsonArray {
                    add(directOutbound())
                    add(blockOutbound())
                })
            } else {
                put("outbounds", buildJsonArray {
                    add(directOutbound())
                    add(blockOutbound())
                    add(proxy)
                })
            }
            put("route", route(plan))
        }
        return printer.encodeToString(JsonElement.serializer(), root)
    }

    private fun tunInbound(): JsonObject = buildJsonObject {
        put("type", "tun")
        put("tag", "tun-in")
        put("address", buildJsonArray {
            add(JsonPrimitive("172.19.0.1/30"))
            add(JsonPrimitive("fdfe:dcba:9876::1/126"))
        })
        put("mtu", 1500)
        put("auto_route", true)
        put("strict_route", true)
        put("stack", "mixed")
        put("dns_mode", "hijack")
    }

    private fun directOutbound(): JsonObject = buildJsonObject {
        put("type", "direct")
        put("tag", TAG_DIRECT)
    }

    private fun blockOutbound(): JsonObject = buildJsonObject {
        put("type", "block")
        put("tag", TAG_BLOCK)
    }

    private fun sanitizeProxy(piece: ProxyPiece): JsonObject {
        val body = piece.body
        val host = piece.serverHost
        return buildJsonObject {
            for ((key, value) in body) {
                if (key == "tag") continue
                if (key == "detour" && value.primitive() == TAG_DIRECT) continue
                if (!piece.endpoint && (key == "fallback" || key == "fallback_outbound")) continue
                if (key == "outbounds" && value is JsonArray) {
                    put(key, buildJsonArray {
                        value.forEach { item ->
                            if (item.primitive() != TAG_DIRECT) add(item)
                        }
                    })
                    continue
                }
                put(key, value)
            }
            put("tag", TAG_PROXY)
            if (!piece.endpoint) {
                if ("connect_timeout" !in body) put("connect_timeout", "8s")
                if (host.isNotBlank() && !isIp(host) && "domain_resolver" !in body) {
                    put("domain_resolver", DNS_LOCAL)
                }
            }
            if (piece.endpoint && body["system"] == null) put("system", false)
        }
    }

    private fun dns(plan: SplitPlan): JsonObject {
        val usable = plan.localDns.filter { usableDns(it) }
        return buildJsonObject {
            put("servers", buildJsonArray {
                add(localServer(usable.firstOrNull()))
                add(buildJsonObject {
                    put("type", "udp")
                    put("tag", DNS_REMOTE)
                    put("server", "1.1.1.1")
                    put("server_port", 53)
                    put("detour", TAG_PROXY)
                })
            })
            put("rules", buildJsonArray {
                domainDnsRules(plan.campus, DNS_LOCAL).forEach { add(it) }
                domainDnsRules(plan.proxy, DNS_REMOTE).forEach { add(it) }
            })
            put("final", if (plan.defaultPolicy == Policy.PROXY) DNS_REMOTE else DNS_LOCAL)
            put("strategy", "prefer_ipv4")
        }
    }

    private fun localServer(ip: String?): JsonObject = buildJsonObject {
        put("tag", DNS_LOCAL)
        put("detour", TAG_DIRECT)
        if (ip == null) {
            put("type", "dhcp")
        } else {
            put("type", "udp")
            put("server", ip)
            put("server_port", 53)
        }
    }

    private fun domainDnsRules(specs: List<DomainSpec>, server: String): List<JsonObject> {
        val suffixes = specs.filter { it.kind == DomainKind.SUFFIX }.map { it.value }.distinct()
        val domains = (
            suffixes.map { DomainRules.apex(it) } +
                specs.filter { it.kind == DomainKind.DOMAIN }.map { it.value }
            ).filter { it.isNotBlank() }.distinct()
        val rules = mutableListOf<JsonObject>()
        if (suffixes.isNotEmpty()) {
            rules += dnsRule(server) { put("domain_suffix", jsonStrings(suffixes)) }
        }
        if (domains.isNotEmpty()) {
            rules += dnsRule(server) { put("domain", jsonStrings(domains)) }
        }
        return rules
    }

    private fun dnsRule(server: String, match: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonObject =
        buildJsonObject {
            put("action", "route")
            put("server", server)
            match()
        }

    private fun route(plan: SplitPlan): JsonObject = buildJsonObject {
        put("rules", buildJsonArray {
            add(buildJsonObject { put("action", "sniff") })
            add(buildJsonObject {
                put("action", "hijack-dns")
                put("protocol", "dns")
            })
            routeRules(plan.campus, TAG_DIRECT).forEach { add(it) }
            if (plan.campusPackages.isNotEmpty()) {
                add(routeRule(TAG_DIRECT) { put("package_name", jsonStrings(plan.campusPackages)) })
            }
            if (plan.proxyPackages.isNotEmpty()) {
                add(routeRule(TAG_PROXY) { put("package_name", jsonStrings(plan.proxyPackages)) })
            }
            routeRules(plan.proxy, TAG_PROXY).forEach { add(it) }
        })
        put("final", if (plan.defaultPolicy == Policy.PROXY) TAG_PROXY else TAG_DIRECT)
        put("auto_detect_interface", true)
        put("find_process", true)
    }

    private fun routeRules(specs: List<DomainSpec>, outbound: String): List<JsonObject> {
        val rules = mutableListOf<JsonObject>()
        val suffixes = specs.filter { it.kind == DomainKind.SUFFIX }.map { it.value }.distinct()
        val domains = (
            suffixes.map { DomainRules.apex(it) } +
                specs.filter { it.kind == DomainKind.DOMAIN }.map { it.value }
            ).filter { it.isNotBlank() }.distinct()
        val cidrs = specs.filter { it.kind == DomainKind.CIDR }.map { it.value }.distinct()
        if (cidrs.isNotEmpty()) {
            rules += routeRule(outbound) { put("ip_cidr", jsonStrings(cidrs)) }
        }
        if (suffixes.isNotEmpty()) {
            rules += routeRule(outbound) { put("domain_suffix", jsonStrings(suffixes)) }
        }
        if (domains.isNotEmpty()) {
            rules += routeRule(outbound) { put("domain", jsonStrings(domains)) }
        }
        return rules
    }

    private fun routeRule(
        outbound: String,
        match: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit,
    ): JsonObject = buildJsonObject {
        put("action", "route")
        put("outbound", outbound)
        match()
    }

    private fun jsonStrings(values: List<String>): JsonArray = buildJsonArray {
        values.forEach { add(JsonPrimitive(it)) }
    }

    private fun usableDns(ip: String): Boolean {
        val value = ip.substringBefore("%").trim()
        if (value.isEmpty() || value == "0.0.0.0" || value == "::") return false
        if (value.startsWith("fe80", ignoreCase = true)) return false
        return true
    }

    private fun isIp(host: String): Boolean {
        if (":" in host) return true
        val parts = host.split(".")
        return parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }
    }

    private fun JsonElement.primitive(): String? =
        (this as? JsonPrimitive)?.contentOrNull
            ?: runCatching { jsonPrimitive.contentOrNull }.getOrNull()
}
