package com.lightpeak.app.vpn

import android.content.ComponentName
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.lightpeak.app.MainActivity
import com.lightpeak.app.data.AppConfig
import com.lightpeak.app.data.ConfigRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 控制中心里的「LightPeak VPN」开关。
 *
 * 行为与应用内「启用 VPN」开关一致：只读写 tunEnabled，其它配置原样保留。
 * 缺节点或缺少 VPN 授权时拉起主界面，由主界面走与开关相同的提示 / 授权流程。
 */
class VpnTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stateJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        stateJob?.cancel()
        stateJob = scope.launch {
            VpnState.connected.collect { connected -> updateTile(connected) }
        }
        updateTile(VpnState.connected.value)
    }

    override fun onStopListening() {
        stateJob?.cancel()
        stateJob = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        scope.launch {
            val repository = ConfigRepository(this@VpnTileService)
            val config = withContext(Dispatchers.IO) { repository.currentConfig() }
            // 与应用内开关的判断一致：看 tunEnabled（开关持久化的目标状态），
            // 不看 VpnState.connected（连接失败时它仍是 false，但 tunEnabled 已为 true）。
            if (config.global.tunEnabled) {
                setVpnEnabled(repository, false)
            } else {
                enableVpn(repository, config)
            }
            updateTile(VpnState.connected.value)
        }
    }

    private suspend fun enableVpn(repository: ConfigRepository, config: AppConfig) {
        // 与主界面开关一致：没有节点时由主界面弹出提示，不直接启动服务。
        if (config.servers.isEmpty()) {
            openAppForToggle()
            return
        }
        // VPN 授权只能由 Activity 申请；交给主界面走与开关相同的流程。
        if (VpnService.prepare(this) != null) {
            openAppForToggle()
            return
        }
        setVpnEnabled(repository, true)
    }

    private suspend fun setVpnEnabled(repository: ConfigRepository, enabled: Boolean) {
        val result = withContext(Dispatchers.IO) {
            repository.updateGlobal { it.copy(tunEnabled = enabled) }
        }
        if (result.isFailure) {
            Toast.makeText(this, "无法保存 VPN 设置", Toast.LENGTH_SHORT).show()
            return
        }
        val fresh: AppConfig = withContext(Dispatchers.IO) { repository.currentConfig() }
        runCatching { ServiceController.apply(this, fresh) }.onFailure {
            // 极少数系统会禁止从快捷开关直接启动前台服务：回滚开关，
            // 交给前台 Activity 走与应用内开关完全相同的路径。
            if (enabled) {
                withContext(Dispatchers.IO) {
                    repository.updateGlobal { it.copy(tunEnabled = false) }
                }
                openAppForToggle()
            }
        }
    }

    /** 拉起主界面并让它按当前配置执行一次开关逻辑（含无节点提示与授权）。 */
    private fun openAppForToggle() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(MainActivity.EXTRA_TOGGLE_VPN, true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pending = android.app.PendingIntent.getActivity(
                this,
                0,
                intent,
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
            )
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun updateTile(connected: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (connected) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (connected) "已连接" else "未连接"
        }
        tile.updateTile()
    }

    companion object {
        const val LABEL = "LightPeak VPN"

        fun component(context: android.content.Context): ComponentName =
            ComponentName(context, VpnTileService::class.java)
    }
}
