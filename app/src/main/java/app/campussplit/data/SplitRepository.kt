package app.campussplit.data

import app.campussplit.core.DomainKind
import app.campussplit.core.DomainRules
import app.campussplit.core.DomainSpec
import app.campussplit.core.ParsedNode
import app.campussplit.core.Policy
import app.campussplit.core.ProxyPiece
import app.campussplit.core.SplitPlan
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.time.LocalDate

class SplitRepository(
    private val database: AppDatabase,
    private val settings: SettingsStore,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun appRules(): Flow<List<AppRuleEntity>> = database.appRules().observe()
    fun domainRules(): Flow<List<DomainRuleEntity>> = database.domainRules().observe()
    fun nodes(): Flow<List<NodeEntity>> = database.nodes().observe()
    fun defaultPolicy(): Flow<Policy> = settings.defaultPolicy
    fun hideSystemApps(): Flow<Boolean> = settings.hideSystemApps
    fun counters(day: String = today()): Flow<DailyCounterEntity?> = database.counters().observe(day)

    suspend fun setDefaultPolicy(policy: Policy) = settings.setDefaultPolicy(policy)
    suspend fun setHideSystemApps(hide: Boolean) = settings.setHideSystemApps(hide)

    suspend fun toggleApp(packageName: String, label: String, policy: Policy) {
        val existing = database.appRules().all().firstOrNull { it.packageName == packageName }
        if (existing?.policy == policy.wire) {
            database.appRules().delete(packageName)
        } else {
            database.appRules().upsert(AppRuleEntity(packageName, label, policy.wire))
        }
    }

    suspend fun addDomain(raw: String, policy: Policy): Boolean {
        val normalized = DomainRules.normalize(raw) ?: return false
        if (database.domainRules().find(raw.trim(), policy.wire) != null) return true
        val other = if (policy == Policy.CAMPUS) Policy.PROXY else Policy.CAMPUS
        database.domainRules().find(raw.trim(), other.wire)?.let { database.domainRules().delete(it.id) }
        database.domainRules().insert(
            DomainRuleEntity(
                raw = raw.trim(),
                kind = normalized.kind.name,
                value = normalized.value,
                policy = policy.wire,
            ),
        )
        return true
    }

    suspend fun addPreset(policy: Policy = Policy.CAMPUS) {
        DomainRules.campusPreset.forEach { addDomain(it, policy) }
    }

    suspend fun deleteDomain(id: Long) = database.domainRules().delete(id)

    fun exportRulesJson(rules: List<DomainRuleEntity>): String {
        val campus = rules.filter { it.policy == Policy.CAMPUS.wire }.map { it.raw }
        val proxy = rules.filter { it.policy == Policy.PROXY.wire }.map { it.raw }
        val root = buildString {
            append("{\n  \"campus\": [")
            append(campus.joinToString(",") { "\n    " + quote(it) })
            if (campus.isNotEmpty()) append("\n  ")
            append("],\n  \"proxy\": [")
            append(proxy.joinToString(",") { "\n    " + quote(it) })
            if (proxy.isNotEmpty()) append("\n  ")
            append("]\n}\n")
        }
        return root
    }

    suspend fun importRules(text: String) {
        val root = json.parseToJsonElement(text).jsonObject
        suspend fun load(key: String, policy: Policy) {
            val array = root[key] as? kotlinx.serialization.json.JsonArray ?: return
            array.forEach { element ->
                val raw = (element as? kotlinx.serialization.json.JsonPrimitive)?.content ?: return@forEach
                addDomain(raw, policy)
            }
        }
        load("campus", Policy.CAMPUS)
        load("proxy", Policy.PROXY)
    }

    suspend fun insertNodes(nodes: List<ParsedNode>): Int {
        var firstId: Long? = null
        nodes.forEach { node ->
            val id = database.nodes().insert(
                NodeEntity(
                    name = node.name,
                    protocol = node.protocol,
                    server = node.server,
                    port = node.port,
                    endpoint = node.endpoint,
                    configJson = node.body.toString(),
                    selected = false,
                ),
            )
            if (firstId == null) firstId = id
        }
        if (database.nodes().selected() == null && firstId != null) {
            selectNode(firstId)
        }
        return nodes.size
    }

    suspend fun selectNode(id: Long) {
        database.nodes().clearSelected()
        database.nodes().markSelected(id)
    }

    suspend fun deleteNode(id: Long) {
        val wasSelected = database.nodes().selected()?.id == id
        database.nodes().delete(id)
        if (wasSelected) {
            database.nodes().observe().first().firstOrNull()?.let { selectNode(it.id) }
        }
    }

    suspend fun addCounts(day: String, direct: Int, blocked: Int) {
        if (direct == 0 && blocked == 0) return
        val current = database.counters().get(day)
        database.counters().upsert(
            DailyCounterEntity(
                day = day,
                campusDirect = (current?.campusDirect ?: 0) + direct,
                blockedFallback = (current?.blockedFallback ?: 0) + blocked,
            ),
        )
    }

    suspend fun snapshot(localDns: List<String>): SplitPlan {
        val node = database.nodes().selected()
            ?: throw IllegalStateException("请先在「节点与日志」里添加并选择一个节点")
        val body = json.parseToJsonElement(node.configJson).jsonObject
        val apps = database.appRules().all()
        val domains = database.domainRules().all()
        return SplitPlan(
            defaultPolicy = settings.defaultPolicy.first(),
            campusPackages = apps.filter { it.policy == Policy.CAMPUS.wire }.map { it.packageName },
            proxyPackages = apps.filter { it.policy == Policy.PROXY.wire }.map { it.packageName },
            campus = domains.filter { it.policy == Policy.CAMPUS.wire }.map { it.toSpec() },
            proxy = domains.filter { it.policy == Policy.PROXY.wire }.map { it.toSpec() },
            proxyPiece = ProxyPiece(body, node.endpoint, node.server),
            localDns = localDns,
        )
    }

    private fun DomainRuleEntity.toSpec(): DomainSpec =
        DomainSpec(kind = DomainKind.valueOf(kind), value = value)

    private fun quote(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    companion object {
        fun today(): String = LocalDate.now().toString()
    }
}
