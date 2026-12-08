# 二维码扫描导入 / 分享

## 需求

- 服务器列表页的三点菜单新增「扫描二维码导入节点」。
- 订阅列表页的三点菜单新增「扫描二维码添加订阅」。
- 摄像头权限只在**首次真正使用摄像头**时申请，不能在冷启动或页面打开时申请。
- 编辑服务器页的分享操作下新增「用二维码分享」，用底部弹出的 iOS 风格浮层显示该节点分享链接的二维码。
- 编辑订阅页的「复制订阅地址」同组内新增「用二维码分享」，显示订阅地址的二维码。

## 选型

扫描与编码使用同一套 [ZXing](https://github.com/zxing/zxing)：

| 项 | 值 | 说明 |
|---|---|---|
| 扫描库 | `com.journeyapps:zxing-android-embedded:4.3.0` | 成熟、使用广泛；自带 `CaptureActivity` 相机预览、取景框、闪光灯与生命周期处理 |
| 编解码核心 | `com.google.zxing:core:3.5.3` | 单独升到最新 3.5.x，修复解码问题 |
| 依赖来源 | Maven Central | 不依赖 Google Play 服务，国内设备与无 GMS 模拟器可用 |
| 体积 | 约 1 MB 级（含 appcompat 传递依赖），远小于 CameraX + 内置模型方案 | 相比 ML Kit 内置模型方案更小 |

未采用 ML Kit 的原因：内置条码模型会增加数 MB，Play 服务版本又依赖 GMS；二维码场景 ZXing 的识别速度与准确率已经足够。

编码不额外引入库：`com.google.zxing:core` 自带 `QRCodeWriter`，已由扫描依赖引入，零增量。

### 编码参数

- 容错率固定 **L（最低）**：二维码只在屏幕上显示，不会经历打印、磨损或涂改，最低容错率让模块更少、码点更大，更利于摄像头快速识别。
- `CHARACTER_SET = UTF-8`，链接里的中文节点名可被其它客户端正确还原。
- `MARGIN = 2`，保留标准静区。
- 位图固定白底黑点，不跟随深色模式，保证对比度。

## 实现

- `app/src/main/java/com/lightpeak/app/ui/QrScan.kt`
  - `rememberQrScanAction(onDecoded, onPermissionDenied)`：封装 `ScanContract` 与 `RequestPermission`。
  - 首次调用时检查 `CAMERA` 权限：未授予则发系统权限请求，授予后立即打开扫描页；拒绝则回调 `onPermissionDenied`。
  - 只识别二维码（`ScanOptions.QR_CODE`），关闭提示音。
- `app/src/main/java/com/lightpeak/app/ui/QrShare.kt`
  - `encodeQr()` 在 `Dispatchers.Default` 上编码，避免长链接阻塞首帧。
  - `QrShareSheet()` 使用 compose-cupertino 的 `CupertinoActionSheet`：标题 + 说明 + 白底二维码卡片 + 「关闭」按钮，从底部弹出。
  - 分享链接含明文凭据，浮层只显示二维码，不重复展示明文。
- `ServerScreen.kt`
  - 菜单项「扫描二维码导入节点」。
  - 扫码结果若以 `https://` 开头，提示去订阅页扫描；其余全部复用 `vm.importText`，与「从剪贴板导入」完全同一条解析链（`Gobridge.parseSubscription` / `parseShareLink`）。`http://` 不当作订阅地址，因为 `http` 代理节点的分享链接也是 `http://`。
  - 节点进入「未分组」，配合「未分组强制勾选」保证导入后立即可见。
- `SubscriptionScreen.kt`
  - 菜单项「扫描二维码添加订阅」。
  - 扫码结果要求是 `https://` 地址（订阅拉取后端只接受 https），复用 `vm.addSubscription("新订阅", url)`；其他内容只写日志提示，不写入垃圾订阅。
- `EditScreens.kt`
  - 服务器编辑页：「节点操作」分组里「复制分享链接」下方新增「用二维码分享」，二维码内容与复制出的分享链接完全一致（`vm.shareServer(draft)`）。
  - 订阅编辑页：与「复制订阅地址」同一分组新增「用二维码分享」，二维码内容为 `ExportFormatter.subscriptionUrl(...)`；地址为空时只写日志，不弹空二维码。
  - 两个入口都按当前未保存的草稿生成，改完参数不必先保存即可分享。
- `AndroidManifest.xml`
  - 声明 `CAMERA` 权限；`uses-feature` 的 camera / autofocus 均设为 `required="false"`，没有摄像头的设备仍可安装并通过剪贴板导入。
  - 覆盖库默认的 `screenOrientation="sensorLandscape"`，把 `CaptureActivity` 固定为 `portrait`（`tools:replace`），竖屏取景才符合手机扫码习惯。

## 验收标准（AC）

1. **权限时机**：冷启动、切换页面、打开三点菜单都不会弹相机权限；只有点击「扫描二维码…」且尚未授权时才申请。
2. 拒绝权限时不崩溃，日志记录「相机权限未授予，无法扫描二维码」。
3. 已授权后再次扫描不再重复申请权限。
4. 服务器页扫码复用 `importText`，导入节点进入「未分组」并保持可见。
5. 订阅页扫码只接受 `https://` 订阅地址（与后端校验一致），避免把节点分享链接或不可用的 http 订阅误存成订阅。
6. 服务器页扫码不误判 `http://` 的 HTTP 代理节点分享链接。
7. 没有摄像头的设备不因 `uses-feature` 被应用市场过滤。
8. **扫描页固定竖屏**，不受系统自动旋转影响；不要改回库默认的横屏。
9. 服务器编辑页与订阅编辑页都提供「用二维码分享」，二维码内容必须与对应复制按钮产出的文本逐字一致。
10. 二维码编码容错率为 L（最低），不为提高容错率而牺牲可扫距离与识别速度。

## 验证记录（2026-12-07 ~ 2026-12-08）

- `:app:compileDebugKotlin`、`:app:testDebugUnitTest` 通过。
- Pixel_3 / Android 10 模拟器：
  - 冷启动无权限弹窗；
  - 服务器页三点菜单出现「扫描二维码导入节点」，首次点击弹出系统相机权限；
  - 允许后打开扫描页（相机预览 + 「将二维码放入取景框内」提示）；
  - 订阅页扫码入口直接打开扫描页（权限已授予，不再申请）；
  - 拒绝权限后返回列表，日志出现拒绝提示。
  - 扫描页截图为 1080×2160 竖屏，`CaptureActivity` 为当前前台 Activity。
- 二维码分享：
  - 服务器编辑页「用二维码分享」弹出底部浮层，截图后用 OpenCV 解码，得到与「复制分享链接」一致的 `vless://…` 链接；
  - 订阅编辑页「用二维码分享」解码得到输入的订阅地址；
  - 浮层、标题与「关闭」按钮均为 Cupertino 样式，深色浅色下二维码卡片保持白底黑点。
- 受模拟器相机限制，未做真实二维码的光学识别测试；扫码结果处理复用已在剪贴板导入中验证过的 `importText` / `addSubscription` 路径。

## UI 例外说明

扫描页是第三方 `CaptureActivity`（原生相机预览 + 取景框），不属于应用内 Compose 控件，因此不套用 compose-cupertino；页面入口、菜单与结果提示仍完全使用 Cupertino 组件。二维码分享浮层本身是 compose-cupertino 的 `CupertinoActionSheet`，不是自绘控件。
