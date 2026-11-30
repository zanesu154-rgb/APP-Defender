package app.campussplit.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.campussplit.core.Policy
import app.campussplit.core.ShanlianSlot
import app.campussplit.vpn.NetworkProbe
import app.campussplit.vpn.VpnPhase
import app.campussplit.vpn.VpnRuntime
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    model: MainViewModel,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onOpenVpnSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val phase by VpnRuntime.phase.collectAsStateWithLifecycle()
    val error by VpnRuntime.error.collectAsStateWithLifecycle()
    val latency by VpnRuntime.latency.collectAsStateWithLifecycle()
    val ssid by NetworkProbe.ssid.collectAsStateWithLifecycle()
    val localIp by NetworkProbe.localIp.collectAsStateWithLifecycle()
    val counters by model.counters.collectAsStateWithLifecycle()
    val policy by model.defaultPolicy.collectAsStateWithLifecycle()
    val nodes by model.nodes.collectAsStateWithLifecycle()
    val selected = nodes.firstOrNull { it.selected }
    val context = LocalContext.current
    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        NetworkProbe.refresh()
    }
    LaunchedEffect(selected?.id) {
        while (true) {
            model.refreshLatency()
            delay(20_000)
        }
    }
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("校园网分流防泄漏助手", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(
            when (phase) {
                VpnPhase.Stopped -> "已断开"
                VpnPhase.Starting -> "正在连接"
                VpnPhase.Running -> "运行中"
                VpnPhase.Stopping -> "正在断开"
            },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Button(
            onClick = { if (phase == VpnPhase.Running || phase == VpnPhase.Starting) onStop() else onStart() },
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp),
        ) {
            Text(
                if (phase == VpnPhase.Running || phase == VpnPhase.Starting) "停止分流" else "启动分流",
                style = MaterialTheme.typography.titleLarge,
            )
        }
        if (!error.isNullOrBlank()) {
            Text(error!!, color = MaterialTheme.colorScheme.error)
        }
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("当前网络", style = MaterialTheme.typography.titleMedium)
                Text("Wi-Fi：$ssid")
                Text("本机 IP：$localIp")
                Text(
                    "节点：" + when {
                        selected == null -> "未选择"
                        ShanlianSlot.isIncomplete(selected.server, selected.port, selected.configJson) ->
                            "${selected.name}（待填写，不会自动连接）"
                        else -> selected.name
                    },
                )
                Text("代理延迟（TCPing）：$latency")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { model.refreshLatency() }) { Text("重新测延迟") }
                    if (ssid.startsWith("需要") &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) !=
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        OutlinedButton(onClick = {
                            locationPermission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                        }) { Text("读取 SSID") }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            StatCard(Modifier.weight(1f), "今日校园直连", (counters?.campusDirect ?: 0).toString())
            StatCard(Modifier.weight(1f), "今日拦截回退", (counters?.blockedFallback ?: 0).toString())
        }
        Text(
            "未命中流量默认：" + if (policy == Policy.PROXY) "走代理（锁死，失败即丢弃）" else "走校园网直连",
            style = MaterialTheme.typography.bodyMedium,
        )
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("始终开启 VPN", style = MaterialTheme.typography.titleMedium)
                Text("Android 只允许一个 VpnService。把本应用设为「始终开启的 VPN」后，系统会在开机和其他 VPN 退出时拉起 CampusSplit，避免校园流量漏到错误的出口。")
                OutlinedButton(onClick = onOpenVpnSettings, modifier = Modifier.fillMaxWidth()) {
                    Text("打开系统 VPN 设置")
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        if (Build.VERSION.SDK_INT >= 33) {
            Text("通知权限用于显示常驻分流状态。", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun StatCard(modifier: Modifier, title: String, value: String) {
    Card(modifier) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        }
    }
}
