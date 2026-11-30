package app.campussplit.ui

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.campussplit.core.NodeCodec
import app.campussplit.core.ShanlianSlot
import app.campussplit.core.ParsedNode
import app.campussplit.vpn.HitKind
import app.campussplit.vpn.VpnRuntime
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class ProtocolForm(val label: String, val wire: String) {
    SOCKS5("SOCKS5", "socks"),
    HTTP("HTTP", "http"),
    SHADOWSOCKS("Shadowsocks", "shadowsocks"),
    VMESS("VMess", "vmess"),
    VLESS("VLESS", "vless"),
    TROJAN("Trojan", "trojan"),
    WIREGUARD("WireGuard", "wireguard"),
    RAW("sing-box JSON", "raw"),
}

@Composable
fun NodesScreen(model: MainViewModel, modifier: Modifier = Modifier) {
    val nodes by model.nodes.collectAsStateWithLifecycle()
    val logs by VpnRuntime.events.collectAsStateWithLifecycle()
    var showEditor by remember { mutableStateOf(false) }
    var paste by remember { mutableStateOf("") }
    val context = LocalContext.current
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("节点与日志", style = MaterialTheme.typography.headlineSmall)
                Text("严格代理只走你填好的节点，失败不会回退直连。建议位「闪连 · 台北」没有预填服务器。")
                Button(onClick = { showEditor = true }, modifier = Modifier.fillMaxWidth()) { Text("手动添加节点") }
                OutlinedTextField(
                    value = paste,
                    onValueChange = { paste = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
                    label = { Text("粘贴分享链接、订阅或 sing-box JSON") },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        if (paste.isNotBlank()) {
                            model.importNodes(paste)
                            paste = ""
                        }
                    }) { Text("导入") }
                    OutlinedButton(onClick = {
                        val text = context.getSystemService(ClipboardManager::class.java)
                            ?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                        if (text.isBlank()) model.flash("剪贴板是空的") else paste = text
                    }) { Text("从剪贴板粘贴") }
                }
            }
        }
        if (nodes.isEmpty()) {
            item { Text("还没有节点。") }
        }
        items(nodes, key = { it.id }) { node ->
            val incomplete = ShanlianSlot.isIncomplete(node.server, node.port, node.configJson)
            if (incomplete) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = node.selected, onClick = { model.selectNode(node.id) })
                            Column(Modifier.weight(1f)) {
                                Text(node.name, style = MaterialTheme.typography.titleMedium)
                                Text("待填写主机、端口和协议", style = MaterialTheme.typography.bodySmall)
                            }
                            IconButton(onClick = { model.deleteNode(node.id) }) {
                                Icon(Icons.Filled.Delete, contentDescription = "删除节点")
                            }
                        }
                        Text(
                            "建议先用这个位置。本应用是手机上的唯一 VPN，不能和闪连同时开。这里没有预填服务器：把闪连或 sing-box 分享链接贴到上面，或手动添加主机、端口和协议。这个条目不会自己连上。",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    RadioButton(selected = node.selected, onClick = { model.selectNode(node.id) })
                    Column(Modifier.weight(1f)) {
                        Text(node.name)
                        Text(
                            "${node.protocol}  ${node.server}:${node.port}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    IconButton(onClick = { model.deleteNode(node.id) }) {
                        Icon(Icons.Filled.Delete, contentDescription = "删除节点")
                    }
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text("最近请求", style = MaterialTheme.typography.titleMedium)
                Text("时间、来源应用、目标、命中类型。进程重启后日志清空，今日计数会保留。")
            }
        }
        if (logs.isEmpty()) {
            item { Text("启动后，这里显示最近的连接。") }
        }
        items(logs, key = { "${it.timeMillis}-${it.destination}-${it.hit}" }) { event ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text(formatTime(event.timeMillis), style = MaterialTheme.typography.labelMedium)
                        Text(
                            when (event.hit) {
                                HitKind.DIRECT -> "直连"
                                HitKind.PROXY -> "代理"
                                HitKind.BLOCKED -> "已拦截回退"
                            },
                            color = when (event.hit) {
                                HitKind.DIRECT -> MaterialTheme.colorScheme.primary
                                HitKind.PROXY -> MaterialTheme.colorScheme.secondary
                                HitKind.BLOCKED -> MaterialTheme.colorScheme.error
                            },
                            fontFamily = FontFamily.SansSerif,
                        )
                    }
                    Text(event.packageName, style = MaterialTheme.typography.bodyMedium)
                    Text(event.destination, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    if (showEditor) {
        NodeEditor(
            onDismiss = { showEditor = false },
            onSave = {
                model.saveNode(it)
                showEditor = false
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NodeEditor(onDismiss: () -> Unit, onSave: (ParsedNode) -> Unit) {
    var protocol by remember { mutableStateOf(ProtocolForm.SOCKS5) }
    var menu by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var server by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("443") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var method by remember { mutableStateOf("aes-256-gcm") }
    var uuid by remember { mutableStateOf("") }
    var alterId by remember { mutableStateOf("0") }
    var security by remember { mutableStateOf("auto") }
    var flow by remember { mutableStateOf("") }
    var transport by remember { mutableStateOf("tcp") }
    var path by remember { mutableStateOf("/") }
    var host by remember { mutableStateOf("") }
    var sni by remember { mutableStateOf("") }
    var tls by remember { mutableStateOf(false) }
    var insecure by remember { mutableStateOf(false) }
    var privateKey by remember { mutableStateOf("") }
    var peerKey by remember { mutableStateOf("") }
    var psk by remember { mutableStateOf("") }
    var localAddress by remember { mutableStateOf("10.7.0.2/32") }
    var mtu by remember { mutableStateOf("1280") }
    var raw by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                runCatching {
                    val portNumber = port.toInt()
                    val node = when (protocol) {
                        ProtocolForm.SOCKS5 -> NodeCodec.manual(
                            "socks", name, server, portNumber,
                            NodeCodec.socks(server, portNumber, username, password), false,
                        )
                        ProtocolForm.HTTP -> NodeCodec.manual(
                            "http", name, server, portNumber,
                            NodeCodec.http(server, portNumber, username, password), false,
                        )
                        ProtocolForm.SHADOWSOCKS -> NodeCodec.manual(
                            "shadowsocks", name, server, portNumber,
                            NodeCodec.shadowsocks(server, portNumber, method, password), false,
                        )
                        ProtocolForm.VMESS -> NodeCodec.manual(
                            "vmess", name, server, portNumber,
                            NodeCodec.vmess(server, portNumber, uuid, alterId.toIntOrNull() ?: 0, security, transport, path, host, tls, sni, insecure),
                            false,
                        )
                        ProtocolForm.VLESS -> NodeCodec.manual(
                            "vless", name, server, portNumber,
                            NodeCodec.vless(server, portNumber, uuid, flow, transport, path, host, tls, sni, insecure),
                            false,
                        )
                        ProtocolForm.TROJAN -> NodeCodec.manual(
                            "trojan", name, server, portNumber,
                            NodeCodec.trojan(server, portNumber, password, sni, insecure, transport, path, host),
                            false,
                        )
                        ProtocolForm.WIREGUARD -> NodeCodec.manual(
                            "wireguard", name, server, portNumber,
                            NodeCodec.wireguard(server, portNumber, privateKey, peerKey, psk, localAddress, mtu.toIntOrNull() ?: 1280),
                            true,
                        )
                        ProtocolForm.RAW -> NodeCodec.parseImport(raw).first()
                    }
                    onSave(node)
                }.onFailure { error = it.message ?: "无法保存" }
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        title = { Text("添加节点") },
        text = {
            Column(
                Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ExposedDropdownMenuBox(expanded = menu, onExpandedChange = { menu = it }) {
                    OutlinedTextField(
                        value = protocol.label,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("协议") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(menu) },
                        modifier = Modifier.menuAnchor().fillMaxWidth(),
                    )
                    ExposedDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        ProtocolForm.entries.forEach { item ->
                            DropdownMenuItem(
                                text = { Text(item.label) },
                                onClick = {
                                    protocol = item
                                    menu = false
                                    if (item == ProtocolForm.TROJAN || item == ProtocolForm.VLESS) tls = true
                                },
                            )
                        }
                    }
                }
                if (protocol != ProtocolForm.RAW) {
                    Field("名称（可空）", name) { name = it }
                    Field("服务器", server) { server = it }
                    Field("端口", port) { port = it }
                }
                when (protocol) {
                    ProtocolForm.SOCKS5, ProtocolForm.HTTP -> {
                        Field("用户名", username) { username = it }
                        Field("密码", password) { password = it }
                    }
                    ProtocolForm.SHADOWSOCKS -> {
                        Field("加密", method) { method = it }
                        Field("密码", password) { password = it }
                    }
                    ProtocolForm.VMESS, ProtocolForm.VLESS -> {
                        Field("UUID", uuid) { uuid = it }
                        if (protocol == ProtocolForm.VMESS) {
                            Field("alterId", alterId) { alterId = it }
                            Field("security", security) { security = it }
                        } else {
                            Field("flow（可空）", flow) { flow = it }
                        }
                        Field("传输 tcp 或 ws", transport) { transport = it }
                        Field("WS 路径", path) { path = it }
                        Field("WS Host", host) { host = it }
                        TlsRow(tls, insecure, onTls = { tls = it }, onInsecure = { insecure = it })
                        Field("SNI", sni) { sni = it }
                    }
                    ProtocolForm.TROJAN -> {
                        Field("密码", password) { password = it }
                        Field("SNI", sni) { sni = it }
                        Field("传输 tcp 或 ws", transport) { transport = it }
                        Field("WS 路径", path) { path = it }
                        Field("WS Host", host) { host = it }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("跳过证书校验", modifier = Modifier.weight(1f))
                            Switch(checked = insecure, onCheckedChange = { insecure = it })
                        }
                    }
                    ProtocolForm.WIREGUARD -> {
                        Field("私钥", privateKey) { privateKey = it }
                        Field("对端公钥", peerKey) { peerKey = it }
                        Field("预共享密钥", psk) { psk = it }
                        Field("本地地址", localAddress) { localAddress = it }
                        Field("MTU", mtu) { mtu = it }
                        Text("sing-box 1.14 已移除 WireGuard 出站，这里会写成 endpoint，系统接口关闭。")
                    }
                    ProtocolForm.RAW -> {
                        OutlinedTextField(
                            value = raw,
                            onValueChange = { raw = it },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp),
                            label = { Text("出站 JSON 或完整配置") },
                        )
                    }
                }
                if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error)
            }
        },
    )
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value = value, onValueChange = onChange, label = { Text(label) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
}

@Composable
private fun TlsRow(tls: Boolean, insecure: Boolean, onTls: (Boolean) -> Unit, onInsecure: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("TLS", modifier = Modifier.weight(1f))
        Switch(checked = tls, onCheckedChange = onTls)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("跳过证书校验", modifier = Modifier.weight(1f))
        Switch(checked = insecure, onCheckedChange = onInsecure)
    }
}

private fun formatTime(millis: Long): String =
    DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(millis))
