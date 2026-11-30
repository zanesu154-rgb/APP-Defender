package app.campussplit.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AltRoute
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector

private enum class Tab(val label: String, val icon: ImageVector) {
    Home("首页", Icons.Filled.Home),
    Rules("分流规则", Icons.Filled.AltRoute),
    Nodes("节点与日志", Icons.Filled.Dns),
}

@Composable
fun MainScreen(
    model: MainViewModel,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onApply: () -> Unit,
    onOpenVpnSettings: () -> Unit,
) {
    var tab by remember { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(model) {
        model.uiMessages.collect { snackbar.showSnackbar(it) }
    }
    val selected = Tab.entries[tab]
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEachIndexed { index, item ->
                    NavigationBarItem(
                        selected = tab == index,
                        onClick = { tab = index },
                        icon = { Icon(item.icon, contentDescription = item.label) },
                        label = { Text(item.label) },
                    )
                }
            }
        },
    ) { padding ->
        when (selected) {
            Tab.Home -> HomeScreen(model, onStart, onStop, onOpenVpnSettings, Modifier.padding(padding))
            Tab.Rules -> RulesScreen(model, onApply, Modifier.padding(padding))
            Tab.Nodes -> NodesScreen(model, Modifier.padding(padding))
        }
    }
}
