package app.campussplit.core

data class PresetApp(
    val packageName: String,
    val label: String,
)

/**
 * Built-in split lists for 「下载即可用」.
 * Domain rules are saved even when the matching app is not installed.
 * App rows are applied only for packages present on the device.
 * This object has no proxy host, port, password, or subscription URL.
 */
object ReadyPreset {
    val campusDomains: List<String> = listOf(
        "sysu.edu.cn",
        "*.sysu.edu.cn",
    )

    val proxyDomains: List<String> = listOf(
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

    val proxyApps: List<PresetApp> = listOf(
        PresetApp("com.openai.chatgpt", "ChatGPT"),
        PresetApp("com.google.android.youtube", "YouTube"),
        PresetApp("com.google.android.gm", "Gmail"),
        PresetApp("com.google.android.googlequicksearchbox", "Google"),
        PresetApp("com.google.android.apps.maps", "Maps"),
        PresetApp("com.google.android.apps.bard", "Gemini"),
    )

    val campusApps: List<PresetApp> = listOf(
        PresetApp("com.tencent.mm", "微信"),
        PresetApp("com.tencent.mobileqq", "QQ"),
        PresetApp("com.tencent.tim", "TIM"),
        PresetApp("com.quark.browser", "夸克"),
        PresetApp("com.eg.android.AlipayGphone", "支付宝"),
        PresetApp("com.taobao.taobao", "淘宝"),
        PresetApp("com.jingdong.app.mall", "京东"),
        PresetApp("com.xunmeng.pinduoduo", "拼多多"),
        PresetApp("com.ss.android.ugc.aweme", "抖音"),
        PresetApp("tv.danmaku.bili", "哔哩哔哩"),
        PresetApp("com.netease.cloudmusic", "网易云音乐"),
        PresetApp("com.autonavi.minimap", "高德地图"),
        PresetApp("com.sankuai.meituan", "美团"),
        PresetApp("com.tencent.wework", "企业微信"),
    )
}

/** Suggested node slot. It stores no server, port, password, or share link. */
object ShanlianSlot {
    const val NAME = "闪连 · 台北"
    const val EMPTY_CONFIG = "{}"

    fun isIncomplete(server: String, port: Int, configJson: String): Boolean {
        if (server.isBlank() || port !in 1..65535) return true
        val trimmed = configJson.trim()
        return trimmed.isEmpty() || trimmed == EMPTY_CONFIG
    }
}
