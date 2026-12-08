package com.lightpeak.app

import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.lightpeak.app.ui.MainScreen
import com.lightpeak.app.vm.MainViewModel
import com.lightpeak.app.vpn.XrayController
import io.github.robinpcrd.cupertino.theme.CupertinoTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    private lateinit var vpnPermissionLauncher: ActivityResultLauncher<Intent>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        vpnPermissionLauncher =
            registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                if (result.resultCode == RESULT_OK) {
                    vm.setVpnEnabled(true)
                    vm.appendLog("正在连接 VPN…")
                } else {
                    vm.appendLog("VPN 权限未授予")
                }
            }

        XrayController.onLog = { line -> vm.appendLog(line) }

        setContent {
            CupertinoTheme {
                MainScreen(vm = vm, onToggleVpn = ::toggleVpn)
            }
        }

        // 控制中心快捷开关拉起本页：等配置从数据库加载完再执行，
        // 避免冷启动时把「还没有节点」误判成空列表。
        handleToggleRequest(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // 应用已经在前台/后台时从快捷开关进入，走与冷启动相同的处理。
        handleToggleRequest(intent)
    }

    private fun handleToggleRequest(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_TOGGLE_VPN, false) != true) return
        intent.removeExtra(EXTRA_TOGGLE_VPN)
        lifecycleScope.launch {
            vm.configLoaded.first { it }
            toggleVpn()
        }
    }

    private fun toggleVpn() {
        if (vm.config.value.servers.isEmpty()) {
            vm.noServerAlert.value = true
            return
        }
        if (!vm.config.value.global.tunEnabled) {
            val prepareIntent = VpnService.prepare(this)
            if (prepareIntent != null) {
                vpnPermissionLauncher.launch(prepareIntent)
                return
            }
            vm.setVpnEnabled(true)
            vm.appendLog("正在连接 VPN…")
        } else {
            vm.setVpnEnabled(false)
            vm.appendLog("VPN 已关闭")
        }
    }

    companion object {
        /** 由快捷设置开关使用：进入应用后执行一次与「启用 VPN」开关相同的逻辑。 */
        const val EXTRA_TOGGLE_VPN = "com.lightpeak.app.extra.TOGGLE_VPN"
    }
}
