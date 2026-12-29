# WakeRoutine 验证记录

验证日期：2026-12-29（Asia/Shanghai）。环境：Windows，JDK 17（Corretto 17.0.21.1），Gradle 8.9，Android Gradle Plugin 8.7.3，Kotlin 2.0.21。本记录对应 **v0.4.0（versionCode 5）**：在 v0.2.0 的五选一唤醒词和 v0.3.0 / v0.3.1 的自动点击基础上，把每次唤醒改为单次流程——命中后停止监听并释放麦克风，不再自动恢复监听。

## 结论

| 项目 | 结果 | 说明 |
| --- | --- | --- |
| 干净 `clean :app:testDebugUnitTest :app:assembleDebug :app:lintDebug` | **通过** | 三个按 ABI 拆分的 v0.4.0 debug APK；`BUILD SUCCESSFUL in 1m 5s`，54 个 task executed；见[构建与 lint 日志](evidence/gradle-build-lint.txt) |
| JVM 单元测试 | **4/4 通过** | `AutoTapTest` 0 failures、0 errors、0 skipped；见[测试 XML](evidence/autotap-unit-tests.xml) |
| `lintDebug` | **通过** | **0 errors，3 warnings**；逐条见 [lint 文本报告](evidence/lint-results-debug.txt) |
| 交付 APK 校验 | **3/3 通过** | SHA-256、包信息、权限、zip 对齐与 v2 签名；见 [APK 校验输出](evidence/apk-verification.txt) |
| 自动点击 manifest / 无障碍配置打包 | **3/3 包均存在** | 三个包都含 `TapAccessibilityService`、`BIND_ACCESSIBILITY_SERVICE`、手势能力且 `canRetrieveWindowContent=false`；见[自动点击 manifest 证据](evidence/apk-autotap-manifest.txt) |
| APK 内的唤醒词资源 | **3/3 包均有 5 个** | 每个 APK 都含 5 个独立的 `assets/kws/keywords*.txt`；见[关键词资源清单](evidence/apk-wake-word-assets.txt) |
| 桌面端模型与关键词资源 | **沿用 v0.2.0 证据，本次未重跑** | v0.4.0 没有修改模型或五个关键词；见[资源加载冒烟 JSON](evidence/wake-word-assets-smoke.json)与[官方词表检查 JSON](evidence/official-model-check.json) |
| 真机/模拟器端到端 | **开发者未执行；用户有失败反馈** | 开发者没有连接 Android 设备复现；用户报告 v0.3.0 在真机上提示“系统取消了点击手势。”，v0.3.1 的修复效果尚未知；v0.4.0 的单次唤醒和麦克风释放也未经真机验证 |

因此，这次交付的是**已编译、已做 JVM 单测、静态与打包校验、可侧载的原型**，而不是宣称一键唤醒、麦克风释放或自动点击已经在具体手机/豆包版本上可用的成品。

## v0.4.0 的一次性唤醒与麦克风释放

- 用户反馈的场景是：WakeRoutine 监听期间，麦克风占用提示会一直存在；即使打开了目标应用，原版也会在约 3 秒冷却后继续监听。v0.4.0 针对**唤醒词命中之后的执行流程**改为单次：本次会话不会在冷却后自动恢复监听，也不会在自动点击等待期间继续录音。
- `WakeWordService.runSession()` 命中合法目标后不再继续循环等待冷却。它先离开音频采样循环，由 `finally` 依次停止并释放 `AudioRecord`，释放 `OnlineStream`、`KeywordSpotter`，并在持有的时候释放 `WakeLock`；完成这些之后，主线程才执行目标启动或通知回退。启动、自动点击或回退成功后最终进入 `IDLE`，需要再次监听时必须手动点“开始监听”。
- 自动点击等待期间，音频线程已经结束；`completeSession()` 在 `autoTapPending=true` 时不会把服务停掉，而是只保留这一次待执行手势。手势成功、失败或超时后，`finishStoppedSession()` 统一发布 `IDLE` 并 `stopSelf()`。这条路径不持有麦克风，也不会再次启动 `AudioRecord`。
- 手动停止、缺少合法目标、录音启动失败或系统销毁服务等旧路径保留。没有新增权限；只声明并打包已有的 `RECORD_AUDIO`、`POST_NOTIFICATIONS`、前台服务、`WAKE_LOCK` 与 `SYSTEM_ALERT_WINDOW`（另有 AndroidX 自动附加的包内动态接收器权限）。
- 边界：这是“唤醒词命中后退出本次监听”的实现，**不是**监听到任何前台应用切换就关闭录音的通用功能，也不是在锁屏时持续录音。最终状态提示文案为“监听已停止，麦克风已释放。再次使用请点「开始监听」。”；自动点击未完成时也会明确说明监听已经停止、麦克风已经释放，不会继续监听。

## v0.3.1 手势取消修复（沿用）

- **用户反馈**：v0.3.0 发布后，用户在真机上启用自动点击并看到提示“系统取消了点击手势。”。开发者没有连接该手机，也没有 logcat，因此只能定位到 `AutoTapEngine` 的 `GESTURE_CANCELLED` 分支，不能确定系统取消的具体原因。
- **改动**：v0.3.0 的 `GESTURE_DURATION_MS` 固定为 64 ms。Android CTS 的点击辅助代码使用 `ViewConfiguration.getTapTimeout()` 作为 `StrokeDescription` 的时长，[StackOverflow 的同类案例](https://stackoverflow.com/questions/76745557/missing-clicks-when-creating-clicks-using-dispatchgesture-of-accessibilityservic)也报告短手势偶发不点击、改用该值后恢复。v0.3.1 在 `AutoTapEngine.attemptTap()` 中用 `ViewConfiguration.getTapTimeout().toLong()`（当前 Android 通常为 100 ms），保留一次唤醒最多派发一次、不自动重试的行为；v0.4.0 继续沿用。
- **取消原因的不确定性**：[Android `dispatchGesture` 文档](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService#dispatchGesture(android.accessibilityservice.GestureDescription,%20android.accessibilityservice.AccessibilityService.GestureResultCallback,%20android.os.Handler))说明，手势可能因用户正在触摸、本服务或另一个无障碍服务发起新手势而被取消；`onCancelled` 回调没有原因参数。失败文案提示点击瞬间不要触摸屏幕、排查其他无障碍手势并反馈机型和 Android 版本。
- **验证边界**：这是依据公开文档/资料和用户反馈做的兼容性修复，没有在开发者本机真机上复现或确认修复，也没有在用户手机上复测；不能承诺所有厂商取消场景均已解决。

## 构建和静态检查

对工程执行 `clean :app:testDebugUnitTest :app:assembleDebug :app:lintDebug`（`--no-daemon --console=plain`）。最终日志：[`docs/evidence/gradle-build-lint.txt`](evidence/gradle-build-lint.txt)。输出为 `BUILD SUCCESSFUL in 1m 5s`（54 个 task executed）；`testDebugUnitTest` 4 个测试全部通过。

- `clean`、资源处理、Kotlin/Java 编译、单测、APK 打包、lint 均成功。
- Kotlin 只有一条既有的 `SignalDialView.kt:32:58` 关于 `scaledDensity` 已废弃的 warning。
- 日志中另有本机环境对 `C:\Users\acer\.android` 不可写的 analytics 提示。这是本地环境提示，不影响本次构建退出码或产物。

最终 lint 剩 3 条 warning，没有 error：

1. **`OldTargetApi`** — `targetSdk 34` 不是构建时可用的最新版本。这是有意选定的目标版本；`compileSdk 35`，未声称已在 Android 15 的 target 行为下验证。
2. **`ObsoleteSdkInt`** — `res/mipmap-anydpi-v26/` 的 `-v26` 限定符在 `minSdk 26` 下是多余的。曾按提示移到 `res/mipmap-anydpi/`，AAPT 报 `resource mipmap/ic_launcher not found`；保留可正常构建的目录。
3. **`Overdraw`** — `res/layout/item_app_choice.xml` 的列表行使用 `?attr/selectableItemBackground`，这是用于点击反馈的背景，接受这一轻微过度绘制的提示。

没有用降低 `minSdk`、关闭 lint 或忽略错误的方式伪造通过。

## JVM 单元测试

`android/app/src/test/java/com/wakeroutine/app/AutoTapTest.kt`，JUnit 4.13.2，共 4 个测试，在 `:app:testDebugUnitTest` 中通过：

| 测试 | 覆盖点 |
| --- | --- |
| `tapPointMustBeInsideTheScreen` | 坐标 `(0,0)` 与 `(width-1,height-1)` 合法，越界与负数非法 |
| `tapPointRequiresTheSameScreenSizeAndRotation` | 只有宽、高、旋转均一致才匹配 |
| `rawReticleCoordinateIsRoundedAndClamped` | 准星原始坐标四舍五入并钳制在屏幕像素边界内 |
| `emptyScreenMeasurementStillProducesInvalidPoint` | 宽高为 0 时不会得到合法点位 |

这些是纯 JVM 的数值/匹配测试，不调用 Android 无障碍、悬浮窗或设备硬件，不能代替真机行为验证。v0.4.0 的 `WakeWordService` 状态机、`AudioRecord` 释放时序也没有设备端自动化测试。

## 自动点击配置与打包证据

- Manifest 中三个 APK 都打包了 `com.wakeroutine.app.TapAccessibilityService`：`exported=true`，由签名级权限 `android.permission.BIND_ACCESSIBILITY_SERVICE` 保护，并带 `android.accessibilityservice.AccessibilityService` intent-filter 与 `android.accessibilityservice` meta-data。
- `res/xml/accessibility_service_config.xml` 编译进三个包后的值：`accessibilityEventTypes=0x00000020`（`typeWindowStateChanged`）、`notificationTimeout=100`、`accessibilityFlags=0x00000001`、`canRetrieveWindowContent=false`、`canPerformGestures=true`。见 [`apk-autotap-manifest.txt`](evidence/apk-autotap-manifest.txt)。
- manifest 中没有新增 `uses-permission`；普通权限表与 v0.2.0 相同（仍未声明 `INTERNET`、`QUERY_ALL_PACKAGES` 或开机广播）。`BIND_ACCESSIBILITY_SERVICE` 是保护无障碍服务的权限声明，不是普通运行时权限；是否启用由用户在系统“无障碍”设置中决定。

## 模型与关键词（v0.2.0 沿用，本次未修改）

模型：`sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20`。共 5 个固定内置唤醒词，默认 `豆包豆包`；v0.4.0 没有改动这些资源或识别参数。

| 唤醒词 | 持久化 id | Android asset | 字节数 |
| --- | --- | --- | ---: |
| 豆包豆包 | `doubao_doubao` | `keywords.txt` | 50 |
| 小爱同学 | `xiaoai_tongxue` | `keywords_xiaoai_tongxue.txt` | 51 |
| 小艺小艺 | `xiaoyi_xiaoyi` | `keywords_xiaoyi_xiaoyi.txt` | 50 |
| 小度小度 | `xiaodu_xiaodu` | `keywords_xiaodu_xiaodu.txt` | 50 |
| 小布小布 | `xiaobu_xiaobu` | `keywords_xiaobu_xiaobu.txt` | 50 |

- 原始词条：[`keywords/keywords_raw.txt`](../keywords/keywords_raw.txt)；`tools/generate_keywords.py` 使用 `sherpa_onnx.text2token(..., tokens_type="phone+ppinyin")` 为每个别名生成独立 asset。编码后的 5 行见 [`docs/evidence/apk-wake-word-assets.txt`](evidence/apk-wake-word-assets.txt) 及 `android/app/src/main/assets/kws/`。
- 模型配置由 `WakeWordService.buildKeywordSpotterConfig(keywordsAsset)` 构建：`keywordsFile` 为所选唤醒词对应的 asset，`keywordsScore=1.0`、`keywordsThreshold=0.25`、`numTrailingBlanks=1`、`maxActivePaths=4`；`createStream()` 不传关键词串，避免把其他词追加到默认列表。
- 打包文件：encoder-int8（4,599,656 B）、decoder（759,829 B）、joiner-int8（86,629 B）、tokens（1,928 B）和上述 5 个 keywords asset。本次重新检查三个 v0.4.0 APK，每包仍含全部 5 个关键词资源。
- 2026-12-26 的桌面冒烟（v0.2.0 时）曾确认：五个资源都能被 Sherpa-ONNX 2.0.4 的同一个模型接受；官方 `test_wavs/zh_5.wav` 用官方词表命中 `周望军`、`落实` 两次，处理耗时 0.073 s。这两项本次没有重跑，不能当作 v0.4.0 自动点击或真机识别率证据。

## APK 交付校验

脚本：`tools/verify-artifacts.ps1`；执行方式（PowerShell 5.1）：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\verify-artifacts.ps1 -AndroidSdk <Android SDK 路径>
```

最近一次输出见 [`docs/evidence/apk-verification.txt`](evidence/apk-verification.txt)。检查结果：

| APK | 字节数 | SHA-256 |
| --- | ---: | --- |
| `WakeRoutine-v0.4.0-arm64-v8a-debug.apk` | 48,916,183 | `2d32a3d4b4674d4de31c9068ed9ae2f415c79f6018d8bec0662da5523488b8f2` |
| `WakeRoutine-v0.4.0-armeabi-v7a-debug.apk` | 37,668,115 | `a56588910d37b67626599cab8d9c0a28d56b7f5448fa25a5a9e0f5ac3e375d64` |
| `WakeRoutine-v0.4.0-universal-debug.apk` | 159,789,157 | `113b07f37c4b5636e2e943b1d045fecfca325309847efce6990e9d99c03ed8c4` |

三包均为 `com.wakeroutine.app.debug`、versionCode 5、versionName `0.4.0-debug`、minSdk 26、targetSdk 34、compileSdk 35。arm64-v8a 与 armeabi-v7a 包只含对应原生 ABI；universal 包含 `arm64-v8a`、`armeabi-v7a`、`x86`、`x86_64`。

三个 APK 的 `zipalign -c -P 16 4` 和 `apksigner verify --verbose` 均通过；签名方案为 v2，证书为 Android Debug（证书 SHA-256 `40763e7b01b113765f071f93c0a50c17135f1319b7e355fb55e36c16ec6911fe`），不是发布签名。`dist/SHA256SUMS.txt` 只列这三个 v0.4.0 APK，脚本逐个对照通过。

权限复核：`RECORD_AUDIO`、`POST_NOTIFICATIONS`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_MICROPHONE`、`WAKE_LOCK`、`SYSTEM_ALERT_WINDOW`，以及 AndroidX 自动附加的包内 `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`；**未出现 `INTERNET`、`QUERY_ALL_PACKAGES` 或开机广播权限**。

APK 资源复核：三个 APK 各含 5 个 `assets/kws/keywords*.txt`，均为 STORED；每个文件的大小和词条内容见 [`docs/evidence/apk-wake-word-assets.txt`](evidence/apk-wake-word-assets.txt)。

## 已静态核对的行为与边界

以下依据源码、配置、编译和单元测试审阅，**不等于真机动态验证**：

- v0.2.0 的五选一唤醒词与模型逻辑保持：一次监听只加载所选的 keywords asset，监听中不可切换，未知/缺失 id 回退到 `豆包豆包`；未声明 `INTERNET`、不写录音。v0.4.0 删除了 3 秒冷却状态；命中后离开音频循环，清理完成后才执行目标启动或通知回退；本次会话不会自动恢复监听。
- 自动点击默认关闭。点位只能属于当前目标并带有屏幕 `width/height/rotation`；保存点位不会自动打开开关。更换/清除目标会清掉自动点击配置，清除点位也会关闭开关。屏幕尺寸/旋转不匹配时，`getAutoTapSettings()` 不把旧点位当有效配置，界面会关闭开关并提示重新选点。
- 主界面在目标卡之后显示自动点击卡，包含开关、状态、选择/清除入口和隐私说明；监听中这些控件禁用。权限清单新增无障碍行，并且开启自动点击后若没有悬浮窗权限则没有“仍然开始”的选项。
- “选择点击位置”经悬浮胶囊打开目标 App，再进入全屏准星；选择时会限制坐标到屏幕范围内，保存当前目标包名、坐标和屏幕签名。目标在过程中改变时拒绝保存；返回时取消本次选点。它只保存坐标，不读页面内容，也不存截图。
- `AutoTapEngine` 每次唤醒最多发一次手势：目标窗口出现后等待 900 ms，并在派发前重查前台目标、点位/屏幕签名、亮屏且未锁屏；单次手势时长为 `ViewConfiguration.getTapTimeout().toLong()`。`dispatchGesture` 返回 false、系统取消、2 秒无回调、8 秒未见目标或目标离开前台分别报告失败，不重试。新唤醒或停止会话会取消旧的待处理点击。如果等待点击期间系统销毁服务，`onDestroy` 会取消手势、清理通知并把状态留在 `IDLE`。
- `WakeWordService` 只有在开启自动点击、存在合法点位、且带悬浮窗权限的 `startActivity` 路径成功后才武装自动点击。等待手势期间不持有麦克风；成功或失败后都不会继续监听。没有悬浮窗时仍只发手动点击通知，不武装自动点击。
- 无障碍配置 `canRetrieveWindowContent=false`；服务只按包名处理窗口状态变化，过滤已启用输入法包名，不调用节点/文字读取 API。系统是否允许开启、是否连接、手势是否落对位置，都未被本记录验证。

## 尚未验证和已知限制

- **开发者没有连接真机或模拟器**：没有验证一次性唤醒后 `AudioRecord` 释放的实际时序、系统麦克风占用提示是否如期消失、自动点击卡的交互、无障碍服务在系统设置中的启用/绑定、部分厂商的“受限设置”、悬浮窗选点胶囊和准星的拖动、手势派发及回调、目标 App 换前台/锁屏/旋转的时序、通知点击或 v0.3.1 手势修复在手机上的实际表现。已收到的用户反馈只是 v0.3.0 的失败提示。
- **没有在豆包真机版本上确认按钮坐标和界面行为**：自动点击只能校准一个固定屏幕位置一次；目标 App 改版、字号/布局/弹窗/分屏变化或换分辨率/旋转后都可能需要重新选点，也可能点到别处。本应用不会识别“通话”按钮文字、不会等待页面加载完成、不会滚动或重试。
- 自动点击需要用户主动开启无障碍权限；该权限属于敏感能力，虽然本实现不读取页面内容、不存截图、不联网，仍应只在需要时开启并注意系统设置与厂商政策。
- 没有实现快速连说唤醒词的专门优化或调参；此前在真机上快速说“豆包豆包”的召回问题不在本次改动范围内，也未在本次桌面/单测中重新评估。
- 没有验证各家 Android 厂商的省电、自启和后台启动策略；`SYSTEM_ALERT_WINDOW` 路径仍可能被系统或目标应用限制。
- 五个唤醒词仍是固定内置短语，不是任意文本输入；唤醒率、误唤醒率、远场/噪声下表现以及目标 App 启动交互都没有真机数据。
- Debug 签名、`targetSdk 34`、保留的 3 条 lint warning、`SignalDialView` 的既有废弃 API 警告都属于本次原型交付的已知事项；正式发布需正式签名、更新目标 SDK 并补做设备测试。
- 本机用 `.tools` 缓存 JDK、Android SDK、Gradle 与 Python 依赖；它们没有打包进仓库。完整重建步骤见根目录 [README](../README.md)。
