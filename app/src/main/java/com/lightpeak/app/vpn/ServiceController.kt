package com.lightpeak.app.vpn

import android.content.Context
import android.content.Intent
import android.os.Build
import com.lightpeak.app.data.AppConfig
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 按持久化开关决定 VpnService 的动作并发 Intent。
 *
 * 界面里的「启用 VPN」开关与快捷设置开关都走这里，保证两条路径行为一致：
 * 只根据全局开关决定启动 / 重启 / 停止，不额外改动其它配置。
 */
object ServiceController {
    private val jsonFull = Json { encodeDefaults = true }

    fun apply(context: Context, config: AppConfig) {
        val g = config.global
        val action = when {
            !g.speedNotification && !g.tunEnabled && !g.proxyEnabled -> {
                LightPeakVpnService.ACTION_STOP
            }
            g.speedNotification && !g.tunEnabled &&
                !VpnState.connected.value && !VpnState.proxyConnected.value &&
                !g.proxyEnabled -> {
                // Only speed notification is on, nothing to actually run: don't start the service.
                // tunEnabled MUST be excluded: VpnState.connected only flips after the service
                // starts, so including it would deadlock "enable VPN" when speed notify is on.
                return
            }
            else -> LightPeakVpnService.ACTION_RESTART
        }
        val intent = Intent(context, LightPeakVpnService::class.java).apply {
            this.action = action
            putExtra(LightPeakVpnService.EXTRA_CONFIG_JSON, jsonFull.encodeToString(config))
        }
        // ACTION_STOP never calls startForeground(), so it must not be sent via
        // startForegroundService(): Android 8+ kills the process when a
        // foreground service fails to call startForeground() within 5s.
        val needsForeground = action != LightPeakVpnService.ACTION_STOP
        if (needsForeground && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }
}
