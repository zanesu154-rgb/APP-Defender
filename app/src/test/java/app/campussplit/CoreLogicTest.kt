package app.campussplit

import app.campussplit.core.ConfigBuilder
import app.campussplit.core.DomainKind
import app.campussplit.core.DomainRules
import app.campussplit.core.DomainSpec
import app.campussplit.core.NodeCodec
import app.campussplit.core.Policy
import app.campussplit.core.ProxyPiece
import app.campussplit.core.ReadyPreset
import app.campussplit.core.ShanlianSlot
import app.campussplit.core.SplitPlan
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class CoreLogicTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun readyPresetHasCampusAndForeignRulesWithoutSecrets() {
        assertTrue(ReadyPreset.campusDomains.containsAll(listOf("sysu.edu.cn", "*.sysu.edu.cn")))
        assertEquals(".sysu.edu.cn", DomainRules.normalize("*.sysu.edu.cn")?.value)
        assertEquals(".sysu.edu.cn", DomainRules.normalize("sysu.edu.cn")?.value)
        val requiredProxy = listOf(
            "chat.openai.com",
            "chatgpt.com",
            "openai.com",
            "oaistatic.com",
            "oaiusercontent.com",
            "google.com",
            "google.com.hk",
            "gstatic.com",
            "googleapis.com",
            "gmail.com",
            "youtube.com",
            "youtu.be",
            "googlevideo.com",
            "ggpht.com",
            "googleusercontent.com",
            "github.com",
            "twitter.com",
            "x.com",
            "t.co",
            "facebook.com",
            "instagram.com",
            "whatsapp.com",
            "telegram.org",
            "t.me",
            "wikipedia.org",
            "netflix.com",
            "disneyplus.com",
        )
        assertTrue(ReadyPreset.proxyDomains.containsAll(requiredProxy))
        assertEquals(
            setOf(
                "com.openai.chatgpt",
                "com.google.android.youtube",
                "com.google.android.gm",
                "com.google.android.googlequicksearchbox",
                "com.google.android.apps.maps",
                "com.google.android.apps.bard",
            ),
            ReadyPreset.proxyApps.map { it.packageName }.toSet(),
        )
        assertTrue(ReadyPreset.campusApps.any { it.packageName == "com.tencent.mm" })
        assertTrue(ReadyPreset.campusApps.any { it.packageName == "com.quark.browser" })
        val joined = (ReadyPreset.campusDomains + ReadyPreset.proxyDomains).joinToString(" ")
        assertFalse(joined.contains("://"))
        assertFalse(joined.any { it == ':' })
        assertEquals("闪连 · 台北", ShanlianSlot.NAME)
        assertEquals("{}", ShanlianSlot.EMPTY_CONFIG)
        assertTrue(ShanlianSlot.isIncomplete("", 0, "{}"))
        assertFalse(ShanlianSlot.isIncomplete("203.0.113.8", 443, """{"type":"socks"}"""))
    }

    @Test
    fun normalizesCampusPatterns() {
        assertEquals(DomainKind.SUFFIX, DomainRules.normalize("*.edu.cn")?.kind)
        assertEquals(".edu.cn", DomainRules.normalize("*.edu.cn")?.value)
        assertEquals("a.edu.cn", DomainRules.normalize("https://a.edu.cn/portal")?.let { DomainRules.apex(it.value) })
        assertEquals("10.0.0.0/8", DomainRules.normalize("10.0.0.0/8")?.value)
        assertEquals(DomainKind.CIDR, DomainRules.normalize("1.2.3.4")?.kind)
    }

    @Test
    fun strictProxyDoesNotFallBackToDirect() {
        val plan = SplitPlan(
            defaultPolicy = Policy.PROXY,
            campusPackages = listOf("com.campus.portal"),
            proxyPackages = listOf("com.example.browser"),
            campus = listOf(DomainSpec(DomainKind.SUFFIX, ".edu.cn")),
            proxy = listOf(DomainSpec(DomainKind.SUFFIX, ".blocked.example")),
            proxyPiece = ProxyPiece(
                body = NodeCodec.shadowsocks("node.example", 8388, "aes-256-gcm", "secret").also {
                    // detour direct must be stripped
                },
                endpoint = false,
                serverHost = "node.example",
            ),
            localDns = listOf("10.1.1.1"),
        )
        val withDetour = plan.copy(
            proxyPiece = plan.proxyPiece.copy(
                body = kotlinx.serialization.json.buildJsonObject {
                    plan.proxyPiece.body.forEach { (k, v) -> put(k, v) }
                    put("detour", "direct")
                },
            ),
        )
        val text = ConfigBuilder.build(withDetour)
        assertFalse(text.contains("fakeip"))
        val root = json.parseToJsonElement(text).jsonObject
        val route = root["route"]!!.jsonObject
        assertEquals("proxy", route["final"]!!.jsonPrimitive.content)
        val rules = route["rules"]!!.jsonArray.map { it.jsonObject }
        val proxyPackage = rules.first { it["package_name"]?.toString()?.contains("com.example.browser") == true }
        assertEquals("proxy", proxyPackage["outbound"]!!.jsonPrimitive.content)
        val proxyDomain = rules.first { it["domain_suffix"]?.toString()?.contains(".blocked.example") == true }
        assertEquals("proxy", proxyDomain["outbound"]!!.jsonPrimitive.content)
        val campusDomain = rules.first { it["domain_suffix"]?.toString()?.contains(".edu.cn") == true }
        assertEquals("direct", campusDomain["outbound"]!!.jsonPrimitive.content)
        val proxyOutbound = root["outbounds"]!!.jsonArray.map { it.jsonObject }.first { it["tag"]!!.jsonPrimitive.content == "proxy" }
        assertNull(proxyOutbound["detour"])
        assertEquals("local", proxyOutbound["domain_resolver"]!!.jsonPrimitive.content)
        assertEquals("8s", proxyOutbound["connect_timeout"]!!.jsonPrimitive.content)
        val dns = root["dns"]!!.jsonObject
        assertEquals("remote", dns["final"]!!.jsonPrimitive.content)
        val local = dns["servers"]!!.jsonArray.map { it.jsonObject }.first { it["tag"]!!.jsonPrimitive.content == "local" }
        assertEquals("10.1.1.1", local["server"]!!.jsonPrimitive.content)
        assertEquals("direct", local["detour"]!!.jsonPrimitive.content)
        assertTrue(root["outbounds"]!!.jsonArray.any { it.jsonObject["tag"]!!.jsonPrimitive.content == "block" })
    }

    @Test
    fun parsesShareLinksAndIgnoresDirectFallbackGroup() {
        val user = Base64.getUrlEncoder().withoutPadding().encodeToString("aes-256-gcm:secret".toByteArray())
        val ss = NodeCodec.parseLine("ss://$user@203.0.113.8:8388#campus")
        assertEquals("shadowsocks", ss.protocol)
        assertEquals("203.0.113.8", ss.server)
        assertEquals(8388, ss.port)
        assertEquals("campus", ss.name)

        val full = """
            {
              "outbounds": [
                {"type": "direct", "tag": "direct"},
                {"type": "shadowsocks", "tag": "node-a", "server": "203.0.113.9", "server_port": 8443, "method": "aes-256-gcm", "password": "pw"},
                {"type": "urltest", "tag": "auto", "outbounds": ["node-a", "direct"]}
              ]
            }
        """.trimIndent()
        val imported = NodeCodec.parseImport(full)
        assertEquals(1, imported.size)
        assertEquals("shadowsocks", imported[0].protocol)
        assertFalse(imported[0].endpoint)
    }

    @Test
    fun wireguardBecomesEndpoint() {
        val legacy = """
            {"type":"wireguard","tag":"wg","server":"203.0.113.10","server_port":51820,"private_key":"abc","peer_public_key":"def","local_address":["10.7.0.2/32"]}
        """.trimIndent()
        val node = NodeCodec.parseImport(legacy).single()
        assertTrue(node.endpoint)
        assertEquals("203.0.113.10", node.server)
        assertEquals(51820, node.port)
        assertTrue(node.body.containsKey("peers"))
        val plan = SplitPlan(
            defaultPolicy = Policy.CAMPUS,
            campusPackages = emptyList(),
            proxyPackages = emptyList(),
            campus = emptyList(),
            proxy = emptyList(),
            proxyPiece = ProxyPiece(node.body, true, node.server),
            localDns = emptyList(),
        )
        val root = json.parseToJsonElement(ConfigBuilder.build(plan)).jsonObject
        assertEquals("direct", root["route"]!!.jsonObject["final"]!!.jsonPrimitive.content)
        assertEquals("wireguard", root["endpoints"]!!.jsonArray.first().jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("local", root["dns"]!!.jsonObject["final"]!!.jsonPrimitive.content)
        val local = root["dns"]!!.jsonObject["servers"]!!.jsonArray.first().jsonObject
        assertEquals("dhcp", local["type"]!!.jsonPrimitive.content)
    }
}
