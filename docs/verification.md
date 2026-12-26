# WakeRoutine 验证记录

验证日期：2026-12-26（Asia/Shanghai）。环境：Windows，JDK 17（Corretto 17.0.21.1），Gradle 8.9，Android Gradle Plugin 8.7.3，Kotlin 2.0.21。

## 结论

| 项目 | 结果 | 说明 |
| --- | --- | --- |
| `assembleDebug` | **通过** | 三个按 ABI 拆分的 debug APK，Gradle 输出见[构建与 lint 日志](evidence/gradle-build-lint.txt) |
| `lintDebug` | **通过** | **0 errors，3 warnings**；逐条见[lint 文本报告](evidence/lint-results-debug.txt) |
| 交付 APK 校验 | **3/3 通过** | SHA-256、包信息、权限、zip 对齐与 v2 签名；见[APK 校验输出](evidence/apk-verification.txt) |
| 桌面端模型管线 | **通过（仅冒烟检查）** | 用官方中文测试音频运行同一 KWS 配置，检测到 2 个模型词，见[模型检查 JSON](evidence/official-model-check.json) |
| 真机/模拟器端到端 | **未执行** | 未在 Android 设备上安装实跑；不把桌面结果当作手机端或准确率验证 |

因此，这次交付的是**已编译、已做静态与打包校验、可侧载的原型**，而不是宣称已在每台手机上通过验收的成品。

## 构建和静态检查

执行 `:app:assembleDebug :app:lintDebug`。最终日志：[`docs/evidence/gradle-build-lint.txt`](evidence/gradle-build-lint.txt)。最终输出为 `BUILD SUCCESSFUL`；日志中另有本机环境对 `C:\Users\acer\.android` 不可写的 analytics 提示，这是一个可忽略的构建环境提示，不参与本次构建的退出码。

最终 lint 只剩 3 条 warning，没有 error：

1. **`OldTargetApi`** — `targetSdk 34` 不是构建时可用的最新版本。这是有意选定的目标版本；`compileSdk 35`，未声称已在 Android 15 的 target 行为下验证。
2. **`ObsoleteSdkInt`** — `res/mipmap-anydpi-v26/` 的 `-v26` 限定符在 `minSdk 26` 下是多余的。曾按提示移到 `res/mipmap-anydpi/`，结果 AAPT 报 `resource mipmap/ic_launcher not found`；已保留可正常构建的 `mipmap-anydpi-v26/`。
3. **`Overdraw`** — `res/layout/item_app_choice.xml` 的列表行使用 `?attr/selectableItemBackground`。这是用于点击反馈的背景，接受这一轻微过度绘制的提示。

没有因降低 `minSdk`、开启 `abortOnError=false` 或关闭 lint 检查而“消除”告警。

## 模型与关键词

模型：`sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20`；关键词：`豆包豆包`。

- 原始词条：[`keywords/keywords_raw.txt`](../keywords/keywords_raw.txt)
- Android 资源词条：[`android/app/src/main/assets/kws/keywords.txt`](../android/app/src/main/assets/kws/keywords.txt)
- 编码命令的默认输入模型目录：`.tools/model/sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20`；模型原始归档 SHA-256 曾在本机核对为 `68447f4feb4dee7ef99a4af5c674c73f47842f8e5e7ecea14cc709cf8823d069`。
- 打包文件：encoder-int8（4,599,656 B）、decoder（759,829 B）、joiner-int8（86,629 B）、tokens（1,928 B）、keywords（50 B）。模型与 tokens/keywords 均来自随包官方模型目录；`en.phone` 只用于生成关键词，没有装入 APK。
- 关键词生成：`tools/generate_keywords.py` 使用 `sherpa_onnx.text2token(..., tokens_type="phone+ppinyin")`，将词条编码为 `d òu b āo d òu b āo :1.0 #0.25 @doubao_doubao`。`score=1.0`、`threshold=0.25`、`num_trailing_blanks=1`、`max_active_paths=4`（后两项以 Android 服务配置为准；阈值/分数与桌面检查一致）。

### 桌面检查的具体结果

用 Python 3.12、numpy 2.5.5、Sherpa-ONNX 2.0.4 和官方 `test_wavs/zh_5.wav`（16 kHz，4.153 秒）跑 `tools/verify_keyword.py`，每轮 1,600 个采样、末尾补 0.66 秒静音、单线程：

- 检测命中：**2 次** —— `周望军` @ 1.5 s、`落实` @ 2.8 s（该测试使用的是官方中文词表，**不是**“豆包豆包”测试音频）。
- 本次模型处理耗时：**0.073 秒**。
- 作用：确认随包模型文件能在 Sherpa-ONNX 运行时加载并产生结果，且阈值/解码循环与桌面验证脚本一致。
- **不能证明**：`豆包豆包` 的召回率/误唤醒率、手机麦克风增益和噪声环境下的表现、3 秒冷却与启动目标交互。

证据：[`docs/evidence/official-model-check.json`](evidence/official-model-check.json)。

## APK 交付校验

脚本：`tools/verify-artifacts.ps1`；执行方式（PowerShell 5.1）：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\verify-artifacts.ps1 -AndroidSdk <Android SDK 路径>
```

最近一次输出见 [`docs/evidence/apk-verification.txt`](evidence/apk-verification.txt)。检查结果：

| APK | 字节数 | SHA-256 |
| --- | ---: | --- |
| `WakeRoutine-v0.1.0-arm64-v8a-debug.apk` | 49,922,707 | `d22e51a47df6be818e6847fed1b42c883540f9c395223e1b59bd3f5e4d702ecb` |
| `WakeRoutine-v0.1.0-armeabi-v7a-debug.apk` | 38,674,639 | `d5a2465d5c3198183a03b769aef0782cd53d3d67b18609743634b4074b1b270f` |
| `WakeRoutine-v0.1.0-universal-debug.apk` | 160,795,681 | `f968a5d0e245c6ef80dac2de971ffdcd93b9f8adc10a5bd49a92cda8bca498ff` |

三包均为 `com.wakeroutine.app.debug`、versionCode 1、versionName `0.1.0-debug`、minSdk 26、targetSdk 34、compileSdk 35。arm64-v8a 与 armeabi-v7a 包只含对应原生 ABI；universal 包含 `arm64-v8a`、`armeabi-v7a`、`x86`、`x86_64`。

三个 APK 的 `zipalign -c -P 16 4` 和 `apksigner verify --verbose` 均通过；签名方案为 v2，证书为 Android Debug（证书 SHA-256 `40763e7b01b113765f071f93c0a50c17135f1319b7e355fb55e36c16ec6911fe`），不是发布签名。

权限复核：`RECORD_AUDIO`、`POST_NOTIFICATIONS`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_MICROPHONE`、`WAKE_LOCK`、`SYSTEM_ALERT_WINDOW`，以及 AndroidX 自动附加的包内 `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`；**未出现 `INTERNET`、`QUERY_ALL_PACKAGES` 或开机广播权限**。模型、tokens、keywords 与许可文本在 APK 的 `assets/` 中都是 STORED（不压缩）条目。

## 已静态核对的行为与边界

以下依据源码与配置审阅，不等于真机动态验证：

- 主界面展示唯一目标应用、权限状态与最近事件；监听进行中不更换目标，需先停止。
- 开始前申请 `RECORD_AUDIO` 与（Android 13+）`POST_NOTIFICATIONS`；缺少可选悬浮窗权限时，提示用户“去开启 / 仍然开始 / 取消”，不会偷偷忽略。
- 命中后重置模型流、进入约 3 秒冷却并丢弃该时段音频；冷却结束后回到监听状态；目标缺失/启动异常会发通知。
- 存在悬浮窗权限时尝试直接打开所选目标；没有时发高优先级可点击通知。Android 和厂商对后台启动与麦克风服务的限制仍可能改变最终行为。
- 无 `INTERNET` 声明，不写录音文件，不用网络下载模型；进程被杀后不承诺自动恢复。

## 尚未验证和已知限制

- **没有连接真机或模拟器**：未验证麦克风采集、权限弹窗、常驻通知、3 秒冷却计时、切后台/锁屏、目标 app 启动或通知点击的真实表现。
- **没有“豆包豆包”正样本录音**：未计算唤醒率、误唤醒率、远场/噪声下鲁棒性；官方 `zh_5.wav` 只是模型管线冒烟检查。
- 没有验证各家 Android 厂商的省电、自启和后台启动策略；`SYSTEM_ALERT_WINDOW` 路线仍可能被系统或目标应用限制。
- 应用目标选择只查询有 Launcher 入口的应用；默认优先显示名恰为“豆包”的 app，非该名称的应用可按用户选择使用。
- Debug 签名、`targetSdk 34` 与 `OldTargetApi` 告警属于本次原型交付的已知事项；正式发布需正式签名、更新目标 SDK 并补做设备测试。
- 本机用 `.tools` 缓存 JDK、Android SDK 和 Python 依赖；它们没有打包进仓库。完整重建步骤见根目录 [README](../README.md)。
