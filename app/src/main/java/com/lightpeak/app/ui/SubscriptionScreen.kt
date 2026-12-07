package com.lightpeak.app.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import com.lightpeak.app.data.ExportFormatter
import com.lightpeak.app.vm.MainViewModel
import io.github.robinpcrd.cupertino.CupertinoText
import io.github.robinpcrd.cupertino.ExperimentalCupertinoApi
import io.github.robinpcrd.cupertino.section.link
import io.github.robinpcrd.cupertino.section.section
import io.github.robinpcrd.cupertino.section.sectionTitle
import io.github.robinpcrd.cupertino.theme.CupertinoTheme

@OptIn(ExperimentalCupertinoApi::class)
@Composable
fun SubscriptionScreen(
    vm: MainViewModel,
    listState: androidx.compose.foundation.lazy.LazyListState,
    bottomPadding: Dp,
    onNavigate: (NavRoute) -> Unit,
    onRegisterActions: (List<MenuActionSpec>) -> Unit,
    onRegisterTopBarActions: (List<TopBarActionSpec>) -> Unit,
) {
    val config by vm.config.collectAsState()
    val subscriptions = config.subscriptions
    val clipboard = LocalClipboardManager.current
    val scanQr = rememberQrScanAction(
        onDecoded = { text ->
            if (text.startsWith("http://", ignoreCase = true) ||
                text.startsWith("https://", ignoreCase = true)
            ) {
                vm.addSubscription("新订阅", text)
            } else {
                vm.appendLog("二维码不是订阅地址，请在服务器页扫描节点二维码")
            }
        },
        onPermissionDenied = { vm.appendLog("相机权限未授予，无法扫描二维码") },
    )
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(subscriptions, selectionMode, selectedIds) {
        onRegisterActions(
            buildList {
                if (selectionMode) {
                    add(MenuActionSpec(if (selectedIds.size == subscriptions.size) "取消全选" else "全选") {
                        selectedIds = if (selectedIds.size == subscriptions.size) {
                            emptySet()
                        } else {
                            subscriptions.map { it.id }.toSet()
                        }
                    })
                    add(MenuActionSpec("更新选中订阅（${selectedIds.size}）") {
                        selectedIds.forEach { vm.updateSubscription(it) }
                    })
                    add(MenuActionSpec("删除选中订阅（${selectedIds.size}）", destructive = true, skipConfirm = true) {
                        if (vm.requestRemoveSubscriptions(selectedIds)) {
                            selectionMode = false
                            selectedIds = emptySet()
                        }
                    })
                } else {
                    add(MenuActionSpec("选择订阅") {
                        selectionMode = true
                        selectedIds = emptySet()
                    })
                    add(MenuActionSpec("更新全部订阅") { vm.refreshAllSubscriptions() })
                    add(MenuActionSpec("扫描二维码添加订阅") { scanQr() })
                    add(MenuActionSpec("粘贴订阅地址") {
                        clipboard.getText()?.text?.let { text ->
                            if (text.isNotBlank()) vm.addSubscription("新订阅", text.trim())
                        }
                    })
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
        section(title = { CupertinoText("订阅源".sectionTitle()) }) {
            if (subscriptions.isEmpty()) {
                labeledRow("列表", "还没有订阅")
            } else {
                subscriptions.forEach { sub ->
                    val captionText = if (sub.lastError.isNotBlank()) {
                        "错误：${sub.lastError}"
                    } else {
                        "${sub.serverCount} 个节点 · ${sub.url.ifBlank { "未设置地址" }}"
                    }
                    if (selectionMode) {
                        selectableRow(
                            title = sub.name,
                            caption = captionText,
                            checked = sub.id in selectedIds,
                        ) { checked ->
                            selectedIds = if (checked) selectedIds + sub.id else selectedIds - sub.id
                        }
                    } else {
                        swipeableSubscriptionRow(
                            title = sub.name,
                            caption = captionText,
                            itemKey = sub.id,
                            scrollableState = listState,
                            onEdit = { onNavigate(NavRoute("subscription-edit", id = sub.id)) },
                            onShare = {
                                clipboard.setText(androidx.compose.ui.text.AnnotatedString(ExportFormatter.subscriptionUrl(sub)))
                            },
                            onDelete = { vm.requestRemoveSubscription(sub.id) },
                        )
                    }
                }
            }
        }
    }
}