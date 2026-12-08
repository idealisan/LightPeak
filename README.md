# LightPeak

参考 [sun-ray](https://github.com/idealisan/sun-ray) 构建的**原生安卓 VPN 客户端**：Kotlin + Jetpack Compose，UI 使用 [compose-cupertino](https://github.com/RobinPcrd/compose-cupertino) 严格复刻 iOS 风格，网络内核沿用 sun-ray 的做法——**xray-core 以库形式嵌入同一进程**，通过 gomobile 打成 AAR 由 Kotlin 调用，不起子进程。

## 架构

```
Kotlin 进程
├─ UI：CupertinoTheme / CupertinoScaffold / CupertinoNavigationBar / section DSL
├─ ViewModel + StateFlow
├─ ConfigRepository：Room/SQLite（app-private databases/lightpeak.db，字段兼容 sunray.json）
└─ LightPeakVpnService（Android VpnService）
       │  VpnService.Builder.establish() → TUN fd
       │  addDisallowedApplication(packageName) 让本进程绕过隧道
       ▼
gobridge AAR（Go / gomobile）
├─ 从 sun-ray 移植：core.go / protocols.go / dns.go / policy*.go /
│  subscription_shared.go / sharelink.go / tun.go
├─ os.Setenv("xray.tun.fd", fd) → xray-core proxy/tun（Android 分支）
└─ serial.DecodeJSONConfig → core.New → instance.Start/Close
       ▼
xray-core（预构建 AAR，含 sun-ray 的补丁：geo 资产内存注入 + allowInsecure）
```

## 功能

- 四个 tab（全局 / 服务器 / 订阅 / 策略），日志入口在「全局」页二级菜单，信息架构对齐 sun-ray GUI
- iOS 风格：底部 Tab Bar、iOS Switch、分组列表、Large Title、深色模式、Dynamic Type
- `VpnService` 接管全局流量；本应用通过 `addDisallowedApplication` 绕过隧道，避免回环
- 13 种出站协议（vless / vmess / trojan / shadowsocks / socks / http / wireguard / hysteria / masque / freedom / blackhole / dns / loopback），传输层 tcp / ws / grpc / httpupgrade，TLS / REALITY
- CN / 广告分流、DNS 预设、策略规则、订阅导入、分享链接解析
- 从剪贴板或二维码导入节点与订阅（扫描使用 ZXing，相机权限仅在首次扫码时申请）；编辑页可把节点分享链接、订阅地址生成二维码分享（最低容错率 L）
- 端口代理同时支持 SOCKS5 与 HTTP；全局页显示并一键复制本机局域网 IP，便于共享到其它设备
- 控制中心 VPN 快捷开关（Android 13+ 可在应用内一键添加；行为与「启用 VPN」开关一致，只切换 VPN，不改其它配置）
- 实时流量统计与内核日志面板

## 构建

要求：JDK 17、Android SDK Platform 36、Android NDK `29.0.14033849`（仅重新生成 AAR 时需要）。

```bash
# arm64-v8a（默认）
./gradlew :app:assembleDebug
# 输出：app/build/outputs/apk/debug/app-debug.apk

# x86_64（模拟器 / Intel 设备）
./gradlew :app:assembleDebug -Plightpeak.abi=x86_64
# PowerShell：先设 $env:ORG_GRADLE_PROJECT_lightpeak.abi='x86_64'，再执行 ./gradlew :app:assembleDebug
```

项目支持 **arm64-v8a** 与 **x86_64** 两种 ABI；其他 ABI 暂不支持。两个 ABI 的 AAR 都是预构建产物，日常构建无需 Go 工具链。

签名 release 构建需要提供四个环境变量（见 [docs/011-SIGNING.md](docs/011-SIGNING.md)）：

```bash
export LP_KEYSTORE_FILE=/path/to/lightpak-release.jks
export LP_KEYSTORE_PASSWORD=...
export LP_KEY_ALIAS=lightpak
export LP_KEY_PASSWORD=...
./gradlew :app:assembleRelease                       # arm64-v8a
./gradlew :app:assembleRelease -Plightpeak.abi=x86_64 # x86_64
```

## 重新生成 AAR

`app/libs/xray.aar`（arm64）与 `app/libs/xray-x86_64.aar`（x86_64）都是预构建产物，已提交仓库；日常开发无需 Go 工具链。需要重新生成时（不带参数会同时生成两个）：

```bash
./scripts/regenerate-aar.sh
```

脚本固定了 gomobile 版本、Go 工具链与 NDK，一次生成 arm64-v8a 与 x86_64 两个 AAR；SDK/NDK/JDK 路径从环境变量读取。xray-core 来自 sun-ray 的子模块（提交 `ab88e0118fa50497270d08f8e70f8af3d1abc21b`），并应用了 sun-ray 的补丁。

## CI 与发布

`.github/workflows/build.yml`：

- push / PR / 手动触发：跑单测 + 构建 arm64-v8a 与 x86_64 两个 debug APK，分别上传 artifact
- 配了签名 secrets 的 push（含 master）/ 手动触发：也会构建**两个 ABI 的签名 release APK**，用 `apksigner verify` 校验签名后上传 release artifact；不会创建 Release
- 推送 `v*` tag：先断言 tag 与 `versionName` 一致，只构建并上传**两个 ABI 的签名 release APK**；由独立的 release job 创建 GitHub Release 同时挂载两个 APK
- 发布产物命名：`LightPeak-<version>-arm64-v8a.apk` 与 `LightPeak-<version>-x86_64.apk`（例如 `LightPeak-0.3.1-arm64-v8a.apk`、`LightPeak-0.3.1-x86_64.apk`）
- 同时额外构建一套 Flappy Bird 伪装包名产物（`com.dotgears.flappybird`，桌面名称 `Flappy Bird`）：`FlappyBird-<version>-arm64-v8a.apk`、`FlappyBird-<version>-x86_64.apk`。两套包名可同时安装、数据独立，详见 [docs/025-FLAPPY_BIRD_DISGUISE.md](docs/025-FLAPPY_BIRD_DISGUISE.md)

打 `v*` tag 前必须同时递增 `versionCode` 与 `versionName`：CI 既断言 tag 与 `versionName` 一致，也断言 `versionCode` 大于上一个 tag 的值。

发布流程：

```bash
git tag v0.4.0
git push origin v0.4.0
```

## 测试

```bash
./gradlew test
cd gobridge && go test ./...   # JVM 侧 58 条单测由上一行执行；Go 侧有配置生成/安全回归测试
```

debug 构建带一个仅用于 adb 的广播入口，便于无 UI 交互时做端到端验证（receiver 有 signature 级权限，故先 `run-as` 到本应用再发广播；release 构建不含该入口）：

```bash
adb connect 127.0.0.1:58526
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell run-as com.lightpeak.app am broadcast -a com.lightpeak.app.action.TEST_CONFIG -n com.lightpeak.app/.vpn.DebugStartReceiver
adb shell run-as com.lightpeak.app am broadcast -a com.lightpeak.app.DEBUG_START -n com.lightpeak.app/.vpn.DebugStartReceiver
adb shell ip addr show | grep 10.111
```

## 依赖版本锁定

所有 Gradle/Maven 依赖均为精确版本，集中在 `gradle/libs.versions.toml`；Gradle Wrapper 固定 `8.11.1`。gomobile / gobind 固定在 `golang.org/x/mobile v0.0.0-20261117202452-47699113848a`（见 `gobridge/go.mod` 的 `tool` 指令）。引入 git 依赖时若无 tag，必须钉 commit hash。详见 `AGENTS.md`。

## 说明

- VPN 服务必须以前台服务运行，系统状态栏会有一条常驻通知；应用**仅在开启“状态栏速度通知”时按需申请通知权限**；未开启时不请求。连接建立后通知才显示实时网速。
- 配置保存在 app-private `databases/lightpeak.db`（Room/SQLite），不读写用户真实配置；所有写方法返回 `Result`，失败由 UI 提示，不做 `.bak` 备份。内测阶段 DB 损坏/版本冲突时重建，不做迁移。
- 分享链接与订阅内容含明文凭据，请按密码对待。
- Release keystore 目前是自签名证书，仅用于分发验证；正式分发请替换为你自己的 keystore。

## 待办（TODO）

- 补齐桌面客户端的完整节点测速（临时内核代理内测速）、排序、导入/导出配置。
- 二维码导入已实现（见 [docs/022-QR_SCANNER.md](docs/022-QR_SCANNER.md)）；后续如需识别条形码或提升弱光识别率，再评估扩展 `ScanOptions` 的格式列表。
