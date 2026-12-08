package com.lightpeak.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.core.content.ContextCompat
import com.lightpeak.app.vm.MainViewModel
import com.lightpeak.app.vpn.VpnState
import io.github.robinpcrd.cupertino.CupertinoBorderedTextField
import io.github.robinpcrd.cupertino.cancel
import io.github.robinpcrd.cupertino.default
import io.github.robinpcrd.cupertino.CupertinoAlertDialog
import io.github.robinpcrd.cupertino.CupertinoText
import io.github.robinpcrd.cupertino.ExperimentalCupertinoApi
import io.github.robinpcrd.cupertino.section.link
import io.github.robinpcrd.cupertino.section.section
import io.github.robinpcrd.cupertino.section.sectionTitle
import io.github.robinpcrd.cupertino.section.switch
import io.github.robinpcrd.cupertino.theme.CupertinoTheme

@OptIn(ExperimentalCupertinoApi::class)
@Composable
fun GlobalScreen(
    vm: MainViewModel,
    onToggleVpn: () -> Unit,
    listState: androidx.compose.foundation.lazy.LazyListState,
    bottomPadding: Dp,
    onNavigate: (String) -> Unit,
) {
    val config by vm.config.collectAsState()
    val global = config.global
    val error by VpnState.lastError.collectAsState()
    val configError = vm.configError.value
    val proxyConnected by com.lightpeak.app.vpn.VpnState.proxyConnected.collectAsState()
    var portDraft by remember(global.listenPort) { mutableStateOf(global.listenPort) }
    var portError by remember { mutableStateOf<String?>(null) }
    var showPortDialog by remember { mutableStateOf(false) }
    var showLanAlert by remember { mutableStateOf(false) }
    var showTileHelp by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val localIp = rememberLocalIpv4()
    val haptic = rememberSwitchHaptic()
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            vm.setSpeedNotification(true)
        } else {
            vm.appendLog("通知权限未授予，无法显示速度通知")
        }
    }
    val overscroll = rememberCupertinoOverscrollEffect()
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .cupertinoOverscroll(overscroll),
        state = listState,
        contentPadding = PaddingValues(bottom = bottomPadding),
        overscrollEffect = overscroll,
    ) {
        section(title = { CupertinoText("连接".sectionTitle()) }) {
            labeledRow(
                "状态",
                error ?: when {
                    vm.vpnConnected.value -> "已连接"
                    proxyConnected -> "端口代理已连接"
                    else -> "未连接"
                },
            )
            labeledRow("上传", formatSpeed(vm.upSpeed.value))
            labeledRow("下载", formatSpeed(vm.downSpeed.value))
            switch(
                checked = vm.vpnConnected.value,
                onCheckedChange = { haptic(); onToggleVpn() },
                title = { CupertinoText("启用 VPN") },
            )
            switch(
                checked = global.speedNotification,
                onCheckedChange = { checked ->
                    haptic()
                    val needsPermission = checked &&
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.POST_NOTIFICATIONS,
                        ) != PackageManager.PERMISSION_GRANTED
                    if (needsPermission) {
                        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        vm.setSpeedNotification(checked)
                    }
                },
                enabled = vm.vpnConnected.value || proxyConnected || global.proxyEnabled,
                title = { CupertinoText("状态栏速度通知") },
            )
        }

        if (!configError.isNullOrBlank()) {
            section(title = { CupertinoText("配置错误".sectionTitle()) }) {
                labeledRow("详情", configError)
            }
        }

        section(title = { CupertinoText("路由".sectionTitle()) }) {
            link(
                onClick = { onNavigate("route-policy") },
                title = { CupertinoText("路由策略") },
                caption = { CupertinoText(routeModeSummary(config)) },
            )
        }

        section(title = { CupertinoText("共享".sectionTitle()) }) {
            switch(
                checked = global.proxyEnabled,
                onCheckedChange = { checked ->
                    haptic()
                    if (checked && config.servers.isEmpty()) vm.noServerAlert.value = true
                    else vm.setProxyEnabled(checked)
                },
                title = { CupertinoText("端口代理") },
            )
            switch(
                checked = global.allowLan,
                onCheckedChange = { checked ->
                    haptic()
                    if (checked) showLanAlert = true else vm.setAllowLan(false)
                },
                enabled = global.proxyEnabled,
                title = { CupertinoText("共享给局域网") },
            )
            link(
                onClick = {
                    portDraft = global.listenPort
                    portError = null
                    showPortDialog = true
                },
                title = { CupertinoText("代理端口") },
                caption = { CupertinoText(global.listenPort) },
            )
            link(
                onClick = {
                    val ip = localIp
                    if (ip != null) {
                        clipboard.setText(AnnotatedString(ip))
                        vm.appendLog("已复制本机 IP：$ip")
                    } else {
                        vm.appendLog("未获取到局域网 IP，请检查 Wi-Fi 或以太网连接")
                    }
                },
                title = { CupertinoText("本机 IP") },
                caption = { CupertinoText(localIp ?: "未连接") },
                trailingIcon = {},
            )
        }

        item {
            CupertinoText(
                "代理端口同时支持 SOCKS5 与 HTTP 代理。开启「共享给局域网」后，在其它设备上把代理设为「本机 IP:端口」即可使用；轻点「本机 IP」可复制地址。",
                modifier = Modifier.padding(horizontal = 36.dp, vertical = 2.dp),
                style = CupertinoTheme.typography.footnote.copy(
                    color = CupertinoTheme.colorScheme.secondaryLabel,
                ),
            )
        }

        section(title = { CupertinoText("控制中心".sectionTitle()) }) {
            actionRow("添加「VPN 开关」到控制中心") {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    requestVpnTile(context) { message -> vm.appendLog(message) }
                } else {
                    showTileHelp = true
                }
            }
        }

        section(title = { CupertinoText("日志".sectionTitle()) }) {
            link(
                onClick = { onNavigate("logs") },
                title = { CupertinoText("查看日志") },
            )
            labeledRow("累计上传", formatBytes(vm.upBytes.value))
            labeledRow("累计下载", formatBytes(vm.downBytes.value))
        }
    }

    if (showLanAlert) {
        CupertinoAlertDialog(
            onDismissRequest = { showLanAlert = false },
            title = { CupertinoText("共享给局域网") },
            message = { CupertinoText("开启后，同一局域网内任何设备都可以无密码使用本机代理端口。确定继续吗？") },
            buttons = {
                cancel(onClick = { showLanAlert = false }) { CupertinoText("取消") }
                default(onClick = {
                    vm.setAllowLan(true)
                    showLanAlert = false
                }) { CupertinoText("确定") }
            },
        )
    }

    if (showTileHelp) {
        CupertinoAlertDialog(
            onDismissRequest = { showTileHelp = false },
            title = { CupertinoText("手动添加 VPN 开关") },
            message = {
                CupertinoText(
                    "当前 Android 版本不支持从应用内自动添加。请下拉打开控制中心，点「编辑」，把「LightPeak VPN」拖到快捷开关区域。",
                )
            },
            buttons = {
                default(onClick = { showTileHelp = false }) { CupertinoText("好") }
            },
        )
    }

    if (showPortDialog) {
        CupertinoAlertDialog(
            onDismissRequest = { showPortDialog = false },
            title = { CupertinoText("代理端口") },
            message = {
                Column {
                    CupertinoBorderedTextField(
                        value = portDraft,
                        onValueChange = { portDraft = it },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = CupertinoTheme.typography.body.copy(textAlign = TextAlign.End),
                    )
                    if (portError != null) {
                        CupertinoText(portError ?: "", color = Color(0xFFFF3B30))
                    }
                }
            },
            buttons = {
                cancel(onClick = { showPortDialog = false }) { CupertinoText("取消") }
                default(onClick = {
                    val value = portDraft.trim().toIntOrNull()
                    if (value == null || value !in 1..65535) {
                        portError = "端口必须是 1–65535 的数字"
                    } else {
                        vm.setListenPort(portDraft)
                        showPortDialog = false
                    }
                }) { CupertinoText("确定") }
            },
        )
    }
}

/** Short caption shown on the 路由策略 entry row in the global settings. */
private fun routeModeSummary(config: com.lightpeak.app.data.AppConfig): String = when (config.routeMode) {
    "dest-whitelist" -> "按目标地址白名单"
    "dest-blacklist" -> "按目标地址黑名单"
    // Both third-party and system apps live in the same selection set.
    "app-whitelist" -> "按 App 白名单 (${config.appWhitelist.size})"
    "app-blacklist" -> "按 App 黑名单 (${config.appBlacklist.size})"
    else -> "按目标地址白名单"
}

private fun formatBytes(value: Long): String {
    if (value <= 0) return "0 B"
    val units = listOf("B", "KB", "MB", "GB")
    var amount = value.toDouble()
    var unit = 0
    while (amount >= 1024 && unit < units.lastIndex) {
        amount /= 1024
        unit++
    }
    return "%.1f %s".format(amount, units[unit])
}

private fun formatSpeed(bytesPerSecond: Long): String {
    if (bytesPerSecond <= 0) return "0 B/s"
    val units = listOf("B/s", "KB/s", "MB/s", "GB/s")
    var amount = bytesPerSecond.toDouble()
    var unit = 0
    while (amount >= 1024 && unit < units.lastIndex) {
        amount /= 1024
        unit++
    }
    return if (unit == 0) "${amount.toLong()} B/s" else "%.1f %s".format(amount, units[unit])
}
