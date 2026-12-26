# WakeRoutine 验证记录

验证日期：2026-12-26（Asia/Shanghai）。环境：Windows，JDK 17（Corretto 17.0.21.1），Gradle 8.9，Android Gradle Plugin 8.7.3，Kotlin 2.0.21。本记录对应 **v0.2.0（versionCode 2）**：在 v0.1.0 基础上加入 5 个可选内置唤醒词。

## 结论

| 项目 | 结果 | 说明 |
| --- | --- | --- |
| 干净 `assembleDebug` | **通过** | 三个按 ABI 拆分的 v0.2.0 debug APK，Gradle 输出见[构建与 lint 日志](evidence/gradle-build-lint.txt) |
| `lintDebug` | **通过** | **0 errors，3 warnings**；逐条见[lint 文本报告](evidence/lint-results-debug.txt) |
| 交付 APK 校验 | **3/3 通过** | SHA-256、包信息、权限、zip 对齐与 v2 签名；见[APK 校验输出](evidence/apk-verification.txt) |
| APK 内的唤醒词资源 | **3/3 包均有 5 个** | 每个 APK 都含 5 个独立的 `assets/kws/keywords*.txt`（STORED）；见[关键词资源清单](evidence/apk-wake-word-assets.txt) |
| 5 个关键词资源加载 | **5/5 已加载** | 桌面端 `KeywordSpotter` 分别接受五个资源；见[资源加载冒烟 JSON](evidence/wake-word-assets-smoke.json) |
| 桌面端模型管线 | **通过（仅冒烟检查）** | 用官方中文测试音频运行同一 KWS 配置，检测到 2 个模型词，见[模型检查 JSON](evidence/official-model-check.json) |
| 真机/模拟器端到端 | **未执行** | 未在 Android 设备上安装实跑；不把桌面结果当作手机端或准确率验证 |

因此，这次交付的是**已编译、已做静态与打包校验、可侧载的原型**，而不是宣称已在每台手机上通过验收的成品。

## 构建和静态检查

对工程执行 `clean :app:assembleDebug :app:lintDebug`。最终日志：[`docs/evidence/gradle-build-lint.txt`](evidence/gradle-build-lint.txt)。输出为 `BUILD SUCCESSFUL in 1m 2s`（49 个 task executed）；Kotlin 仅有一条既有的 `scaledDensity` deprecation warning。日志中另有本机环境对 `C:\Users\acer\.android` 不可写的 analytics 提示，这是一个可忽略的构建环境提示，不参与本次构建的退出码。

最终 lint 只剩 3 条 warning，没有 error：

1. **`OldTargetApi`** — `targetSdk 34` 不是构建时可用的最新版本。这是有意选定的目标版本；`compileSdk 35`，未声称已在 Android 15 的 target 行为下验证。
2. **`ObsoleteSdkInt`** — `res/mipmap-anydpi-v26/` 的 `-v26` 限定符在 `minSdk 26` 下是多余的。曾按提示移到 `res/mipmap-anydpi/`，结果 AAPT 报 `resource mipmap/ic_launcher not found`；已保留可正常构建的 `mipmap-anydpi-v26/`。
3. **`Overdraw`** — `res/layout/item_app_choice.xml` 的列表行使用 `?attr/selectableItemBackground`。这是用于点击反馈的背景，接受这一轻微过度绘制的提示。

没有因降低 `minSdk`、开启 `abortOnError=false` 或关闭 lint 检查来“消除”告警。

## 模型与关键词

模型：`sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20`。v0.2.0 共 5 个唤醒词，默认保持 `豆包豆包`。

- 原始词条：[`keywords/keywords_raw.txt`](../keywords/keywords_raw.txt)，每行是短语、权重/阈值和唯一别名。
- 编码后的资源位于 `android/app/src/main/assets/kws/`；`tools/generate_keywords.py` 从同一条 raw 行生成一个 asset：

| 唤醒词 | 持久化 id | Android asset | 字节数 |
| --- | --- | --- | ---: |
| 豆包豆包 | `doubao_doubao` | `keywords.txt` | 50 |
| 小爱同学 | `xiaoai_tongxue` | `keywords_xiaoai_tongxue.txt` | 51 |
| 小艺小艺 | `xiaoyi_xiaoyi` | `keywords_xiaoyi_xiaoyi.txt` | 50 |
| 小度小度 | `xiaodu_xiaodu` | `keywords_xiaodu_xiaodu.txt` | 50 |
| 小布小布 | `xiaobu_xiaobu` | `keywords_xiaobu_xiaobu.txt` | 50 |

- 生成方式：`sherpa_onnx.text2token(..., tokens_type="phone+ppinyin")`。实际生成内容（去掉行尾换行）为：

```text
d òu b āo d òu b āo :1.0 #0.25 @doubao_doubao
x iǎo ài t óng x ué :1.0 #0.25 @xiaoai_tongxue
x iǎo y ì x iǎo y ì :1.0 #0.25 @xiaoyi_xiaoyi
x iǎo d ù x iǎo d ù :1.0 #0.25 @xiaodu_xiaodu
x iǎo b ù x iǎo b ù :1.0 #0.25 @xiaobu_xiaobu
```

- 模型目录默认是 `.tools/model/sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20`；模型原始归档 SHA-256 曾在本机核对为 `68447f4feb4dee7ef99a4af5c674c73f47842f8e5e7ecea14cc709cf8823d069`。
- 打包文件：encoder-int8（4,599,656 B）、decoder（759,829 B）、joiner-int8（86,629 B）、tokens（1,928 B）和上述 5 个 keywords asset。模型与 tokens/keywords 均来自随包官方模型目录；`en.phone` 只用于生成关键词，没有装入 APK。
- 模型配置由 `WakeWordService.buildKeywordSpotterConfig(keywordsAsset)` 构建：`keywordsFile` 为所选唤醒词对应的 asset，`keywordsScore=1.0`、`keywordsThreshold=0.25`、`numTrailingBlanks=1`、`maxActivePaths=4`；`createStream()` 不传关键词串，避免把其他词追加到默认列表。

### 桌面检查的具体结果

用 Python 3.12、numpy 2.5.5、Sherpa-ONNX 2.0.4 和官方 `test_wavs/zh_5.wav`（16 kHz，4.153 秒）跑 `tools/verify_keyword.py`，每轮 1,600 个采样、末尾补 0.66 秒静音、单线程。

- **五个新资源加载冒烟**：依次把五个关键词 asset 传给桌面 `KeywordSpotter`，五次都成功构造并完成解码；用同一段 `zh_5.wav` 检查时均为 0 次命中（该音频不是这五个词的发音样本，不能据此判断识别率）。详见 [`docs/evidence/wake-word-assets-smoke.json`](evidence/wake-word-assets-smoke.json)。
- **既有官方词表检查**：用官方 `test_wavs/keywords.txt` 时检测命中 2 次 —— `周望军` @ 1.5 s、`落实` @ 2.8 s；模型处理耗时 **0.073 秒**。证据见 [`docs/evidence/official-model-check.json`](evidence/official-model-check.json)。
- 作用：确认随包模型文件能在 Sherpa-ONNX 运行时加载并产生结果，并确认五个新词条资源都能被同一个模型接受。
- **不能证明**：这五个唤醒词各自的召回率/误唤醒率、手机麦克风增益和噪声环境下的表现、3 秒冷却与启动目标交互。

## APK 交付校验

脚本：`tools/verify-artifacts.ps1`；执行方式（PowerShell 5.1）：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\verify-artifacts.ps1 -AndroidSdk <Android SDK 路径>
```

最近一次输出见 [`docs/evidence/apk-verification.txt`](evidence/apk-verification.txt)。检查结果：

| APK | 字节数 | SHA-256 |
| --- | ---: | --- |
| `WakeRoutine-v0.2.0-arm64-v8a-debug.apk` | 48,855,414 | `a78f33698ef72f2d609df37dbf6b545b954509b746a9b513cdf850cbeb36cdbe` |
| `WakeRoutine-v0.2.0-armeabi-v7a-debug.apk` | 37,607,346 | `ad7f4dc6a46940d19bd67b48d81dd31c5e1c60433b44dc9c9855d92e4d03f6d9` |
| `WakeRoutine-v0.2.0-universal-debug.apk` | 159,728,388 | `87f49558c38998667f7ee91d46e6821ec4251645e7dbf191562890211448ac72` |

三包均为 `com.wakeroutine.app.debug`、versionCode 2、versionName `0.2.0-debug`、minSdk 26、targetSdk 34、compileSdk 35。arm64-v8a 与 armeabi-v7a 包只含对应原生 ABI；universal 包含 `arm64-v8a`、`armeabi-v7a`、`x86`、`x86_64`。

三个 APK 的 `zipalign -c -P 16 4` 和 `apksigner verify --verbose` 均通过；签名方案为 v2，证书为 Android Debug（证书 SHA-256 `40763e7b01b113765f071f93c0a50c17135f1319b7e355fb55e36c16ec6911fe`），不是发布签名。

权限复核：`RECORD_AUDIO`、`POST_NOTIFICATIONS`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_MICROPHONE`、`WAKE_LOCK`、`SYSTEM_ALERT_WINDOW`，以及 AndroidX 自动附加的包内 `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`；**未出现 `INTERNET`、`QUERY_ALL_PACKAGES` 或开机广播权限**。

APK 资源复核：三个 APK 各含 5 个 `assets/kws/keywords*.txt`，均为 STORED；每个文件的大小和词条内容见 [`docs/evidence/apk-wake-word-assets.txt`](evidence/apk-wake-word-assets.txt)。

## 已静态核对的行为与边界

以下依据源码与配置审阅，不等于真机动态验证：

- 主界面“01 唤醒词”显示五个 Chip：豆包豆包、小爱同学、小艺小艺、小度小度、小布小布；默认和未知持久化 id 均回退到豆包豆包。选中项写入 `wake_word_id`。监听进行中点击其他项会提示先停止并回滚选中，不会重启或切换当前会话。
- 开始监听时读取并捕获一个 `WakeWordOption`，worker 只加载它的 asset；加载中、监听中、命中和提醒通知的短语文案都使用这个选项。表盘、Hero 说明、麦克风说明也随选择更新。
- 开始前申请 `RECORD_AUDIO` 与（Android 13+）`POST_NOTIFICATIONS`；缺少可选悬浮窗权限时，提示用户“去开启 / 仍然开始 / 取消”，不会偷偷忽略。
- 命中后重置模型流、进入约 3 秒冷却并丢弃该时段音频；冷却结束后回到监听状态；目标缺失/启动异常会发通知。
- 存在悬浮窗权限时尝试直接打开所选目标；没有时发高优先级可点击通知。Android 和厂商对后台启动与麦克风服务的限制仍可能改变最终行为。
- 监听中不更换目标；无 `INTERNET` 声明，不写录音文件，不用网络下载模型；进程被杀后不承诺自动恢复。

## 尚未验证和已知限制

- **没有连接真机或模拟器**：未验证五个 Chip 的真机点选、麦克风采集、权限弹窗、常驻通知、3 秒冷却计时、切后台/锁屏、目标 app 启动或通知点击的真实表现。
- **没有五个唤醒词的正样本录音**：未计算唤醒率、误唤醒率、远场/噪声下鲁棒性或混淆情况；桌面 `KeywordSpotter` 加载成功只说明资源格式与模型配置被接受，`zh_5.wav` 的 0 次命中不能当作误唤醒结论。
- 没有验证各家 Android 厂商的省电、自启和后台启动策略；`SYSTEM_ALERT_WINDOW` 路线仍可能被系统或目标应用限制。
- 应用目标选择只查询有 Launcher 入口的应用；默认优先显示名恰为“豆包”的 app，非该名称的应用可按用户选择使用。
- 五个选项是固定内置短语，不是任意文本输入；新增更多词条需同时改 raw、生成 asset、`WakeWordCatalog` 和布局 Chip，并重新测试。
- Debug 签名、`targetSdk 34` 与 `OldTargetApi` 告警属于本次原型交付的已知事项；正式发布需正式签名、更新目标 SDK 并补做设备测试。
- 本机用 `.tools` 缓存 JDK、Android SDK 和 Python 依赖；它们没有打包进仓库。完整重建步骤见根目录 [README](../README.md)。
