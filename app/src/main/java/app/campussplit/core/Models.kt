package app.campussplit.core

import kotlinx.serialization.json.JsonObject

enum class Policy {
    CAMPUS,
    PROXY,
    ;

    val wire: String
        get() = if (this == CAMPUS) "campus" else "proxy"

    companion object {
        fun fromWire(value: String?): Policy =
            if (value == "campus") CAMPUS else PROXY
    }
}

enum class DomainKind {
    DOMAIN,
    SUFFIX,
    CIDR,
}

data class DomainSpec(
    val kind: DomainKind,
    val value: String,
)

data class ProxyPiece(
    val body: JsonObject,
    val endpoint: Boolean,
    val serverHost: String,
)

data class SplitPlan(
    val defaultPolicy: Policy,
    val campusPackages: List<String>,
    val proxyPackages: List<String>,
    val campus: List<DomainSpec>,
    val proxy: List<DomainSpec>,
    val proxyPiece: ProxyPiece,
    val localDns: List<String>,
)

data class ParsedNode(
    val name: String,
    val protocol: String,
    val server: String,
    val port: Int,
    val body: JsonObject,
    val endpoint: Boolean,
)
