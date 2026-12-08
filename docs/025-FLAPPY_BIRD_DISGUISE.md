# Flappy Bird 伪装包名 APK（CI 产物）

## 目的

应用本身是小众 VPN 工具，安装包名 `com.lightpeak.app` 很容易被其它软件或信息采集直接识别。
CI 额外构建一套应用 ID 为 `com.dotgears.flappybird`（老牌小游戏 Flappy Bird 的包名）的 APK，
桌面名称同时显示为 `Flappy Bird`，降低被随手识别的概率。

两套 APK 功能完全相同，且因为包名不同，**可以同时安装**，数据（Room 数据库、缓存）互不影响。

## 实现方式

- `app/build.gradle.kts`
  - 新增 Gradle 属性 `lightpeak.applicationId`（默认 `com.lightpeak.app`）与 `lightpeak.appLabel`（默认 `LightPeak`）。
  - 只覆盖 `defaultConfig.applicationId` 和 Manifest 的 `android:label` 占位符；`namespace` 保持
    `com.lightpeak.app` 不变，所以 Kotlin 包名、类名、资源引用、Room、VpnService 等全部无需改动。
  - 对 `lightpeak.applicationId` 做包名格式断言，避免 CI 传入非法值后构建出坏包。
- `app/src/main/AndroidManifest.xml`
  - `<application>` 与 `MainActivity` 的 `android:label` 改为 `${appLabel}` 占位符。
- `.github/workflows/build.yml`
  - 新增 step `Build Flappy Bird disguised release APKs`：两个 ABI 各构建一次，传入
    `-Plightpeak.applicationId=com.dotgears.flappybird -Plightpeak.appLabel="Flappy Bird"`。
  - 签名校验改为校验全部 4 个 APK，并断言数量为 4。
  - ABI 校验按文件名后缀遍历（`*-arm64-v8a.apk` / `*-x86_64.apk`），两套包名都覆盖。
  - 新增 `Verify disguised APK package name`：用 `aapt2 dump badging` 断言
    LightPeak 产物是 `com.lightpeak.app`，FlappyBird 产物是 `com.dotgears.flappybird`
    且 launcher 名称为 `Flappy Bird`。
  - Release 上传 `TMP/release-artifacts/*.apk`，一次发布 4 个 APK。

产物命名：

```
LightPeak-<version>-arm64-v8a.apk
LightPeak-<version>-x86_64.apk
FlappyBird-<version>-arm64-v8a.apk
FlappyBird-<version>-x86_64.apk
```

## 验收标准（AC）

1. CI 每次 release 构建产出 **4 个** 已签名 APK：LightPeak / FlappyBird × arm64-v8a / x86_64。
2. FlappyBird 产物的 `applicationId` 必须是 `com.dotgears.flappybird`，launcher 名称必须是 `Flappy Bird`。
3. 伪装只允许改 `applicationId` 与 `android:label`；**禁止**为了伪装分叉代码、改 `namespace`、删功能或改服务/权限声明。
4. 两套包名可同时安装，配置与数据互相独立，卸载其中一个不影响另一个。
5. 不传 `-Plightpeak.applicationId` 时构建结果必须与以前一致（`com.lightpeak.app` / `LightPeak`）。
6. 签名校验与 ABI 校验必须覆盖全部 4 个产物；任一缺失或包名不符时 CI 失败。

## 本地构建（可选）

```bash
# 默认 LightPeak
./gradlew :app:assembleDebug -Plightpeak.abi=arm64-v8a

# Flappy Bird 伪装版
./gradlew :app:assembleDebug \
  -Plightpeak.abi=arm64-v8a \
  -Plightpeak.applicationId=com.dotgears.flappybird \
  -Plightpeak.appLabel="Flappy Bird"
```

## 验证记录（2026-12-08）

- 本地 `assembleDebug` 两种配置分别构建，`aapt2 dump badging` 结果：
  - 默认：`package: name='com.lightpeak.app'`、`application-label:'LightPeak'`；
  - 伪装：`package: name='com.dotgears.flappybird'`、`application-label:'Flappy Bird'`。
- 伪装版 Manifest 中组件仍解析为 `com.lightpeak.app.LightPeakApp` / `com.lightpeak.app.MainActivity`
  （相对类名按 `namespace` 解析），说明只改 applicationId 不会破坏组件声明。
- v0.9.0 的 CI 构建通过全部新增步骤，Release 挂载 4 个 APK；下载 `FlappyBird-0.9.0-arm64-v8a.apk`
  复核：`package: name='com.dotgears.flappybird'`、`application-label:'Flappy Bird'`、V2 签名有效。
