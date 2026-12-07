package com.lightpeak.app.vm

import android.app.Application
import android.net.VpnService
import android.content.Intent
import android.os.Build
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lightpeak.app.data.AppConfig
import com.lightpeak.app.data.ConfigRepository
import com.lightpeak.app.data.GlobalConfig
import com.lightpeak.app.data.PolicyConfig
import com.lightpeak.app.data.ServerConfig
import com.lightpeak.app.data.ServerResult
import com.lightpeak.app.data.ShareFormatter
import com.lightpeak.app.data.defaultServer
import com.lightpeak.app.data.newId
import com.lightpeak.app.data.SubscriptionConfig
import com.lightpeak.app.data.UNGROUPED_GROUP
import com.lightpeak.app.vpn.LightPeakVpnService
import com.lightpeak.app.vpn.VpnState
import com.lightpeak.app.vpn.XrayController
import gobridge.Gobridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

import kotlinx.serialization.json.Json
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@Serializable
data class SpeedResult(val latencyMs: Int, val speedBps: Double)

/** Live test status for a server; kept in the VM so it survives screen recomposition. */
data class ServerTestState(
    val running: Boolean = false,
    val failed: Boolean = false,
    val message: String = "",
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    // gomobile/Go reads default-valued fields (e.g. port=443) that kotlinx
    // omits by default, so bridge payloads must encode defaults explicitly.
    private val jsonFull = Json { encodeDefaults = true }
    private val repository = ConfigRepository(app)

    // 所有写串行化：读改写都基于 DB 最新快照，避免 Flow 异步回填导致旧值覆盖。
    private val writeMutex = Mutex()

    private val _config = MutableStateFlow(AppConfig())
    val config: StateFlow<AppConfig> = _config.asStateFlow()
    // 冷启动首帧：UI 可据此避免用空配置渲染列表。
    private val _configLoaded = MutableStateFlow(false)
    val configLoaded: StateFlow<Boolean> = _configLoaded.asStateFlow()
    private val _testStates = MutableStateFlow<Map<String, ServerTestState>>(emptyMap())
    val testStates: StateFlow<Map<String, ServerTestState>> = _testStates.asStateFlow()

    val selectedTab = mutableStateOf(0)
    val vpnConnected = mutableStateOf(false)
    // upBytes/downBytes are cumulative counters; upSpeed/downSpeed are the
    // derived bytes-per-second values shown in the connection section.
    val upBytes = mutableStateOf(0L)
    val downBytes = mutableStateOf(0L)
    val upSpeed = mutableStateOf(0L)
    val downSpeed = mutableStateOf(0L)
    private val upWindow = SpeedWindow()
    private val downWindow = SpeedWindow()
    val logs = mutableStateListOf<String>()
    val configError = mutableStateOf<String?>(null)
    // UI alerts: enabling a service with no nodes, and deleting an active node.
    val noServerAlert = mutableStateOf(false)
    val pendingServerDeleteIds = mutableStateOf<Set<String>>(emptySet())
    val pendingSubscriptionDeleteIds = mutableStateOf<Set<String>>(emptySet())

    init {
        viewModelScope.launch {
            var first = true
            repository.observeConfig().collect { cfg ->
                _config.value = cfg
                _configLoaded.value = true
                // 冷启动恢复只在第一次聚合发出时做一次，避免把"用户添加了首个节点"
                // 误当成"进程重启"。
                if (first) {
                    first = false
                    restoreServiceState(cfg)
                }
            }
        }
        viewModelScope.launch {
            VpnState.connected.collect { vpnConnected.value = it }
        }
        viewModelScope.launch {
            VpnState.uplink.collect { upBytes.value = it }
        }
        viewModelScope.launch {
            VpnState.downlink.collect { downBytes.value = it }
        }
        viewModelScope.launch {
            VpnState.lastError.collect { error -> error?.let { appendLog(it) } }
        }
        viewModelScope.launch {
            while (isActive) {
                if (VpnState.connected.value) {
                    val up = XrayController.uplink()
                    val down = XrayController.downlink()
                    VpnState.uplink.value = up
                    VpnState.downlink.value = down
                    upSpeed.value = upWindow.add(up)
                    downSpeed.value = downWindow.add(down)
                } else {
                    upWindow.reset()
                    downWindow.reset()
                    upSpeed.value = 0
                    downSpeed.value = 0
                }
                delay(1000)
            }
        }
    }

    /**
     * Cold start: bring the foreground service back in line with the persisted
     * switches. Android kills it when the process is force-stopped or the device
     * reboots (START_NOT_STICKY), so the saved config alone is not enough —
     * without this the UI shows VPN/proxy as "on" while nothing is running.
     */
    private fun restoreServiceState(cfg: AppConfig) {
        if (cfg.servers.isEmpty()) {
            // 持久化的开关还在但没有节点：清掉开关，避免 UI 显示"已开启"却无服务。
            if (cfg.global.tunEnabled || cfg.global.proxyEnabled) {
                write {
                    repository.updateGlobal { it.copy(tunEnabled = false, proxyEnabled = false) }
                }
            }
            return
        }
        val g = cfg.global
        if (!g.tunEnabled && !g.proxyEnabled) return
        if (g.tunEnabled && VpnService.prepare(getApplication()) != null) {
            // Permission was revoked while the app was gone; don't start a
            // service that would fail to establish the TUN. The user can
            // re-enable VPN manually, which triggers the permission prompt.
            appendLog("VPN 权限已失效，请手动重新开启 VPN")
            return
        }
        viewModelScope.launch { applyServiceFlagsFromDb() }
    }

    // ---- 写路径辅助 ----

    /** 统一结果回填：成功清空 configError，失败写入错误并追加日志（语义同旧 saveConfig）。 */
    private fun handleWriteResult(result: Result<Unit>) {
        result.onSuccess { configError.value = null }
            .onFailure { e ->
                val message = e.message ?: "配置保存失败"
                configError.value = message
                appendLog(message)
            }
    }

    /** 测速结果落库失败不是"配置保存失败"：只记日志，不污染 configError。 */
    private fun handleSpeedWriteResult(result: Result<Unit>) {
        result.onFailure { e -> appendLog("测速结果保存失败：${e.message ?: "未知错误"}") }
    }

    private enum class ServiceAction { NONE, RESTART, RETRY_IF_IDLE }

    private suspend fun <T> withWriteLock(block: suspend () -> T): T = writeMutex.withLock { block() }

    /** DB 最新快照，供读改写使用；禁止在主线程直接调用 currentConfig()。 */
    private suspend fun freshConfig(): AppConfig = withContext(Dispatchers.IO) { repository.currentConfig() }

    /**
     * 写操作统一入口：串行执行、回填错误，并只在写成功后按最新 DB 快照重启服务。
     */
    // action 放最后：既支持 write { ... }，也支持 write(service = ...) { ... } 尾随 lambda。
    private fun write(service: ServiceAction = ServiceAction.NONE, action: suspend () -> Result<Unit>) {
        viewModelScope.launch {
            val result = withWriteLock { action() }
            handleWriteResult(result)
            if (result.isSuccess && service != ServiceAction.NONE) {
                val shouldRun = when (service) {
                    ServiceAction.NONE -> false
                    ServiceAction.RESTART -> true
                    ServiceAction.RETRY_IF_IDLE -> {
                        val g = freshConfig().global
                        (g.tunEnabled || g.proxyEnabled) &&
                            !VpnState.connected.value && !VpnState.proxyConnected.value
                    }
                }
                if (shouldRun) applyServiceFlagsFromDb()
            }
        }
    }

    /** 顺序执行多个领域写：任一失败即短路；调用方负责补偿。 */
    private suspend fun runWrites(vararg actions: suspend () -> Result<Unit>): Result<Unit> {
        for (action in actions) {
            val result = action()
            if (result.isFailure) return result
        }
        return Result.success(Unit)
    }

    private suspend fun runWrites(actions: List<suspend () -> Result<Unit>>): Result<Unit> =
        runWrites(*actions.toTypedArray())

    /** domainResolution 是唯一真源；domainStrategy 只在这里派生，失败时回滚。 */
    private suspend fun persistDomainResolution(value: String): Result<Unit> {
        val previous = freshConfig().domainResolution
        val strategy = if (value == "resolve") "ipifnonmatch" else "asis"
        val first = repository.setDomainResolution(value)
        if (first.isFailure) return first
        val second = repository.updateGlobal { it.copy(domainStrategy = strategy) }
        if (second.isFailure) repository.setDomainResolution(previous)
        return second
    }

    fun updateGlobal(block: (GlobalConfig) -> GlobalConfig) {
        write(service = ServiceAction.RESTART) {
            // 数据层单事务更新 global 行 + dns_providers 表；block 收到的是 DB 最新快照。
            val resolution = freshConfig().domainResolution
            repository.atomicUpdateGlobalWithDns { current ->
                // 即使调用方误写 domainStrategy，也按 domainResolution 纠正，保持单真源。
                val next = block(current)
                next.copy(
                    domainStrategy = if (resolution == "resolve") "ipifnonmatch" else "asis",
                )
            }
        }
    }

    // ---- Subscription group filtering (需求一) ----

    /** Server ids that belong to a currently visible group. */
    val visibleServerIds: Set<String>
        get() = _config.value.servers
            .filter { server ->
                val group = server.subscriptionId.ifBlank { UNGROUPED_GROUP }
                group in _config.value.visibleGroups
            }
            .map { it.id }
            .toSet()

    /**
     * Persist the group filter page in one shot: both the visible groups and
     * the subscription display order come from the page's staged state, so
     * Back can discard either without touching the config.
     * UNGROUPED is forced in, and the active node is cleared if its group is
     * no longer visible (active node must be visible).
     */
    fun setVisibleGroups(groups: Set<String>) {
        write(service = ServiceAction.RESTART) {
            val fresh = freshConfig()
            val subIds = fresh.subscriptions.map { it.id }.toSet()
            val nextVisible = (groups + UNGROUPED_GROUP).intersect(subIds + UNGROUPED_GROUP)
            val active = fresh.servers.firstOrNull { it.id == fresh.activeId }
            val activeGroup = active?.subscriptionId?.ifBlank { UNGROUPED_GROUP }
            val nextActiveId = if (activeGroup != null && activeGroup in nextVisible) fresh.activeId else ""
            val actions = mutableListOf<suspend () -> Result<Unit>>()
            actions.add { repository.setVisibleGroups(nextVisible) }
            actions.add { repository.setActive(nextActiveId) }
            if (nextActiveId.isEmpty()) {
                // 激活节点不可见：显式关闭开关，让服务按最新快照走 STOP。
                actions.add { repository.updateGlobal { it.copy(tunEnabled = false, proxyEnabled = false) } }
            }
            val result = runWrites(actions)
            if (result.isFailure) {
                repository.setVisibleGroups(fresh.visibleGroups)
                repository.setActive(fresh.activeId)
                repository.updateGlobal { fresh.global }
            }
            result
        }
    }

    // ---- Routing policy (需求二/三) ----

    fun setRouteMode(mode: String) {
        val valid = setOf("dest-whitelist", "dest-blacklist", "app-whitelist", "app-blacklist")
        if (mode !in valid) return
        write { repository.setRouteMode(mode) }
    }

    fun setDomainResolution(value: String) {
        if (value !in setOf("none", "resolve")) return
        write { persistDomainResolution(value) }
    }

    fun setAppWhitelist(packages: Set<String>) {
        write { repository.setAppWhitelist(packages) }
    }

    fun setAppBlacklist(packages: Set<String>) {
        write { repository.setAppBlacklist(packages) }
    }

    /**
     * Batch-save the whole route policy page in one go. All domain writes are
     * executed sequentially in one coroutine so Back/Cancel still discards the
     * staged state; a failure rolls the earlier steps back.
     */
    fun saveRoutePolicy(
        mode: String,
        domainResolution: String,
        whitelist: Set<String>,
        blacklist: Set<String>,
        routeAds: Boolean,
    ) {
        if (mode !in setOf("dest-whitelist", "dest-blacklist", "app-whitelist", "app-blacklist")) return
        if (domainResolution !in setOf("none", "resolve")) return
        write(service = ServiceAction.RESTART) {
            val fresh = freshConfig()
            val result = runWrites(
                { repository.setRouteMode(mode) },
                { persistDomainResolution(domainResolution) },
                { repository.setAppWhitelist(whitelist) },
                { repository.setAppBlacklist(blacklist) },
                // 只改单列，不能用旧快照整行回写（会覆盖 domainStrategy）。
                { repository.updateGlobal { it.copy(routeAds = routeAds) } },
            )
            if (result.isFailure) {
                runWrites(
                    { repository.setRouteMode(fresh.routeMode) },
                    { persistDomainResolution(fresh.domainResolution) },
                    { repository.setAppWhitelist(fresh.appWhitelist) },
                    { repository.setAppBlacklist(fresh.appBlacklist) },
                    { repository.updateGlobal { fresh.global } },
                )
            }
            result
        }
    }

    /** Speed-test all given servers serially; returns the number succeeded. */
    suspend fun testServers(servers: List<ServerConfig>): Int = withContext(Dispatchers.IO) {
        var ok = 0
        servers.forEach { if (testServer(it)) ok++ }
        ok
    }

    /**
     * 按最新 DB 快照决定服务动作，并把快照随 Intent 传给服务：
     * 服务不再在主线程读 DB，也不会读到写之前的旧开关。
     */
    private suspend fun applyServiceFlagsFromDb() {
        val cfg = freshConfig()
        val g = cfg.global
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
        val intent = Intent(getApplication(), LightPeakVpnService::class.java).apply {
            this.action = action
            putExtra(LightPeakVpnService.EXTRA_CONFIG_JSON, jsonFull.encodeToString(cfg))
        }
        // ACTION_STOP never calls startForeground(), so it must not be sent via
        // startForegroundService(): Android 8+ kills the process when a
        // foreground service fails to call startForeground() within 5s.
        val needsForeground = action != LightPeakVpnService.ACTION_STOP
        if (needsForeground && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getApplication<Application>().startForegroundService(intent)
        } else {
            getApplication<Application>().startService(intent)
        }
    }

    fun setVpnEnabled(enabled: Boolean) {
        updateGlobal { cfg -> cfg.copy(tunEnabled = enabled) }
    }

    fun setProxyEnabled(enabled: Boolean) {
        updateGlobal { cfg -> cfg.copy(proxyEnabled = enabled) }
    }

    fun setSpeedNotification(enabled: Boolean) {
        updateGlobal { cfg -> cfg.copy(speedNotification = enabled) }
    }

    fun setListenPort(port: String) {
        val value = port.trim().toIntOrNull()
        if (value == null || value !in 1..65535) {
            appendLog("端口必须是 1–65535 的数字")
            return
        }
        updateGlobal { cfg -> cfg.copy(listenPort = value.toString()) }
    }

    fun setAllowLan(enabled: Boolean) {
        updateGlobal { cfg -> cfg.copy(allowLan = enabled) }
    }

    // policies 已拆到独立表，必须走 replacePolicies 而不是 updateGlobal。
    fun addPolicy(policy: PolicyConfig) {
        write {
            val fresh = freshConfig()
            repository.replacePolicies(fresh.global.policies + policy)
        }
    }

    fun updatePolicy(index: Int, policy: PolicyConfig) {
        write {
            val fresh = freshConfig()
            repository.replacePolicies(
                fresh.global.policies.mapIndexed { i, p -> if (i == index) policy else p },
            )
        }
    }

    fun removePolicy(index: Int) {
        write {
            val fresh = freshConfig()
            repository.replacePolicies(fresh.global.policies.filterIndexed { i, _ -> i != index })
        }
    }

    fun addServer(server: ServerConfig = defaultServer()) {
        write(service = ServiceAction.RETRY_IF_IDLE) {
            val fresh = freshConfig()
            val activeId = if (fresh.activeId.isEmpty()) server.id else fresh.activeId
            runWrites(
                { repository.upsertServer(server) },
                { repository.setActive(activeId) },
            )
        }
    }

    /**
     * Import clipboard text as nodes: a share link, multiple share links, or a
     * Base64 subscription body. Imported nodes go to the "ungrouped" group
     * (subscriptionId left blank), which is always visible in the server list.
     */
    fun importText(text: String) {
        if (text.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val parser = Json { ignoreUnknownKeys = true }
            val imported = try {
                parser.decodeFromString<List<ServerConfig>>(Gobridge.parseSubscription(text))
            } catch (e: Exception) {
                try {
                    listOf(parser.decodeFromString<ServerConfig>(Gobridge.parseShareLink(text.trim())))
                } catch (e2: Exception) {
                    // Both parsers failed: report to the log instead of throwing
                    // from a Compose onClick.
                    withContext(Dispatchers.Main) {
                        appendLog("导入失败：${e2.message ?: e.message ?: "无法识别的内容"}")
                    }
                    return@launch
                }
            }
            // Go assigns fresh ids; keep a Kotlin fallback so no blank id is persisted.
            val normalized = imported.map {
                it.copy(id = it.id.ifBlank { newId() }, subscriptionId = "")
            }
            val result = withWriteLock {
                val fresh = freshConfig()
                val activeId = if (fresh.activeId.isEmpty()) {
                    normalized.firstOrNull()?.id ?: ""
                } else {
                    fresh.activeId
                }
                runWrites(
                    { normalized.forEach { repository.upsertServer(it) }; Result.success(Unit) },
                    { repository.setActive(activeId) },
                )
            }
            withContext(Dispatchers.Main) {
                handleWriteResult(result)
                if (result.isSuccess) {
                    appendLog("从剪贴板导入 ${normalized.size} 个节点")
                    // Retry an enable that previously failed on an empty list,
                    // without disturbing a connection that is already up.
                    val g = _config.value.global
                    if ((g.tunEnabled || g.proxyEnabled) &&
                        !VpnState.connected.value && !VpnState.proxyConnected.value
                    ) {
                        applyServiceFlagsFromDb()
                    }
                }
            }
        }
    }

    fun removeServer(id: String) {
        write {
            val current = freshConfig()
            val remaining = current.servers.filterNot { it.id == id }
            val nextActiveId = if (current.activeId == id) {
                remaining.firstOrNull()?.id ?: ""
            } else current.activeId
            runWrites(
                { repository.deleteServers(setOf(id)) },
                { repository.setActive(nextActiveId) },
            )
        }
    }

    /**
     * Deleting an active node needs confirmation because it also stops the
     * VPN/proxy. Returns true when removal already happened, false when the UI
     * is waiting for the user to confirm or cancel.
     */
    fun requestRemoveServer(id: String): Boolean = requestRemoveServers(setOf(id))

    fun requestRemoveServers(ids: Set<String>): Boolean {
        if (ids.isEmpty()) return true
        if (_config.value.activeId in ids) {
            pendingServerDeleteIds.value = ids
            return false
        }
        removeServers(ids)
        return true
    }

    fun confirmRemoveServers() {
        val ids = pendingServerDeleteIds.value
        if (ids.isEmpty()) return
        pendingServerDeleteIds.value = emptySet()
        write(service = ServiceAction.RESTART) {
            val current = freshConfig()
            val remaining = current.servers.filterNot { it.id in ids }
            val nextActiveId = if (remaining.any { it.id == current.activeId }) {
                current.activeId
            } else {
                remaining.firstOrNull()?.id ?: ""
            }
            // The active node is gone: bring the services down before deleting it.
            val result = runWrites(
                { repository.updateGlobal { it.copy(tunEnabled = false, proxyEnabled = false) } },
                { repository.deleteServers(ids) },
                { repository.setActive(nextActiveId) },
            )
            if (result.isFailure) {
                // 补偿：恢复开关、节点、测速结果与激活项。
                val removed = current.servers.filter { it.id in ids }
                val removedResults = current.results.filterKeys { it in ids }
                runWrites(
                    { repository.updateGlobal { current.global } },
                    { removed.forEach { server -> repository.upsertServer(server) }; Result.success(Unit) },
                    { repository.updateResults(removedResults) },
                    { repository.setActive(current.activeId) },
                )
            }
            result
        }
    }

    fun cancelRemoveServers() {
        pendingServerDeleteIds.value = emptySet()
    }

    /** Deleting a subscription also drops its nodes, including the active one. */
    fun requestRemoveSubscription(id: String): Boolean = requestRemoveSubscriptions(setOf(id))

    fun requestRemoveSubscriptions(ids: Set<String>): Boolean {
        if (ids.isEmpty()) return true
        val active = _config.value.servers.firstOrNull { it.id == _config.value.activeId }
        if (active != null && active.subscriptionId in ids) {
            pendingSubscriptionDeleteIds.value = ids
            return false
        }
        removeSubscriptions(ids)
        return true
    }

    fun confirmRemoveSubscriptions() {
        val ids = pendingSubscriptionDeleteIds.value
        if (ids.isEmpty()) return
        pendingSubscriptionDeleteIds.value = emptySet()
        write(service = ServiceAction.RESTART) {
            val current = freshConfig()
            val remaining = current.servers.filterNot { it.subscriptionId in ids }
            val nextActiveId = if (remaining.any { it.id == current.activeId }) {
                current.activeId
            } else {
                remaining.firstOrNull()?.id ?: ""
            }
            val result = runWrites(
                { repository.updateGlobal { it.copy(tunEnabled = false, proxyEnabled = false) } },
                { repository.deleteSubscriptions(ids) },
                { repository.setActive(nextActiveId) },
            )
            if (result.isFailure) {
                val removedSubs = current.subscriptions.filter { it.id in ids }
                val removedServers = current.servers.filter { it.subscriptionId in ids }
                val removedResults = current.results.filterKeys { it in removedServers.map { s -> s.id } }
                runWrites(
                    { repository.updateGlobal { current.global } },
                    { removedSubs.forEach { sub -> repository.upsertSubscription(sub) }; Result.success(Unit) },
                    { removedServers.forEach { server -> repository.upsertServer(server) }; Result.success(Unit) },
                    { repository.updateResults(removedResults) },
                    { repository.setActive(current.activeId) },
                )
            }
            result
        }
    }

    fun cancelRemoveSubscriptions() {
        pendingSubscriptionDeleteIds.value = emptySet()
    }

    fun updateServer(server: ServerConfig) {
        write { repository.upsertServer(server) }
    }

    fun setActive(id: String) {
        write(service = ServiceAction.RESTART) { repository.setActive(id) }
    }

    fun appendLog(line: String) {
        val stamp = java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))
        logs.add("$stamp  $line")
        if (logs.size > 200) logs.removeAt(0)
    }

    fun addSubscription(name: String, url: String) {
        val sub = SubscriptionConfig(
            id = newId(),
            name = name,
            url = url,
            createdAt = System.currentTimeMillis(),
        )
        // AC: a newly added subscription is checked in the group filter by
        // default, otherwise its nodes never appear in the server list.
        write {
            val fresh = freshConfig()
            runWrites(
                { repository.upsertSubscription(sub) },
                { repository.setVisibleGroups(fresh.visibleGroups + sub.id) },
            )
        }
    }

    /**
     * Measure a server through a temporary in-process proxy (sun-ray style),
     * storing both latency and download speed. Serial calls only: callers
     * await each result before starting the next so servers do not compete
     * for bandwidth.
     */
    suspend fun testServer(server: ServerConfig): Boolean = withContext(Dispatchers.IO) {
        withContext(Dispatchers.Main) {
            _testStates.value = _testStates.value + (server.id to ServerTestState(running = true))
        }
        val result = runCatching {
            val json = jsonFull.encodeToString(server)
            val raw = Gobridge.testServerThroughProxy(json)
            Json.decodeFromString<SpeedResult>(raw)
        }
        if (result.isSuccess) {
            val r = result.getOrThrow()
            // 结果表写入在 IO 完成，UI 状态与日志回到 Main（Result.onSuccess 的 lambda 非 suspend）。
            val writeResult = repository.updateResults(
                mapOf(
                    server.id to ServerResult(
                        latencyMs = r.latencyMs,
                        speedBps = r.speedBps,
                        testedAt = System.currentTimeMillis(),
                    ),
                ),
            )
            withContext(Dispatchers.Main) {
                handleSpeedWriteResult(writeResult)
                _testStates.value = _testStates.value + (server.id to ServerTestState())
                appendLog("节点「${server.name}」测速：${r.latencyMs} ms · ${formatSpeed(r.speedBps)}")
            }
        } else {
            withContext(Dispatchers.Main) {
                val msg = result.exceptionOrNull()?.message?.take(80) ?: "未知错误"
                _testStates.value = _testStates.value + (
                    server.id to ServerTestState(failed = true, message = msg)
                )
                appendLog("节点「${server.name}」测速失败：$msg")
            }
        }
        result.isSuccess
    }

    /** Backwards-compatible wrapper retained for the per-server menu action. */
    fun testLatency(server: ServerConfig) {
        viewModelScope.launch { testServer(server) }
    }

    private fun formatSpeed(bytesPerSecond: Double): String = when {
        bytesPerSecond <= 0 -> "0 B/s"
        bytesPerSecond < 1024 -> "${bytesPerSecond.toInt()} B/s"
        bytesPerSecond < 1024 * 1024 -> "%.1f KB/s".format(bytesPerSecond / 1024)
        else -> "%.1f MB/s".format(bytesPerSecond / 1024 / 1024)
    }

    /** 3-second integer-average speed window, mirroring the VPN notification. */
    private class SpeedWindow(private val size: Int = 3) {
        private val samples = mutableListOf<Long>()
        private var last: Long? = null

        fun add(total: Long): Long {
            val previous = last
            last = total
            if (previous == null) return 0
            samples.add((total - previous).coerceAtLeast(0))
            if (samples.size > size) samples.removeAt(0)
            return samples.sum() / samples.size
        }

        fun reset() {
            samples.clear()
            last = null
        }
    }

    /** 导出逻辑已抽到纯 JVM 的 [ShareFormatter]，这里只做委托，签名与文本逐字不变。 */
    fun shareServer(server: ServerConfig): String {
        val link = ShareFormatter.shareServer(server)
        if (link.isEmpty()) appendLog("生成分享链接失败：未知错误")
        return link
    }

    fun refreshAllSubscriptions() {
        _config.value.subscriptions.forEach { updateSubscription(it.id) }
    }

    /** 移除订阅并清除它导入的节点，避免留下孤儿配置。 */
    fun removeSubscription(id: String) {
        write {
            val current = freshConfig()
            val remaining = current.servers.filterNot { it.subscriptionId == id }
            val nextActiveId = if (remaining.any { it.id == current.activeId }) {
                current.activeId
            } else {
                remaining.firstOrNull()?.id ?: ""
            }
            runWrites(
                { repository.deleteSubscriptions(setOf(id)) },
                { repository.setActive(nextActiveId) },
            )
        }
    }

    /** 批量删除节点：若激活节点被删除，按 normalize 规则改指向剩余首个节点。 */
    fun removeServers(ids: Set<String>) {
        if (ids.isEmpty()) return
        write {
            val current = freshConfig()
            val remaining = current.servers.filterNot { it.id in ids }
            val nextActiveId = if (remaining.any { it.id == current.activeId }) {
                current.activeId
            } else {
                remaining.firstOrNull()?.id ?: ""
            }
            runWrites(
                { repository.deleteServers(ids) },
                { repository.setActive(nextActiveId) },
            )
        }
    }

    /** 批量删除订阅，同时清除这些订阅导入的节点。 */
    fun removeSubscriptions(ids: Set<String>) {
        if (ids.isEmpty()) return
        write {
            val current = freshConfig()
            val remaining = current.servers.filterNot { it.subscriptionId in ids }
            val nextActiveId = if (remaining.any { it.id == current.activeId }) {
                current.activeId
            } else {
                remaining.firstOrNull()?.id ?: ""
            }
            runWrites(
                { repository.deleteSubscriptions(ids) },
                { repository.setActive(nextActiveId) },
            )
        }
    }

    /** 批量删除策略：按索引倒序删除，避免前面的删除导致后面的索引漂移。 */
    fun removePolicies(indices: Set<Int>) {
        if (indices.isEmpty()) return
        write {
            val fresh = freshConfig()
            repository.replacePolicies(fresh.global.policies.filterIndexed { i, _ -> i !in indices })
        }
    }

    /** 批量生成分享链接，逐行拼接为可复制文本。坏节点仍占一行。 */
    fun shareServers(servers: List<ServerConfig>): String =
        servers.joinToString("\n") { shareServer(it) }

    /** 编辑订阅名称与地址。 */
    fun updateSubscriptionInfo(id: String, name: String, url: String) {
        write {
            val fresh = freshConfig()
            val sub = fresh.subscriptions.firstOrNull { it.id == id } ?: return@write Result.success(Unit)
            repository.upsertSubscription(
                sub.copy(
                    name = name,
                    url = url,
                    updatedAt = 0,
                    serverCount = 0,
                    lastError = "",
                ),
            )
        }
    }

    /** Refresh one subscription; parsing happens on the IO thread. */
    fun updateSubscription(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val sub = freshConfig().subscriptions.firstOrNull { it.id == id } ?: return@launch
            val parser = Json { ignoreUnknownKeys = true }
            val incoming: List<ServerConfig>
            try {
                val current = freshConfig()
                val previous = current.servers.filter { it.subscriptionId == sub.id }
                incoming = parser.decodeFromString<List<ServerConfig>>(
                    Gobridge.fetchSubscription(sub.url, sub.name),
                ).map { node ->
                    val key = "${node.protocol}|${node.address}|${node.port}"
                    val existing = previous.firstOrNull {
                        "${it.protocol}|${it.address}|${it.port}" == key
                    }
                    node.copy(
                        id = existing?.id?.takeIf { it.isNotBlank() }
                            ?: node.id.takeIf { it.isNotBlank() }
                            ?: newId(),
                        subscriptionId = sub.id,
                    )
                }
            } catch (e: Exception) {
                val safeUrl = sanitizeUrl(sub.url)
                val message = "订阅「${sub.name}」更新失败（$safeUrl）"
                withContext(Dispatchers.Main) {
                    withWriteLock {
                        // 订阅可能已在拉取期间被删除：用 DB 快照确认，避免写回孤儿数据。
                        val failed = freshConfig().subscriptions.firstOrNull { it.id == id }
                        if (failed != null) {
                            handleWriteResult(repository.upsertSubscription(failed.copy(lastError = message)))
                        }
                    }
                    appendLog("订阅更新失败：$message")
                }
                return@launch
            }
            withWriteLock {
                // 写回前再次以 DB 快照复核：拉取期间被删则丢弃结果。
                val current = freshConfig()
                if (current.subscriptions.none { it.id == id }) {
                    withContext(Dispatchers.Main) { appendLog("订阅「${sub.name}」已删除，放弃更新结果") }
                    return@withWriteLock
                }
                val oldIds = current.servers.filter { it.subscriptionId == id }.map { it.id }.toSet()
                val incomingIds = incoming.map { it.id }.toSet()
                // 只删差集：保留节点的测速结果不会被级联清掉。
                val staleIds = oldIds - incomingIds
                val newServers = current.servers.filterNot { it.subscriptionId == id } + incoming
                val activeId = if (newServers.any { it.id == current.activeId }) {
                    current.activeId
                } else {
                    // Fresh install / never picked one: first imported node wins.
                    newServers.firstOrNull()?.id ?: ""
                }
                val updatedSub = current.subscriptions.first { it.id == id }.copy(
                    updatedAt = System.currentTimeMillis() / 1000,
                    serverCount = incoming.size,
                    lastError = "",
                )
                // 数据层单事务：只删差集，保留未变节点的测速结果；无半更新状态。
                val writeResult = repository.replaceSubscriptionData(
                    subId = id,
                    staleIds = staleIds,
                    incoming = incoming,
                    updatedSub = updatedSub,
                    activeId = activeId,
                )
                withContext(Dispatchers.Main) {
                    handleWriteResult(writeResult)
                    // Retry an enable that previously failed on an empty list,
                    // without disturbing a connection that is already up.
                    if (writeResult.isSuccess &&
                        (current.global.tunEnabled || current.global.proxyEnabled) &&
                        !VpnState.connected.value && !VpnState.proxyConnected.value
                    ) {
                        applyServiceFlagsFromDb()
                    }
                    if (writeResult.isSuccess) {
                        appendLog("订阅「${sub.name}」更新 ${incoming.size} 个节点")
                    } else {
                        appendLog("订阅「${sub.name}」更新失败，已保留原配置")
                    }
                }
            }
        }
    }

    /** 只保留 scheme://host，去掉 userinfo、query 与 fragment。 */
    private fun sanitizeUrl(url: String): String = try {
        val uri = java.net.URI(url)
        val scheme = uri.scheme
        val host = uri.host
        if (scheme != null && host != null) "$scheme://$host" else "(无效订阅地址)"
    } catch (e: Exception) {
        "(无效订阅地址)"
    }

    fun clearLogs() {
        logs.clear()
    }
}
