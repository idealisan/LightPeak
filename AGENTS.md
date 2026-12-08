# AGENTS.md

给在本仓库工作的 AI 代理与协作者的约定。违反下面的规则可能损坏用户的真实数据或破坏项目一致性。

## 回复语言

一律使用中文（zh-CN）回复用户，包括说明、汇报和提交说明正文。

## 临时文件

**临时文件一律放在项目内的 `TMP/` 目录**（已 gitignore，不存在则创建），不要用 `/tmp`、`os.TempDir()` 或家目录下的临时路径。macOS 上访问系统临时目录会触发工具软件的权限警告，很烦；项目内就没有这个问题。手工调试的日志、截图、抓包都放这里。

- 任务完全结束前，尽量不要删除文件或做清理动作（如 `rm -rf TMP/`、`git clean`）；macOS 上这类操作常触发工具软件权限警告，打断流程。
- 等任务完全结束、验证都通过之后，再主动提示用户、请求同意后统一清理；用户没同意就不要删。

## 每个命令前打印时间

每个命令或动作执行前，先用 `date` 打印当前时间（`date "+%Y-%m-%d %H:%M:%S" && <命令>`），便于日后回溯操作时间线。

## 构建产物与平台约定

- **桌面仓库 sun-ray** 的发布构建是 3 个桌面操作系统 × 2 种 CPU 架构，共 6 个二进制产物（darwin/linux/windows × amd64/arm64）；macOS 软件通常打包为 `.app`，而不是控制台二进制。
- 本仓库是 **Android 项目**，产物为 APK / AAB，不套用上述桌面规则；不构建 6 个桌面二进制。

## 提交与发布

- 如果项目远程是 GitHub，每个小变更尽快 commit 并 push，避免丢失和大量变更堆积。
- 提交信息参考当前仓库最近 10 条提交的风格（`feat:` / `fix:` / `chore:` / `docs:`）；**绝不添加 `Co-authored-by` trailer**。
- **Commit message 必须记录本次改动涉及的 AC（验收标准）编号或内容**，尤其是「用户明确要求过、容易被误当成缺陷改掉」的规则（例如 `docs/020-AC_*.md` 里的条目）。格式示例：`fix: 修正 App 过滤开关（AC: 仅 com.android. 前缀过滤，不改 isSystem）`。这样做的目的是防止后续在未经用户确认的情况下把以前的 AC 破坏掉；提交前先查 `docs/020-AC_*.md` 确认本次改动是否触碰已有 AC，若触碰必须在 commit message 中写明是「遵循 AC」还是「经用户确认变更 AC」。
- **文档默认纳入版本控制**：本项目的 `docs/` 下文档需要提交（不被 gitignore 排除），不要因为"文档一般不提交"而把文档留在未跟踪状态。新增/更新文档后主动 commit 并 push。
- 如果项目有 GitHub Actions workflow，完成一个功能后发布 Release 以触发 CI 构建。Release 只由 `v*` tag 触发的独立 release job 创建；build job 的 token 只有 `contents: read`，写权限只在 release job 上授予。
- tag 推送前 CI 会断言 `v${versionName} == github.ref_name`，上传/发布前用 `apksigner verify` 校验签名，失败即中止。
- CI 额外构建一套 Flappy Bird 伪装包名产物（`com.dotgears.flappybird`，桌面名称 `Flappy Bird`）。伪装**只允许**通过 `-Plightpeak.applicationId` / `-Plightpeak.appLabel` 改包名与桌面名称，禁止为伪装分叉代码、改 `namespace`、删功能或改权限声明。详见 `docs/025-FLAPPY_BIRD_DISGUISE.md`。
- 打 `v*` tag 前必须同时递增 `versionCode` 与 `versionName`；CI 另断言 `versionCode` 大于上一个 tag 的值，避免已安装用户收不到更新。

## 配置与数据安全

- 绝不读写用户的真实配置；Android 配置只保存在 app-private 的 `databases/` 下（见下条 Room 说明），测试使用独立临时目录。
- 配置保存在 app-private `databases/lightpeak.db`（Room/SQLite），不读写用户真实配置，不做 `.bak` 备份；`ConfigRepository` 所有写方法返回 `Result`，失败必须上报 UI，禁止静默吞错。内测阶段采用 `fallbackToDestructiveMigration(dropAllTables=true)`，DB 损坏/版本冲突时重建，不做迁移（用户已决定，内测允许丢数据从头开始）。
- 分享链接与订阅内容含明文凭据，按密码对待。
- 控制中心 VPN 快捷开关（`VpnTileService`）**只允许切换 `global.tunEnabled`**，必须与应用内开关共用 `ServiceController`；禁止借快捷开关改动其它配置（如速度通知、端口代理）。详见 `docs/024-QUICK_SETTINGS_TILE.md`。

## UI 硬规则：严格复刻 iOS 风格

- **UI 组件一律使用 compose-cupertino**（`io.github.robinpcrd:cupertino`，版本固定在 `gradle/libs.versions.toml`），不要自绘控件，也不要用 Material 3 默认组件外观。
- 页面结构：`CupertinoTheme` → `CupertinoScaffold` → `CupertinoTopAppBar` + `CupertinoNavigationBar`（四个 tab：全局 / 服务器 / 订阅 / 策略；日志入口见下条例外）+ LazyColumn 的 `section { link / switch }` DSL。
- **日志入口的例外**：用户已明确要求把「日志」从底部 tab 移到「全局」页的二级入口（全局页「查看日志」link），底部导航现在是四个 tab（全局/服务器/订阅/策略）。这不是遗漏，不要擅自加回第五个 tab。
- 遵循 Apple HIG：Large Title、分组列表、iOS Switch、44pt 触控目标、`sp` 字体缩放（Dynamic Type）、深色模式、安全区与横竖屏。
- SF Pro / SF Symbols 不可直接分发：使用库自带的 `CupertinoIcons` 矢量图标，保持单色与 filled 选中态。
- `CupertinoScaffold` 已提供顶栏/底栏的模糊与半透明效果（近似 Liquid Glass），不要自己再套一层。
- **二维码扫描页例外**：使用第三方 `zxing-android-embedded` 的 `CaptureActivity`（原生相机预览 + 取景框），不套 compose-cupertino；入口、菜单和结果提示仍使用 Cupertino 组件。**相机权限只在用户首次点击「扫描二维码…」时申请**，不要改到启动时或页面打开时申请。**扫描页固定竖屏**（Manifest 覆盖库默认的 sensorLandscape），不要改回横屏。二维码分享浮层用 compose-cupertino 的 `CupertinoActionSheet`，不要自绘。
- 信息架构对齐 sun-ray GUI，底部导航为四个 tab（日志入口见上条例外），不另起一套布局。

## AVD 交互：用布局参数定位，不要看图找坐标

- 在模拟器上点击/操作 UI 时，**必须用 `adb exec-out uiautomator dump /dev/tty` 导出的布局 XML 里的 `bounds` 与 `clickable`/`checkable` 属性定位**，从元素的 `bounds` 计算中心点再 `adb shell input tap`。
- **禁止靠截图肉眼估算坐标**去点击；截图只用于确认状态/结果，不用于决定点击位置。看图找坐标不可靠，曾导致反复点错位置、误判功能失效。
- 典型流程：`uiautomator dump` → 从 XML 解析目标文本的 `bounds` 或 `clickable` 元素的 `bounds` → 算中心点 → `input tap` → 再 dump 确认结果。

## UI 布局测量：截图 + Python 虚拟环境像素分析

- **测量视觉几何（行高、item 高度、两行文字之间的空白、位置）必须用截图像素扫描，不要只看 `uiautomator` 的 `bounds`**。View bounds 包含字体 ascent/descent 和 padding，不等于用户看到的字形墨迹；曾因此把「两行紧挨」误判成布局一致，反复查不出间距和高度差异。
- 用途分工：`uiautomator dump` 只用于**定位点击坐标**和确认状态；**像素扫描**用于**测量布局数值**。两者不能互相替代。
- 具体做法：`adb exec-out screencap -p > TMP/xxx.png`，用 Python 逐行统计深色像素得到文字墨迹区间、扫描统一颜色的细线（分隔线约 `(199,199,201)`）得到 item 边界，再算相邻边界差得到真实高度和间距。改布局后重新截图复测，直到与目标页的数值对齐。
- **Python 依赖一律装在项目内 `TMP/.venv` 虚拟环境**：`python3 -m venv TMP/.venv` → `TMP/.venv/bin/pip install <包>` → 用 `TMP/.venv/bin/python` 运行。**绝对禁止用 `--break-system-packages` 或直接 `pip install` 污染系统 Python**；macOS 上系统 Python 受 PEP 668 保护，硬装会破坏系统环境。
- 虚拟环境和截图都在 `TMP/`（已 gitignore），不进版本库；任务结束前不要删。

## 内核与配置兼容

- xray-core 以库形式嵌入（gomobile AAR），与 Kotlin 同进程；配置 JSON 字段与 sun-ray 的 `~/sunray.json` 保持兼容。
- gobridge 复制 sun-ray 的纯逻辑时保留 JSON 字段名与 `buildJSON` 流程原样，避免 Kotlin 模型与 Go 漂移。
- 本地 `replace` 指向 sun-ray 的 xray-core 子模块仅用于重新生成 AAR；**AAR 是预构建产物，随仓库提交**，GitHub Actions 只负责编译 APK，不在 CI 里跑 gomobile。
- 重新生成 AAR 时按架构分别生成：`gomobile bind -target=android/arm64 -androidapi 24 -ldflags=-checklinkname=0 -o app/libs/xray.aar ./gobridge` 与 `gomobile bind -target=android/amd64 -androidapi 24 -ldflags=-checklinkname=0 -o app/libs/xray-x86_64.aar ./gobridge`；`scripts/regenerate-aar.sh` 不带参数时同时生成两个。
- APK 同时支持 **arm64-v8a** 与 **x86_64**（默认 arm64，传 `-Plightpeak.abi=x86_64` 或 `ORG_GRADLE_PROJECT_lightpeak.abi=x86_64` 构建 x86_64）；其他 ABI 暂不做。

## 依赖版本锁定（保证以后仍可构建）

- 所有 Gradle/Maven 依赖必须是**精确版本**，集中在 `gradle/libs.versions.toml`；禁止 `+`、`latest.release` 等动态版本。
- Gradle Wrapper 固定 `8.11.1`，`gradle/wrapper/gradle-wrapper.jar` 随仓库提交。
- xray-core 固定到 sun-ray 子模块提交 `ab88e0118fa50497270d08f8e70f8af3d1abc21b`；AAR 作为预构建产物提交，CI 不重新生成。
- gomobile / gobind 工具固定在 `golang.org/x/mobile v0.0.0-20261117202452-47699113848a`（见 `gobridge/go.mod` 的 `tool` 指令），**不要使用 `@latest`**。
- 本机 NDK 版本固定 `29.0.14033849`；升级 NDK 必须同步更新本文档并重新生成 AAR。`scripts/regenerate-aar.sh` 导出 `ANDROID_NDK_HOME` 并断言目录存在；固定版本的 `gomobile init` 不支持 `-ndk` 参数，靠该环境变量定位 NDK。
- Kotlin / Compose BOM 版本须与 cupertino 3.3.1 的 POM 对齐：Kotlin `2.2.10`；JetBrains Compose `1.9.3` 在 Android 上映射到 androidx.compose `1.9.4`，因此 BOM 固定 `2025.10.01`（即 1.9.4），避免解析时版本漂移。
- 如果引入 git 仓库依赖且该仓库没有可用的版本 tag，必须用 commit hash 钉住，禁止跟随默认分支。
