package com.lightpeak.app.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lightpeak.app.data.ExportFormatter
import com.lightpeak.app.data.PolicyConfig
import com.lightpeak.app.data.ServerConfig
import com.lightpeak.app.data.SubscriptionConfig
import com.lightpeak.app.data.newId
import com.lightpeak.app.vm.MainViewModel
import io.github.robinpcrd.cupertino.CupertinoText
import io.github.robinpcrd.cupertino.ExperimentalCupertinoApi
import io.github.robinpcrd.cupertino.section.section
import io.github.robinpcrd.cupertino.section.sectionTitle
import io.github.robinpcrd.cupertino.section.switch
import io.github.robinpcrd.cupertino.theme.CupertinoTheme

private val PROTOCOLS = listOf(
    "vless", "vmess", "trojan", "shadowsocks", "socks", "http",
    "wireguard", "hysteria", "masque",
    "freedom", "blackhole", "dns", "loopback",
)
private val NETWORKS = listOf("tcp", "ws", "grpc", "httpupgrade")
private val SECURITIES = listOf("none", "tls", "reality")
private val FINGERPRINTS = listOf(
    "chrome", "firefox", "safari", "ios", "android", "edge", "360", "qq", "random", "randomized",
)
private val FLOWS = listOf("无" to "", "xtls-rprx-vision" to "xtls-rprx-vision")
private val VMESS_SECURITIES = listOf("auto", "aes-128-gcm", "chacha20-poly1305", "none", "zero")
// Must match pinned xray-core's accepted ciphers (infra/conf/shadowsocks.go +
// proxy/shadowsocks{,_2022}); unsupported values save fine but fail at core start.
private val SS_METHODS = listOf(
    "aes-256-gcm", "aes-128-gcm", "chacha20-poly1305", "xchacha20-poly1305",
    "2022-blake3-aes-128-gcm", "2022-blake3-aes-256-gcm", "2022-blake3-chacha20-poly1305",
)
private val DOMAIN_STRATEGIES = listOf("AsIs", "UseIP", "UseIPv4", "UseIPv6")

/** Mirrors sun-ray's protocolRegistry so the edit form shows only fields a protocol actually uses. */
private data class ProtocolSpec(
    val needsAddr: Boolean,
    val needsSecret: Boolean,
    val secretLabel: String,
    val stream: Boolean,
    val tlsOnly: Boolean = false,
)

private fun protocolSpec(protocol: String): ProtocolSpec = when (protocol) {
    "vless" -> ProtocolSpec(true, true, "UUID", true)
    "vmess" -> ProtocolSpec(true, true, "UUID", true)
    "trojan" -> ProtocolSpec(true, true, "密码", true)
    "shadowsocks" -> ProtocolSpec(true, true, "密码", true)
    "socks", "http" -> ProtocolSpec(true, false, "", false)
    "wireguard" -> ProtocolSpec(true, true, "本机私钥", false)
    "hysteria" -> ProtocolSpec(true, true, "认证密钥", false, tlsOnly = true)
    "masque" -> ProtocolSpec(true, false, "", false, tlsOnly = true)
    "freedom", "blackhole", "dns", "loopback" -> ProtocolSpec(false, false, "", false)
    else -> ProtocolSpec(true, true, "UUID", true)
}
private val POLICY_TYPES = listOf("域名（含子域）" to "domain", "域名（精确）" to "full", "IP·CIDR" to "ip")
private val POLICY_ACTIONS = listOf("直连" to "direct", "代理" to "proxy", "拦截" to "block")

@OptIn(ExperimentalCupertinoApi::class)
@Composable
fun ServerEditScreen(
    vm: MainViewModel,
    serverId: String,
    initialDraft: com.lightpeak.app.data.ServerConfig?,
    onDraftChange: (com.lightpeak.app.data.ServerConfig) -> Unit,
    bottomPadding: Dp,
    onBack: () -> Unit,
    onRegisterSave: (() -> Unit) -> Unit,
    onPick: (ChoiceSpec) -> Unit,
) {
    val config by vm.config.collectAsState()
    val testStates by vm.testStates.collectAsState()
    val original = config.servers.firstOrNull { it.id == serverId }
    var draft by remember(serverId) {
        mutableStateOf(initialDraft ?: original ?: ServerConfig(id = newId(), protocol = "vless", port = "443"))
    }
    LaunchedEffect(draft) { onDraftChange(draft) }
    var error by remember(serverId) { mutableStateOf<String?>(null) }
    var qrShareText by remember(serverId) { mutableStateOf<String?>(null) }
    var showQrShare by remember(serverId) { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val haptic = rememberSwitchHaptic()

    fun save() {
        val protocol = draft.protocol.trim().ifBlank { "vless" }
        val spec = protocolSpec(protocol)
        val address = draft.address.trim()
        val port = draft.port.trim().toIntOrNull()
        error = when {
            spec.needsAddr && address.isBlank() -> "该协议必须填写地址"
            spec.needsAddr && (port == null || port !in 1..65535) -> "端口必须是 1–65535 的数字"
            spec.needsSecret && draft.secret.isBlank() -> "必须填写${spec.secretLabel}"
            protocol == "wireguard" && draft.peerKey.isBlank() -> "WireGuard 对端公钥不能为空"
            protocol == "vmess" && draft.vmessAlterId.isNotBlank() &&
                draft.vmessAlterId.toIntOrNull()?.let { it < 0 } != false -> "AlterId 必须是非负整数"
            else -> null
        }
        if (error != null) return
        val ready = draft.copy(
            protocol = protocol,
            address = address,
            port = port?.toString().orEmpty(),
            security = if (spec.tlsOnly) "tls" else draft.security,
        )
        if (original != null) vm.updateServer(ready) else vm.addServer(ready)
        onBack()
    }

    LaunchedEffect(draft) { onRegisterSave { save() } }

    val overscroll = rememberCupertinoOverscrollEffect()
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .cupertinoOverscroll(overscroll),
        contentPadding = PaddingValues(bottom = bottomPadding),
        overscrollEffect = overscroll,
    ) {
        val spec = protocolSpec(draft.protocol)
        // All core-facing settings live in one group; only Node Actions and
        // Delete stay as separate groups at the bottom.
        section {
            labeledField("名称", draft.name, placeholder = "可选") { draft = draft.copy(name = it) }
            labeledTextPicker("协议", draft.protocol, PROTOCOLS, onChange = { onDraftChange(draft.copy(protocol = it)) }, onPick = onPick)
            if (spec.needsAddr) {
                labeledField("地址", draft.address) { draft = draft.copy(address = it.trim()) }
                labeledField("端口", draft.port) { draft = draft.copy(port = it.trim()) }
            }
            if (spec.needsSecret) {
                labeledField(spec.secretLabel, draft.secret) {
                    draft = draft.copy(secret = it.trim())
                }
            }

            // Protocol-specific fields (mirrors sun-ray's protocolRegistry.fields).
            when (draft.protocol) {
                "vless" -> {
                    labeledPicker("Flow", draft.flow, FLOWS, onChange = { onDraftChange(draft.copy(flow = it)) }, onPick = onPick)
                    labeledField("加密（留空为 none）", draft.vlessEncrypt) {
                        draft = draft.copy(vlessEncrypt = it.trim())
                    }
                }
                "vmess" -> {
                    labeledTextPicker("加密方式", draft.vmessSecurity, VMESS_SECURITIES, onChange = {
                        onDraftChange(draft.copy(vmessSecurity = it))
                    }, onPick = onPick)
                    labeledField("AlterId", draft.vmessAlterId) {
                        draft = draft.copy(vmessAlterId = it.trim())
                    }
                }
                "shadowsocks" -> {
                    labeledTextPicker("加密方法", draft.method, SS_METHODS, onChange = {
                        onDraftChange(draft.copy(method = it))
                    }, onPick = onPick)
                }
                "socks", "http" -> {
                    labeledField("用户名", draft.user) { draft = draft.copy(user = it.trim()) }
                    labeledField("密码", draft.pass) { draft = draft.copy(pass = it.trim()) }
                }
                "wireguard" -> {
                    labeledField("对端公钥", draft.peerKey) { draft = draft.copy(peerKey = it.trim()) }
                    labeledField("预共享密钥（可选）", draft.wgPreSharedKey) {
                        draft = draft.copy(wgPreSharedKey = it.trim())
                    }
                    labeledField("本机地址（逗号分隔）", draft.wgLocalAddr) {
                        draft = draft.copy(wgLocalAddr = it.trim())
                    }
                    labeledField("KeepAlive 秒（可选）", draft.wgKeepAlive) {
                        draft = draft.copy(wgKeepAlive = it.trim())
                    }
                    labeledField("MTU", draft.wgMtu) { draft = draft.copy(wgMtu = it.trim()) }
                }
                "masque" -> {
                    labeledField("用户名（可选）", draft.user) { draft = draft.copy(user = it.trim()) }
                    labeledField("远程 DNS（逗号分隔）", draft.remoteDns) {
                        draft = draft.copy(remoteDns = it.trim())
                    }
                }
                "freedom" -> {
                    labeledTextPicker("域名解析策略", draft.freedomDomainStrategy, DOMAIN_STRATEGIES, onChange = {
                        onDraftChange(draft.copy(freedomDomainStrategy = it))
                    }, onPick = onPick)
                }
                "loopback" -> {
                    labeledField("入站标签", draft.inboundTag) { draft = draft.copy(inboundTag = it.trim()) }
                }
            }

            if (spec.stream) {
                labeledTextPicker("传输", draft.network, NETWORKS, onChange = { onDraftChange(draft.copy(network = it)) }, onPick = onPick)
                when (draft.network) {
                    "ws", "httpupgrade" -> {
                        labeledField("Path", draft.path) { draft = draft.copy(path = it.trim()) }
                        labeledField("Host", draft.host) { draft = draft.copy(host = it.trim()) }
                    }
                    "grpc" -> {
                        labeledField("serviceName", draft.service) { draft = draft.copy(service = it.trim()) }
                        labeledField("authority", draft.host) { draft = draft.copy(host = it.trim()) }
                    }
                }
                labeledTextPicker("安全", draft.security, SECURITIES, onChange = { onDraftChange(draft.copy(security = it)) }, onPick = onPick)
                when (draft.security) {
                    "tls" -> {
                        labeledField("SNI", draft.sni) { draft = draft.copy(sni = it.trim()) }
                        labeledField("ALPN（逗号分隔）", draft.alpn) { draft = draft.copy(alpn = it.trim()) }
                        labeledTextPicker("uTLS 指纹", draft.fingerprint, FINGERPRINTS, onChange = {
                            onDraftChange(draft.copy(fingerprint = it))
                        }, onPick = onPick)
                        switch(
                            checked = draft.allowInsecure,
                            onCheckedChange = { haptic(); draft = draft.copy(allowInsecure = it) },
                            title = { CupertinoText("允许不安全证书") },
                        )
                    }
                    "reality" -> {
                        labeledField("SNI / 伪装域名", draft.sni) { draft = draft.copy(sni = it.trim()) }
                        labeledField("Public Key", draft.publicKey) { draft = draft.copy(publicKey = it.trim()) }
                        labeledField("Short ID", draft.shortId) { draft = draft.copy(shortId = it.trim()) }
                        labeledField("SpiderX", draft.spiderX) { draft = draft.copy(spiderX = it.trim()) }
                        labeledTextPicker("uTLS 指纹", draft.fingerprint, FINGERPRINTS, onChange = {
                            onDraftChange(draft.copy(fingerprint = it))
                        }, onPick = onPick)
                    }
                }
            } else if (spec.tlsOnly) {
                labeledRow("安全", "TLS（该协议强制使用）")
                labeledField("SNI", draft.sni) { draft = draft.copy(sni = it.trim()) }
                labeledField("ALPN（逗号分隔）", draft.alpn) { draft = draft.copy(alpn = it.trim()) }
                switch(
                    checked = draft.allowInsecure,
                    onCheckedChange = { haptic(); draft = draft.copy(allowInsecure = it) },
                    title = { CupertinoText("允许不安全证书") },
                )
            }
        }

        section {
            if (error != null) labeledRow("错误", error ?: "")
        }

        section(title = { CupertinoText("节点操作".sectionTitle()) }) {
            val testState = testStates[draft.id]
            val testResult = config.results[draft.id]
            val testCaption = when {
                testState?.running == true -> "测速中…"
                testState?.failed == true -> "失败：${testState.message}"
                testResult != null && (testResult.latencyMs > 0 || testResult.speedBps > 0) ->
                    buildList {
                        if (testResult.latencyMs > 0) add("${testResult.latencyMs} ms")
                        if (testResult.speedBps > 0) add(formatSpeedUi(testResult.speedBps))
                    }.joinToString(" / ")
                else -> null
            }
            actionRow("测速", caption = testCaption) { scope.launch { vm.testServer(draft) } }
            if (original != null) {
                actionRow("设为当前节点") {
                    vm.setActive(original.id)
                    onBack()
                }
            }
            actionRow("复制分享链接") {
                clipboard.setText(AnnotatedString(vm.shareServer(draft)))
            }
            actionRow("用二维码分享") {
                // 与复制按钮生成完全相同的链接；失败时由 shareServer 写日志。
                val link = vm.shareServer(draft)
                if (link.isNotEmpty()) {
                    qrShareText = link
                    showQrShare = true
                }
            }
        }

        if (original != null) {
            section {
                actionRow("删除节点", destructive = true) {
                    if (vm.requestRemoveServer(original.id)) onBack()
                }
            }
        }
    }

    QrShareSheet(
        visible = showQrShare,
        text = qrShareText.orEmpty(),
        title = "分享节点二维码",
        message = "用 LightPeak 扫描二维码导入节点",
        onDismiss = { showQrShare = false },
    )
}

@OptIn(ExperimentalCupertinoApi::class)
@Composable
fun SubscriptionEditScreen(
    vm: MainViewModel,
    subscriptionId: String,
    bottomPadding: Dp,
    onBack: () -> Unit,
    onRegisterSave: (() -> Unit) -> Unit,
) {
    val config by vm.config.collectAsState()
    val original = config.subscriptions.firstOrNull { it.id == subscriptionId }
    var name by remember(subscriptionId) { mutableStateOf(original?.name ?: "") }
    var url by remember(subscriptionId) { mutableStateOf(original?.url ?: "") }
    var error by remember(subscriptionId) { mutableStateOf<String?>(null) }
    var qrShareText by remember(subscriptionId) { mutableStateOf<String?>(null) }
    var showQrShare by remember(subscriptionId) { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var testing by remember(subscriptionId) { mutableStateOf(false) }

    fun save() {
        if (url.isBlank()) {
            error = "订阅地址不能为空"
            return
        }
        if (original != null) vm.updateSubscriptionInfo(subscriptionId, name, url)
        else vm.addSubscription(name.ifBlank { "新订阅" }, url)
        onBack()
    }

    LaunchedEffect(name, url) { onRegisterSave { save() } }

    val overscroll = rememberCupertinoOverscrollEffect()
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .cupertinoOverscroll(overscroll),
        contentPadding = PaddingValues(bottom = bottomPadding),
        overscrollEffect = overscroll,
    ) {
        section(title = { CupertinoText("订阅信息".sectionTitle()) }) {
            labeledField("名称", name) { name = it }
            labeledField("地址", url) { url = it.trim() }
            if (error != null) labeledRow("错误", error ?: "")
        }
        section {
            actionRow("复制订阅地址") {
                clipboard.setText(AnnotatedString(ExportFormatter.subscriptionUrl(SubscriptionConfig(id = subscriptionId, name = name, url = url))))
            }
            actionRow("用二维码分享") {
                if (url.isBlank()) {
                    vm.appendLog("订阅地址为空，无法生成二维码")
                } else {
                    qrShareText = ExportFormatter.subscriptionUrl(
                        SubscriptionConfig(id = subscriptionId, name = name, url = url),
                    )
                    showQrShare = true
                }
            }
            if (original != null) {
                val nodes = config.servers.filter { it.subscriptionId == subscriptionId }
                actionRow(
                    label = if (testing) "测速中…" else "测速本订阅节点",
                    caption = if (nodes.isEmpty()) "该订阅暂无节点" else "共 ${nodes.size} 个节点",
                ) {
                    if (testing || nodes.isEmpty()) return@actionRow
                    testing = true
                    scope.launch {
                        try {
                            // 串行测速：等上一个节点完成再测下一个，避免互相抢带宽。
                            nodes.forEach { vm.testServer(it) }
                        } finally {
                            testing = false
                        }
                    }
                }
                actionRow("更新订阅") { vm.updateSubscription(subscriptionId) }
                labeledRow(
                    "上次结果",
                    when {
                        original.lastError.isNotBlank() -> "失败：${original.lastError}"
                        original.updatedAt > 0 -> "成功 · ${original.serverCount} 个节点"
                        else -> "尚未更新"
                    },
                )
                if (name != original.name || url != original.url) {
                    labeledRow("提示", "请先保存修改；更新使用已保存的订阅地址")
                }
            }
        }
        if (original != null) {
            section {
                actionRow("删除订阅", destructive = true) {
                    if (vm.requestRemoveSubscription(subscriptionId)) onBack()
                }
            }
        }
    }

    QrShareSheet(
        visible = showQrShare,
        text = qrShareText.orEmpty(),
        title = "分享订阅二维码",
        message = "用 LightPeak 扫描二维码添加订阅",
        onDismiss = { showQrShare = false },
    )
}

@OptIn(ExperimentalCupertinoApi::class)
@Composable
fun PolicyEditScreen(
    vm: MainViewModel,
    index: Int,
    initialDraft: PolicyConfig?,
    onDraftChange: (PolicyConfig) -> Unit,
    bottomPadding: Dp,
    onBack: () -> Unit,
    onRegisterSave: (() -> Unit) -> Unit,
    onPick: (ChoiceSpec) -> Unit,
) {
    val config by vm.config.collectAsState()
    val original = config.global.policies.getOrNull(index)
    var draft by remember(index) { mutableStateOf(initialDraft ?: original ?: PolicyConfig()) }
    LaunchedEffect(draft) { onDraftChange(draft) }
    var error by remember(index) { mutableStateOf<String?>(null) }
    val clipboard = LocalClipboardManager.current

    fun save() {
        if (draft.value.isBlank()) {
            error = "规则值不能为空"
            return
        }
        if (original != null) vm.updatePolicy(index, draft) else vm.addPolicy(draft)
        onBack()
    }

    LaunchedEffect(draft) { onRegisterSave { save() } }

    val overscroll = rememberCupertinoOverscrollEffect()
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .cupertinoOverscroll(overscroll),
        contentPadding = PaddingValues(bottom = bottomPadding),
        overscrollEffect = overscroll,
    ) {
        section {
            labeledPicker("类型", draft.type, POLICY_TYPES, onChange = { onDraftChange(draft.copy(type = it)) }, onPick = onPick)
            labeledField("值", draft.value) { draft = draft.copy(value = it.trim()) }
            labeledPicker("动作", draft.action, POLICY_ACTIONS, onChange = { onDraftChange(draft.copy(action = it)) }, onPick = onPick)
            if (error != null) labeledRow("错误", error ?: "")
        }
        item {
            CupertinoText(
                "类型决定匹配方式；值只填目标；动作：直连/代理/拦截。规则自上而下按顺序匹配。",
                modifier = Modifier.padding(horizontal = 36.dp, vertical = 2.dp),
                style = CupertinoTheme.typography.footnote.copy(
                    color = CupertinoTheme.colorScheme.secondaryLabel,
                ),
            )
        }
        section(title = { CupertinoText("分享与链接".sectionTitle()) }) {
            actionRow("复制规则 JSON") {
                clipboard.setText(AnnotatedString(ExportFormatter.policyJson(draft)))
            }
        }
        if (original != null) {
            section {
                actionRow("删除规则", destructive = true) {
                    vm.removePolicy(index)
                    onBack()
                }
            }
        }
    }
}

private fun formatSpeedUi(bytesPerSecond: Double): String = when {
    bytesPerSecond < 1024 -> "${bytesPerSecond.toInt()} B/s"
    bytesPerSecond < 1024 * 1024 -> "%.0f KB/s".format(bytesPerSecond / 1024)
    else -> "%.1f MB/s".format(bytesPerSecond / 1024 / 1024)
}
