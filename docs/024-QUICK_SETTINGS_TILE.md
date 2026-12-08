# 控制中心 VPN 快捷开关

## 需求

- 在「全局 → 共享」分组下方单独新增一个分组，放一个蓝色文字的按钮，用来把 VPN 快捷开关添加到 Android 控制中心（快捷设置）。
- 快捷开关的功能必须与应用内「启用 VPN」开关**完全一致**：只切换 `tunEnabled`，不改动其它配置。例如用户原来开启了状态栏速度通知，通过快捷开关开/关 VPN 后仍然保持开启；原来没开就仍然没开。
- 图标不要求特定样式，使用简单的单色矢量图。

## 实现

- `app/src/main/java/com/lightpeak/app/vpn/VpnTileService.kt`
  - `TileService` 子类，`onStartListening` 时收集 `VpnState.connected` 实时更新 tile 状态（ACTIVE / INACTIVE，Android 10+ 带「已连接 / 未连接」副标题）。
  - 点击时读取 Room 里的最新配置，以 `global.tunEnabled` 判断方向（与应用内开关的判断一致，不看连接状态）；只写 `tunEnabled`，其它字段原样保留。
  - 无节点、或尚未授予 VPN 权限时，拉起 `MainActivity` 并带上 `EXTRA_TOGGLE_VPN`，由主界面执行与开关相同的提示 / 授权流程；授权后由主界面继续启用。
  - 若系统禁止从快捷开关直接启动前台服务（Android 12+ 个别机型），回滚 `tunEnabled` 并拉起主界面，避免开关状态与实际不一致。
- `app/src/main/java/com/lightpeak/app/vpn/ServiceController.kt`
  - 从 `MainViewModel.applyServiceFlagsFromDb()` 抽出的服务动作决策：全关 → STOP；仅速度通知且未运行 → 不启动；其余 → RESTART，并把最新配置快照随 Intent 传给服务。
  - 主界面开关与快捷开关**共用这一处实现**，防止两条路径行为漂移。
- `MainActivity.kt`
  - 新增 `EXTRA_TOGGLE_VPN`：冷启动走 `onCreate`，已存在实例走 `onNewIntent`（`CLEAR_TOP`）。
  - 等 `configLoaded` 完成后才执行 `toggleVpn()`，避免冷启动把「配置尚未加载」误判成「没有节点」。
- `ui/QuickSettings.kt`
  - Android 13（API 33）及以上调用 `StatusBarManager.requestAddTileService()` 弹出系统添加确认；按结果写日志（已添加 / 已存在 / 失败）。
  - 低版本无法通过公开 API 自动添加，弹 Cupertino 对话框提示手动编辑控制中心。
- `ui/GlobalScreen.kt`
  - 「共享」分组下方新增「控制中心」分组与蓝色按钮「添加『VPN 开关』到控制中心」。
- `AndroidManifest.xml`
  - 声明 `VpnTileService`：`BIND_QUICK_SETTINGS_TILE` 权限、`QS_TILE` intent-filter、`TOGGLEABLE_TILE` meta-data（点击不收起面板）。
  - 新增 `res/drawable/ic_vpn_tile.xml` 单色盾牌图标，由系统着色。
- 不新增任何权限。

## 验收标准（AC）

1. 快捷开关只修改 `tunEnabled`；状态栏速度通知、端口代理、共享给局域网、节点、策略等配置保持不变。
2. 快捷开关开/关后的服务行为与应用内「启用 VPN」开关一致（同一份 `ServiceController` 决策）。
3. tile 的激活状态跟随实际 VPN 连接状态，不只看持久化开关。
4. 没有节点时点击快捷开关不静默失败：拉起主界面并显示与开关相同的「请先添加节点」提示。
5. VPN 权限未授予时，快捷开关拉起主界面走系统授权流程，不在后台强行启动服务。
6. **不要**为了快捷开关去改其它配置项或新增配置字段。
7. Android 13+ 的按钮调用 `requestAddTileService`；更低版本只提示手动添加，不假装已添加。
8. 不新增权限；图标保持单色矢量，由系统着色。

## 验证记录（2026-12-08）

- `:app:compileDebugKotlin`、`:app:testDebugUnitTest` 通过；Manifest 合并结果包含 `VpnTileService`。
- Pixel_3 / Android 10（API 29）模拟器：
  - 全局页出现「控制中心」分组与蓝色按钮；
  - 点击按钮弹出「手动添加 VPN 开关」说明对话框（API 29 无自动添加接口）；
  - 用 `cmd statusbar add-tile` 添加真实 tile 后 `click-tile`，应用被拉起并进入与应用内开关相同的流程（系统 VPN 授权对话框）。
- Android 13+ 的 `requestAddTileService` 添加流程与快捷开关的端到端行为由用户在真机验证；模拟器验证成本较高，未强行跑完。
