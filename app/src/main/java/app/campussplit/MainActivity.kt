package app.campussplit

import android.Manifest
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import app.campussplit.core.ShanlianSlot
import app.campussplit.ui.MainScreen
import app.campussplit.ui.MainViewModel
import app.campussplit.ui.theme.CampusSplitTheme
import app.campussplit.vpn.CampusVpnService

class MainActivity : ComponentActivity() {
    private val model: MainViewModel by viewModels()

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { launchVpnConsent() }

    private val vpnConsent = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            startVpn()
        } else {
            model.flash("未授予 VPN 权限，无法建立隧道")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CampusSplitTheme {
                MainScreen(
                    model = model,
                    onStart = ::requestStart,
                    onStop = ::stopVpn,
                    onApply = ::applyRules,
                    onOpenVpnSettings = ::openVpnSettings,
                )
            }
        }
    }

    private fun requestStart() {
        val node = model.selectedNode()
        if (node == null) {
            model.flash("请先在「节点与日志」里添加并选择一个节点")
            return
        }
        if (ShanlianSlot.isIncomplete(node.server, node.port, node.configJson)) {
            model.flash("「${node.name}」还不能连接。请粘贴闪连或 sing-box 分享链接，或填写主机、端口和协议。")
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            launchVpnConsent()
        }
    }

    private fun launchVpnConsent() {
        val prepare = VpnService.prepare(this)
        if (prepare != null) {
            vpnConsent.launch(prepare)
        } else {
            startVpn()
        }
    }

    private fun startVpn() {
        ContextCompat.startForegroundService(
            this,
            Intent(this, CampusVpnService::class.java).setAction(CampusVpnService.ACTION_START),
        )
    }

    private fun stopVpn() {
        startService(Intent(this, CampusVpnService::class.java).setAction(CampusVpnService.ACTION_STOP))
    }

    private fun applyRules() {
        val running = app.campussplit.vpn.VpnRuntime.phase.value == app.campussplit.vpn.VpnPhase.Running
        if (running) {
            ContextCompat.startForegroundService(
                this,
                Intent(this, CampusVpnService::class.java).setAction(CampusVpnService.ACTION_RELOAD),
            )
            model.flash("正在重载内核")
        } else {
            model.flash("规则已保存。启动 VPN 后会按新规则建立隧道。")
        }
    }

    private fun openVpnSettings() {
        startActivity(Intent(Settings.ACTION_VPN_SETTINGS))
    }
}
