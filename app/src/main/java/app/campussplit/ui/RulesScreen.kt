package app.campussplit.ui

import android.widget.ImageView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.campussplit.core.Policy

@Composable
fun RulesScreen(model: MainViewModel, onApply: () -> Unit, modifier: Modifier = Modifier) {
    val rules by model.appRules.collectAsStateWithLifecycle()
    val domains by model.domainRules.collectAsStateWithLifecycle()
    val apps by model.apps.collectAsStateWithLifecycle()
    val hideSystem by model.hideSystemApps.collectAsStateWithLifecycle()
    val defaultPolicy by model.defaultPolicy.collectAsStateWithLifecycle()
    var editor by remember { mutableStateOf(Policy.CAMPUS) }
    var query by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }
    val context = LocalContext.current
    val selfPackage = context.packageName
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            context.contentResolver.openOutputStream(uri)?.use { it.write(model.exportJson().toByteArray()) }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText().orEmpty()
            model.importRules(text)
        }
    }
    val filtered = apps.filter { app ->
        (editor == Policy.CAMPUS || app.packageName != selfPackage) &&
            (!hideSystem || !app.system || app.packageName == selfPackage) &&
            (query.isBlank() || app.label.contains(query, true) || app.packageName.contains(query, true))
    }
    val visibleDomains = domains.filter { it.policy == editor.wire }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("分流规则", style = MaterialTheme.typography.headlineSmall)
                Button(onClick = { model.applyReadyPreset() }, modifier = Modifier.fillMaxWidth()) {
                    Text("下载即可用")
                }
                Text(
                    "写入中大校园网直连，以及需要境外网络的网站。只勾选本机已安装的应用，域名都会保存，之后可以改。",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("未命中流量", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (defaultPolicy == Policy.PROXY) {
                                "走代理。失败就丢弃，不会悄悄改走直连。"
                            } else {
                                "走校园网直连。"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    Switch(
                        checked = defaultPolicy == Policy.PROXY,
                        onCheckedChange = { checked ->
                            model.setDefaultPolicy(if (checked) Policy.PROXY else Policy.CAMPUS)
                        },
                    )
                }
                Text("正在编辑", style = MaterialTheme.typography.titleSmall)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = editor == Policy.CAMPUS,
                        onClick = { editor = Policy.CAMPUS },
                        shape = SegmentedButtonDefaults.itemShape(0, 2),
                    ) { Text("校园网直连") }
                    SegmentedButton(
                        selected = editor == Policy.PROXY,
                        onClick = { editor = Policy.PROXY },
                        shape = SegmentedButtonDefaults.itemShape(1, 2),
                    ) { Text("强制代理") }
                }
                Text(
                    if (editor == Policy.CAMPUS) {
                        "勾选的应用绕过隧道，走校园 Wi-Fi。下面的域名也直接走校园网。"
                    } else {
                        "这些应用和域名只走代理。节点超时或断开时丢弃连接，并记一条拦截回退。"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("搜索应用") },
                singleLine = true,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("隐藏系统应用", modifier = Modifier.weight(1f))
                Switch(checked = hideSystem, onCheckedChange = model::setHideSystemApps)
            }
            }
        }
        items(filtered, key = { it.packageName }) { app ->
            val checked = if (app.packageName == selfPackage) {
                editor == Policy.CAMPUS
            } else {
                rules.any { it.packageName == app.packageName && it.policy == editor.wire }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                AndroidView(
                    modifier = Modifier.size(36.dp),
                    factory = { ImageView(it) },
                    update = { view ->
                        view.setImageDrawable(runCatching { view.context.packageManager.getApplicationIcon(app.packageName) }.getOrNull())
                    },
                )
                Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                    Text(app.label, maxLines = 1)
                    Text(app.packageName, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
                Checkbox(
                    checked = checked,
                    enabled = app.packageName != selfPackage,
                    onCheckedChange = { model.toggleApp(app, editor) },
                )
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            HorizontalDivider()
            Text("域名 / URL / CIDR", style = MaterialTheme.typography.titleMedium)
            Text("可以继续增删。*.sysu.edu.cn 会匹配自身和子域名。URL 只取主机名。")
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("例如 *.sysu.edu.cn 或 10.0.0.0/8") },
                singleLine = true,
            )
            Button(onClick = {
                if (draft.isNotBlank()) {
                    model.addDomain(draft, editor)
                    draft = ""
                }
            }) { Text("添加") }
            }
        }
        items(visibleDomains, key = { it.id }) { rule ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(rule.raw, modifier = Modifier.weight(1f))
                IconButton(onClick = { model.deleteDomain(rule.id) }) {
                    Icon(Icons.Filled.Delete, contentDescription = "删除")
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { exportLauncher.launch("campussplit-rules.json") }) { Text("导出 JSON") }
                OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/*")) }) { Text("导入 JSON") }
            }
            Button(onClick = onApply, modifier = Modifier.fillMaxWidth()) { Text("应用并重载内核") }
            Text(
                "重载在同一个 VpnService 里 stop/start sing-box，不需要反复开关系统 VPN。本应用自身始终被排除，避免回环。",
                style = MaterialTheme.typography.bodySmall,
            )
            }
        }
    }
}
