package com.lightpeak.app.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.lightpeak.app.data.ServerConfig
import com.lightpeak.app.data.UNGROUPED_GROUP
import com.lightpeak.app.vm.MainViewModel
import io.github.robinpcrd.cupertino.CupertinoText
import io.github.robinpcrd.cupertino.ExperimentalCupertinoApi
import io.github.robinpcrd.cupertino.icons.CupertinoIcons
import io.github.robinpcrd.cupertino.icons.outlined.Checkmark
import io.github.robinpcrd.cupertino.section.link
import io.github.robinpcrd.cupertino.section.section
import io.github.robinpcrd.cupertino.section.sectionTitle

private fun ServerConfig.groupId(): String = subscriptionId.ifBlank { UNGROUPED_GROUP }

@OptIn(ExperimentalCupertinoApi::class)
@Composable
fun ServerScreen(
    vm: MainViewModel,
    listState: androidx.compose.foundation.lazy.LazyListState,
    bottomPadding: Dp,
    onNavigate: (NavRoute) -> Unit,
    onRegisterActions: (List<MenuActionSpec>) -> Unit,
    onRegisterTopBarActions: (List<TopBarActionSpec>) -> Unit,
) {
    val config by vm.config.collectAsState()
    val servers = config.servers
    val visibleGroups = config.visibleGroups
    val activeId = config.activeId
    // All list-wide operations (test-all, select-all, batch actions) work on
    // this filtered set only; hidden groups never participate.
    val visibleServers = remember(servers, visibleGroups) {
        servers.filter { it.groupId() in visibleGroups }
    }
    val clipboard = LocalClipboardManager.current
    val scanQr = rememberQrScanAction(
        onDecoded = { text ->
            // 订阅拉取后端只接受 https，因此 https 一定是订阅地址；
            // http:// 可能是 HTTP 代理节点的分享链接，交给 importText 解析。
            if (text.startsWith("https://", ignoreCase = true)) {
                vm.appendLog("这是订阅地址，请在订阅页扫描")
            } else {
                vm.importText(text)
            }
        },
        onPermissionDenied = { vm.appendLog("相机权限未授予，无法扫描二维码") },
    )
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val testStates by vm.testStates.collectAsState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(servers, visibleServers, visibleGroups, activeId, selectionMode, selectedIds) {
        onRegisterActions(
            buildList {
                if (selectionMode) {
                    add(MenuActionSpec(if (selectedIds.size == visibleServers.size) "取消全选" else "全选") {
                        selectedIds = if (selectedIds.size == visibleServers.size) {
                            emptySet()
                        } else {
                            visibleServers.map { it.id }.toSet()
                        }
                    })
                    add(MenuActionSpec("测速选中节点（${selectedIds.size}）") {
                        scope.launch {
                            vm.testServers(visibleServers.filter { it.id in selectedIds })
                        }
                    })
                    add(MenuActionSpec("复制选中节点分享链接（${selectedIds.size}）") {
                        val text = vm.shareServers(visibleServers.filter { it.id in selectedIds })
                        if (text.isNotBlank()) clipboard.setText(AnnotatedString(text))
                    })
                    add(MenuActionSpec("删除选中节点（${selectedIds.size}）", destructive = true, skipConfirm = true) {
                        if (vm.requestRemoveServers(selectedIds)) {
                            selectionMode = false
                            selectedIds = emptySet()
                        }
                    })
                } else {
                    add(MenuActionSpec("选择节点") {
                        selectionMode = true
                        selectedIds = emptySet()
                    })
                    add(MenuActionSpec("一键测速（全部 ${visibleServers.size} 个节点）") {
                        scope.launch { vm.testServers(visibleServers) }
                    })
                    add(MenuActionSpec("从剪贴板导入节点 / 分享链接") {
                        clipboard.getText()?.text?.let { text ->
                            if (text.isNotBlank()) vm.importText(text)
                        }
                    })
                    add(MenuActionSpec("扫描二维码导入节点") { scanQr() })
                    // Editing the active node is done via the row's trailing
                    // chevron, not this menu. Test/share/delete of a single
                    // node live in the row's swipe menu.
                }
            },
        )
        onRegisterTopBarActions(
            if (selectionMode) {
                listOf(
                    TopBarActionSpec("完成") {
                        selectionMode = false
                        selectedIds = emptySet()
                    },
                )
            } else {
                emptyList()
            },
        )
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
        section {
            link(
                onClick = { onNavigate(NavRoute("group-filter")) },
                title = { CupertinoText("订阅分组") },
                caption = { CupertinoText("已选 ${visibleGroups.size} 个") },
            )
        }

        if (visibleServers.isEmpty()) {
            section {
                labeledRow(
                    "列表",
                    if (servers.isEmpty()) "还没有服务器" else "没有可见节点，请在订阅分组中勾选",
                )
            }
        } else {
            val byGroup = visibleServers.groupBy { it.groupId() }
            // Ungrouped pinned first, then subscriptions in config order.
            val groups = buildList {
                if (UNGROUPED_GROUP in visibleGroups) add(UNGROUPED_GROUP to "未分组")
                config.subscriptions.forEach { sub ->
                    val id = sub.id
                        if (id in visibleGroups) {
                            val name = config.subscriptions
                                .firstOrNull { it.id == id }
                                ?.name?.ifBlank { "未命名订阅" } ?: "未命名订阅"
                            add(id to name)
                        }
                    }
            }
            groups.forEach { (groupId, groupName) ->
                val groupServers = byGroup[groupId].orEmpty()
                if (groupServers.isEmpty()) return@forEach
                section(title = { CupertinoText(groupName.sectionTitle()) }) {
                    groupServers.forEach { server ->
                        val active = server.id == activeId
                        val title = server.name.ifBlank {
                            "${server.protocol} · ${server.address.ifBlank { "未命名" }}"
                        }
                        val result = config.results[server.id]
                        val testState = testStates[server.id]
                        val base = "${server.protocol.uppercase()} ${server.address}:${server.port}"
                        val captionText = when {
                            testState?.running == true -> "$base · 测速中…"
                            testState?.failed == true -> "$base · 测速失败"
                            result != null && (result.latencyMs > 0 || result.speedBps > 0) -> {
                                val parts = buildList {
                                    if (result.latencyMs > 0) add("${result.latencyMs} ms")
                                    if (result.speedBps > 0) add(formatSpeedUi(result.speedBps))
                                }
                                "$base · ${parts.joinToString(" / ")}"
                            }
                            else -> base
                        }
                        if (selectionMode) {
                            selectableServerRow(
                                title = title,
                                caption = captionText,
                                checked = server.id in selectedIds,
                            ) { checked ->
                                selectedIds = if (checked) selectedIds + server.id else selectedIds - server.id
                            }
                        } else {
                            swipeableServerRow(
                                title = title,
                                caption = captionText,
                                active = active,
                                activeIcon = CupertinoIcons.Outlined.Checkmark,
                                itemKey = server.id,
                                scrollableState = listState,
                                onSetActive = { vm.setActive(server.id) },
                                onEdit = { onNavigate(NavRoute("server-edit", id = server.id)) },
                                onTest = { scope.launch { vm.testServer(server) } },
                                onShare = { clipboard.setText(AnnotatedString(vm.shareServer(server))) },
                                onDelete = { vm.requestRemoveServer(server.id) },
                            )
                        }
                    }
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
