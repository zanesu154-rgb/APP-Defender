package app.campussplit.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.URI
import java.net.URLDecoder
import java.util.Base64

object NodeCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val concrete = setOf(
        "socks",
        "http",
        "shadowsocks",
        "vmess",
        "vless",
        "trojan",
        "hysteria",
        "hysteria2",
        "tuic",
        "shadowtls",
        "anytls",
        "ssh",
        "wireguard",
    )

    fun parseImport(text: String): List<ParsedNode> {
        val trimmed = text.trim().removePrefix("\uFEFF")
        if (trimmed.isEmpty()) throw IllegalArgumentException("内容为空")
        val body = if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            trimmed
        } else if ("://" in trimmed) {
            trimmed
        } else {
            decodeBase64OrNull(trimmed.filter { !it.isWhitespace() }) ?: trimmed
        }
        val nodes = when {
            body.trim().startsWith("{") || body.trim().startsWith("[") -> parseJson(body.trim())
            else -> body.lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("//") }
                .map { parseLine(it) }
        }
        if (nodes.isEmpty()) throw IllegalArgumentException("没有解析到可用节点")
        return nodes.take(300)
    }

    fun parseLine(line: String): ParsedNode {
        val text = line.trim()
        val lower = text.substringBefore("://").lowercase()
        return when (lower) {
            "ss" -> parseShadowsocks(text)
            "vmess" -> parseVmess(text)
            "vless" -> parseVless(text)
            "trojan" -> parseTrojan(text)
            "socks", "socks5" -> parseUserPass(text, "socks", defaultPort = 1080)
            "http", "https" -> parseUserPass(text, "http", defaultPort = 8080)
            "wg", "wireguard" -> parseWireGuardUri(text)
            else -> throw IllegalArgumentException("不认识的分享链接：$lower")
        }
    }

    fun manual(
        protocol: String,
        name: String,
        server: String,
        port: Int,
        body: JsonObject,
        endpoint: Boolean,
    ): ParsedNode {
        require(server.isNotBlank()) { "服务器不能为空" }
        require(port in 1..65535) { "端口无效" }
        val label = name.ifBlank { "$protocol $server" }
        return ParsedNode(label, protocol, server.trim(), port, body, endpoint)
    }

    fun socks(server: String, port: Int, username: String, password: String): JsonObject = buildJsonObject {
        put("type", "socks")
        put("server", server.trim())
        put("server_port", port)
        put("version", "5")
        if (username.isNotBlank()) put("username", username)
        if (password.isNotBlank()) put("password", password)
    }

    fun http(server: String, port: Int, username: String, password: String): JsonObject = buildJsonObject {
        put("type", "http")
        put("server", server.trim())
        put("server_port", port)
        if (username.isNotBlank()) put("username", username)
        if (password.isNotBlank()) put("password", password)
    }

    fun shadowsocks(server: String, port: Int, method: String, password: String): JsonObject = buildJsonObject {
        put("type", "shadowsocks")
        put("server", server.trim())
        put("server_port", port)
        put("method", method.ifBlank { "aes-256-gcm" })
        put("password", password)
    }

    fun vmess(
        server: String,
        port: Int,
        uuid: String,
        alterId: Int,
        security: String,
        transport: String,
        path: String,
        host: String,
        tls: Boolean,
        sni: String,
        insecure: Boolean,
    ): JsonObject = buildJsonObject {
        put("type", "vmess")
        put("server", server.trim())
        put("server_port", port)
        put("uuid", uuid.trim())
        put("alter_id", alterId.coerceAtLeast(0))
        put("security", security.ifBlank { "auto" })
        tlsBlock(tls, sni.ifBlank { server }, insecure)
        transportBlock(transport, path, host)
    }

    fun vless(
        server: String,
        port: Int,
        uuid: String,
        flow: String,
        transport: String,
        path: String,
        host: String,
        tls: Boolean,
        sni: String,
        insecure: Boolean,
    ): JsonObject = buildJsonObject {
        put("type", "vless")
        put("server", server.trim())
        put("server_port", port)
        put("uuid", uuid.trim())
        if (flow.isNotBlank()) put("flow", flow.trim())
        tlsBlock(tls, sni.ifBlank { server }, insecure)
        transportBlock(transport, path, host)
    }

    fun trojan(
        server: String,
        port: Int,
        password: String,
        sni: String,
        insecure: Boolean,
        transport: String,
        path: String,
        host: String,
    ): JsonObject = buildJsonObject {
        put("type", "trojan")
        put("server", server.trim())
        put("server_port", port)
        put("password", password)
        tlsBlock(true, sni.ifBlank { server }, insecure)
        transportBlock(transport, path, host)
    }

    fun wireguard(
        server: String,
        port: Int,
        privateKey: String,
        peerPublicKey: String,
        preSharedKey: String,
        localAddress: String,
        mtu: Int,
    ): JsonObject = buildJsonObject {
        put("type", "wireguard")
        put("system", false)
        put("mtu", if (mtu in 1280..1500) mtu else 1280)
        put("address", buildJsonArray { add(JsonPrimitive(normalizeLocalAddress(localAddress))) })
        put("private_key", privateKey.trim())
        put("peers", buildJsonArray {
            add(buildJsonObject {
                put("address", server.trim())
                put("port", port)
                put("public_key", peerPublicKey.trim())
                if (preSharedKey.isNotBlank()) put("pre_shared_key", preSharedKey.trim())
                put("allowed_ips", buildJsonArray {
                    add(JsonPrimitive("0.0.0.0/0"))
                    add(JsonPrimitive("::/0"))
                })
                put("persistent_keepalive_interval", 25)
            })
        })
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.tlsBlock(enabled: Boolean, sni: String, insecure: Boolean) {
        if (!enabled) return
        put("tls", buildJsonObject {
            put("enabled", true)
            if (sni.isNotBlank()) put("server_name", sni.trim())
            if (insecure) put("insecure", true)
        })
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.transportBlock(transport: String, path: String, host: String) {
        if (transport != "ws") return
        put("transport", buildJsonObject {
            put("type", "ws")
            put("path", path.ifBlank { "/" })
            if (host.isNotBlank()) {
                put("headers", buildJsonObject { put("Host", host.trim()) })
            }
        })
    }

    private fun parseJson(text: String): List<ParsedNode> {
        val element = json.parseToJsonElement(text)
        val found = mutableListOf<ParsedNode>()
        when (element) {
            is JsonArray -> element.forEach { item ->
                (item as? JsonObject)?.let { asNode(it) }?.let(found::add)
            }
            is JsonObject -> {
                element["endpoints"]?.jsonArrayOrNull()?.forEach { item ->
                    (item as? JsonObject)?.let { asNode(it, forceEndpoint = true) }?.let(found::add)
                }
                element["outbounds"]?.jsonArrayOrNull()?.forEach { item ->
                    (item as? JsonObject)?.let { asNode(it) }?.let(found::add)
                }
                if (found.isEmpty()) asNode(element)?.let(found::add)
            }
            else -> Unit
        }
        if (found.isEmpty()) throw IllegalArgumentException("JSON 里没有可用的代理出站（直连、block、selector、urltest 会被忽略）")
        return found
    }

    private fun asNode(obj: JsonObject, forceEndpoint: Boolean = false): ParsedNode? {
        val type = obj.str("type") ?: return null
        if (type !in concrete) return null
        val endpoint = forceEndpoint || type == "wireguard"
        val body = if (type == "wireguard") normalizeWireGuard(obj) else obj
        val (server, port) = endpointOf(body, type)
        val name = obj.str("tag")?.takeIf { it.isNotBlank() && it != "proxy" } ?: "$type $server"
        return ParsedNode(name, type, server, port, body, endpoint)
    }

    private fun normalizeWireGuard(obj: JsonObject): JsonObject {
        if (obj["peers"] is JsonArray) {
            return buildJsonObject {
                obj.forEach { (key, value) ->
                    if (key == "system_interface" || key == "gso") return@forEach
                    put(key, value)
                }
                put("type", "wireguard")
                put("system", false)
                if ("address" !in obj && obj["local_address"] is JsonArray) {
                    put("address", obj["local_address"]!!)
                }
            }
        }
        val server = obj.str("server").orEmpty()
        val port = obj.int("server_port") ?: 51820
        return wireguard(
            server = server,
            port = port,
            privateKey = obj.str("private_key").orEmpty(),
            peerPublicKey = obj.str("peer_public_key").orEmpty(),
            preSharedKey = obj.str("pre_shared_key").orEmpty(),
            localAddress = obj["local_address"]?.jsonArrayOrNull()?.firstOrNull()?.primitive() ?: "10.7.0.2/32",
            mtu = obj.int("mtu") ?: 1280,
        )
    }

    private fun endpointOf(body: JsonObject, type: String): Pair<String, Int> {
        if (type == "wireguard") {
            val peer = body["peers"]?.jsonArrayOrNull()?.firstOrNull() as? JsonObject
            val server = peer?.str("address") ?: body.str("server").orEmpty()
            val port = peer?.int("port") ?: body.int("server_port") ?: 51820
            return server to port
        }
        return body.str("server").orEmpty() to (body.int("server_port") ?: 0)
    }

    private fun parseShadowsocks(link: String): ParsedNode {
        val main = link.removePrefix("ss://").substringBefore("#")
        val name = fragmentName(link, "Shadowsocks")
        val parts = if ("@" in main) {
            val user = decodeBase64OrNull(main.substringBefore("@"))
                ?: throw IllegalArgumentException("SS 链接无法解码")
            val userParts = user.split(":", limit = 2)
            if (userParts.size != 2) throw IllegalArgumentException("SS 用户信息无效")
            val hp = splitHostPort(main.substringAfter("@"))
            listOf(userParts[0], userParts[1], hp.first, hp.second.toString())
        } else {
            val decoded = decodeBase64OrNull(main) ?: throw IllegalArgumentException("SS 链接无法解码")
            val at = decoded.lastIndexOf('@')
            if (at <= 0) throw IllegalArgumentException("SS 链接格式无效")
            val userParts = decoded.substring(0, at).split(":", limit = 2)
            if (userParts.size != 2) throw IllegalArgumentException("SS 用户信息无效")
            val hp = splitHostPort(decoded.substring(at + 1))
            listOf(userParts[0], userParts[1], hp.first, hp.second.toString())
        }
        val method = parts[0]
        val password = parts[1]
        val host = parts[2]
        val port = parts[3].toInt()
        return ParsedNode(name, "shadowsocks", host, port, shadowsocks(host, port, method, password), false)
    }

    private fun parseVmess(link: String): ParsedNode {
        val decoded = decodeBase64OrNull(link.removePrefix("vmess://").substringBefore("#"))
            ?: throw IllegalArgumentException("VMess 链接无法解码")
        val obj = json.parseToJsonElement(decoded).jsonObject
        val server = obj.str("add") ?: throw IllegalArgumentException("VMess 缺少地址")
        val port = obj.str("port")?.toIntOrNull() ?: throw IllegalArgumentException("VMess 端口无效")
        val uuid = obj.str("id") ?: throw IllegalArgumentException("VMess 缺少 id")
        val name = obj.str("ps")?.takeIf { it.isNotBlank() } ?: "VMess $server"
        val net = obj.str("net") ?: "tcp"
        val body = vmess(
            server = server,
            port = port,
            uuid = uuid,
            alterId = obj.str("aid")?.toIntOrNull() ?: 0,
            security = obj.str("scy") ?: "auto",
            transport = if (net == "ws") "ws" else "tcp",
            path = obj.str("path").orEmpty(),
            host = obj.str("host").orEmpty(),
            tls = obj.str("tls") == "tls",
            sni = obj.str("sni").orEmpty().ifBlank { obj.str("host").orEmpty() },
            insecure = false,
        )
        return ParsedNode(name, "vmess", server, port, body, false)
    }

    private fun parseVless(link: String): ParsedNode {
        val uri = userUri(link)
        val params = query(link)
        val server = uri.host
        val port = uri.port
        val body = vless(
            server = server,
            port = port,
            uuid = uri.user,
            flow = params["flow"].orEmpty(),
            transport = if (params["type"] == "ws") "ws" else "tcp",
            path = params["path"].orEmpty(),
            host = params["host"].orEmpty(),
            tls = params["security"] == "tls" || params["security"] == "reality",
            sni = params["sni"].orEmpty(),
            insecure = params["allowInsecure"] == "1",
        )
        return ParsedNode(fragmentName(link, "VLESS $server"), "vless", server, port, body, false)
    }

    private fun parseTrojan(link: String): ParsedNode {
        val uri = userUri(link)
        val params = query(link)
        val body = trojan(
            server = uri.host,
            port = uri.port,
            password = uri.user,
            sni = params["sni"].orEmpty(),
            insecure = params["allowInsecure"] == "1",
            transport = if (params["type"] == "ws") "ws" else "tcp",
            path = params["path"].orEmpty(),
            host = params["host"].orEmpty(),
        )
        return ParsedNode(fragmentName(link, "Trojan ${uri.host}"), "trojan", uri.host, uri.port, body, false)
    }

    private fun parseUserPass(link: String, type: String, defaultPort: Int): ParsedNode {
        val withoutScheme = link.substringAfter("://")
        val name = fragmentName(link, type)
        val main = withoutScheme.substringBefore("#")
        val (userInfo, hostPort) = if ("@" in main) {
            main.substringBefore("@") to main.substringAfter("@")
        } else {
            "" to main
        }
        val hp = splitHostPort(hostPort.substringBefore("?"))
        val port = if (hp.second == -1) defaultPort else hp.second
        val user = URLDecoder.decode(userInfo.substringBefore(":"), Charsets.UTF_8)
        val pass = if (":" in userInfo) URLDecoder.decode(userInfo.substringAfter(":"), Charsets.UTF_8) else ""
        val body = if (type == "http") http(hp.first, port, user, pass) else socks(hp.first, port, user, pass)
        return ParsedNode(name, type, hp.first, port, body, false)
    }

    private fun parseWireGuardUri(link: String): ParsedNode {
        val uri = userUri(link)
        val params = query(link)
        val publicKey = params["publickey"] ?: params["public_key"]
            ?: throw IllegalArgumentException("WireGuard 链接缺少 publickey")
        val address = params["address"] ?: "10.7.0.2/32"
        val mtu = params["mtu"]?.toIntOrNull() ?: 1280
        val body = wireguard(
            server = uri.host,
            port = uri.port,
            privateKey = uri.user,
            peerPublicKey = publicKey,
            preSharedKey = params["psk"] ?: params["pre_shared_key"].orEmpty(),
            localAddress = address,
            mtu = mtu,
        )
        return ParsedNode(fragmentName(link, "WireGuard ${uri.host}"), "wireguard", uri.host, uri.port, body, true)
    }

    private data class UserUri(val user: String, val host: String, val port: Int)

    private fun userUri(link: String): UserUri {
        val noName = link.substringAfter("://").substringBefore("#")
        val main = noName.substringBefore("?")
        val user = URLDecoder.decode(main.substringBefore("@"), Charsets.UTF_8)
        if ("@" !in main) throw IllegalArgumentException("链接缺少用户信息")
        val hp = splitHostPort(main.substringAfter("@"))
        if (hp.second !in 1..65535) throw IllegalArgumentException("端口无效")
        return UserUri(user, hp.first, hp.second)
    }

    private fun query(link: String): Map<String, String> {
        val raw = link.substringBefore("#").substringAfter("?", "")
        if (raw.isEmpty()) return emptyMap()
        return raw.split("&").mapNotNull { part ->
            val key = part.substringBefore("=")
            if (key.isBlank()) return@mapNotNull null
            val value = URLDecoder.decode(part.substringAfter("=", ""), Charsets.UTF_8)
            key to value
        }.toMap()
    }

    private fun fragmentName(link: String, fallback: String): String {
        val raw = link.substringAfter("#", "")
        if (raw.isBlank()) return fallback
        return URLDecoder.decode(raw, Charsets.UTF_8).ifBlank { fallback }
    }

    private fun splitHostPort(hostPort: String): Pair<String, Int> {
        val text = hostPort.trim()
        if (text.startsWith("[")) {
            val end = text.indexOf(']')
            if (end < 0) throw IllegalArgumentException("IPv6 地址无效")
            val host = text.substring(1, end)
            val port = text.substring(end + 1).removePrefix(":").toIntOrNull() ?: -1
            return host to port
        }
        val colon = text.lastIndexOf(':')
        if (colon < 0) return text to -1
        val host = text.substring(0, colon)
        val port = text.substring(colon + 1).toIntOrNull() ?: -1
        return host to port
    }

    private fun decodeBase64OrNull(raw: String): String? {
        val cleaned = raw.trim()
        if (cleaned.length < 8) return null
        val pad = "=".repeat((4 - cleaned.length % 4) % 4)
        val text = cleaned + pad
        val bytes = runCatching { Base64.getUrlDecoder().decode(text) }.getOrNull()
            ?: runCatching { Base64.getDecoder().decode(text) }.getOrNull()
            ?: return null
        val decoded = runCatching { String(bytes, Charsets.UTF_8) }.getOrNull() ?: return null
        if (decoded.any { it.code == 0 }) return null
        return decoded
    }

    private fun normalizeLocalAddress(value: String): String {
        val text = value.trim().ifBlank { "10.7.0.2/32" }
        return if ("/" in text) text else "$text/32"
    }

    private fun JsonObject.str(key: String): String? = this[key]?.primitive()?.takeIf { it.isNotBlank() }

    private fun JsonObject.int(key: String): Int? = this[key]?.primitive()?.toIntOrNull()

    private fun kotlinx.serialization.json.JsonElement.jsonArrayOrNull(): JsonArray? = this as? JsonArray

    private fun kotlinx.serialization.json.JsonElement.primitive(): String? =
        (this as? JsonPrimitive)?.contentOrNull
}
