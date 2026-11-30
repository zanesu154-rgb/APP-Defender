package app.campussplit.ui

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.campussplit.CampusApp
import app.campussplit.core.LatencyProbe
import app.campussplit.core.NodeCodec
import app.campussplit.core.ParsedNode
import app.campussplit.core.Policy
import app.campussplit.data.AppRuleEntity
import app.campussplit.data.DailyCounterEntity
import app.campussplit.data.DomainRuleEntity
import app.campussplit.data.NodeEntity
import app.campussplit.data.SplitRepository
import app.campussplit.vpn.VpnRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

data class InstalledApp(
    val packageName: String,
    val label: String,
    val system: Boolean,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = (application as CampusApp).repository
    private val json = Json { ignoreUnknownKeys = true }
    private val messages = MutableSharedFlow<String>(extraBufferCapacity = 4)

    val appRules = repository.appRules().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val domainRules = repository.domainRules().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val nodes = repository.nodes().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val defaultPolicy = repository.defaultPolicy().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Policy.PROXY)
    val hideSystemApps = repository.hideSystemApps().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)
    val counters: StateFlow<DailyCounterEntity?> = repository.counters()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _apps = kotlinx.coroutines.flow.MutableStateFlow<List<InstalledApp>>(emptyList())
    val apps: StateFlow<List<InstalledApp>> = _apps

    val uiMessages = messages

    init {
        refreshApps()
    }

    fun refreshApps() {
        viewModelScope.launch(Dispatchers.IO) {
            val pm = getApplication<Application>().packageManager
            val installed = pm.getInstalledApplications(PackageManager.GET_META_DATA)
                .map { info ->
                    InstalledApp(
                        packageName = info.packageName,
                        label = info.loadLabel(pm).toString(),
                        system = info.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                    )
                }
                .sortedWith(compareBy({ it.label.lowercase() }, { it.packageName }))
            _apps.value = installed
        }
    }

    fun flash(text: String) {
        messages.tryEmit(text)
    }

    fun setDefaultPolicy(policy: Policy) {
        viewModelScope.launch { repository.setDefaultPolicy(policy) }
    }

    fun setHideSystemApps(hide: Boolean) {
        viewModelScope.launch { repository.setHideSystemApps(hide) }
    }

    fun toggleApp(app: InstalledApp, policy: Policy) {
        viewModelScope.launch { repository.toggleApp(app.packageName, app.label, policy) }
    }

    fun addDomain(raw: String, policy: Policy) {
        viewModelScope.launch {
            val ok = repository.addDomain(raw, policy)
            flash(if (ok) "已添加规则" else "无法识别，请输入域名、URL 或 CIDR")
        }
    }

    fun addPreset() {
        viewModelScope.launch {
            repository.addPreset(Policy.CAMPUS)
            flash("已填入校园网预设，可继续编辑或删除")
        }
    }

    fun deleteDomain(id: Long) {
        viewModelScope.launch { repository.deleteDomain(id) }
    }

    fun exportJson(): String = repository.exportRulesJson(domainRules.value)

    fun importRules(text: String) {
        viewModelScope.launch {
            runCatching { repository.importRules(text) }
                .onSuccess { flash("规则已导入") }
                .onFailure { flash(it.message ?: "导入失败") }
        }
    }

    fun importNodes(text: String) {
        viewModelScope.launch {
            runCatching {
                val parsed = NodeCodec.parseImport(text)
                repository.insertNodes(parsed)
                parsed.size
            }.onSuccess { flash("导入 $it 个节点") }
                .onFailure { flash(it.message ?: "节点导入失败") }
        }
    }

    fun saveNode(node: ParsedNode) {
        viewModelScope.launch {
            runCatching { repository.insertNodes(listOf(node)) }
                .onSuccess { flash("节点已保存") }
                .onFailure { flash(it.message ?: "保存失败") }
        }
    }

    fun selectNode(id: Long) {
        viewModelScope.launch { repository.selectNode(id) }
    }

    fun deleteNode(id: Long) {
        viewModelScope.launch { repository.deleteNode(id) }
    }

    fun selectedNode(): NodeEntity? = nodes.value.firstOrNull { it.selected }

    fun refreshLatency() {
        val node = selectedNode()
        if (node == null || node.server.isBlank() || node.port !in 1..65535) {
            VpnRuntime.setLatency("未选择节点")
            return
        }
        viewModelScope.launch {
            VpnRuntime.setLatency("测试中")
            val label = runCatching { LatencyProbe.tcpPing(node.server, node.port) }
                .fold(onSuccess = { "$it ms" }, onFailure = { "超时" })
            VpnRuntime.setLatency(label)
        }
    }

    fun nodeBody(entity: NodeEntity) = runCatching { json.parseToJsonElement(entity.configJson).jsonObject }.getOrNull()
}
