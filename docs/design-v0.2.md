# WakeRoutine 设计说明 v0.2

> 本文件记录按 [`app.md`](../app.md) 重做的 Android 实现与界面选择，以及 v0.2.0 新增的内置可选唤醒词。它是设计说明，不是原 APK 的反编译或逐像素复制。

## 1. 目标与边界

**一句话体验**：用户在手机上选好一句唤醒词和目标应用，点一次“开始监听”，之后说出选中的唤醒词，就能在系统允许的前提下直接进入目标应用。

本版只做一个明确的主流程，并把它做稳：

- 内置 5 个离线可选唤醒词：`豆包豆包`（默认）、`小爱同学`、`小艺小艺`、`小度小度`、`小布小布`。它们由 Sherpa-ONNX 的同一个 zipformer KWS 模型在本机识别；一次监听只加载所选短语的资源，不并发监听其他选项。这些只是通用短语，不代表与对应品牌的官方合作或识别效果。
- 停止监听时才可更换唤醒词或目标；监听中点击其他唤醒词会提示先停止并恢复原选择。
- 一个用户选择的可启动应用作为目标，默认排序优先“豆包”，但也可选其他应用。
- 手动开始/停止持续监听；有常驻前台通知；不进云端、不保存录音、不保存音频文件。
- 命中后后台启动目标。没有悬浮窗权限或启动抛异常时，不假装成功，而是发一条可点击的高优先级提醒。
- 约 3 秒冷却，期间丢弃音频，避免连续误触；冷却后恢复监听。
- 不自动开机启动，不在进程被杀后假装仍在监听，不加入额外的后台保活或定时任务。

这不是一个聊天入口，也没有豆包账号、对话、云端或插件能力；它与豆包/字节跳动没有官方关联。

## 2. 视觉方向

设计提案取题为 **“语音是一枚仪表上的开关”**：不用通用聊天界面，而把它做成一张暖纸色、有编辑感的小型监听仪表。

- **色彩**：暖纸底 `paper_50 #F2F3ED`、墨绿 `pine_800 #123C32`、文字墨 `ink_900 #12231E`、青柠信号色 `lime_400 #D0F28A`、陶土提示色 `clay_400 #E56B46`。绿色表示待机/监听，陶土色用于执行与错误。
- **文字层级**：大号、偏书卷气的标题“说一句，打开它。”与克制的无衬线标签并置；大标题用两行断句和留白建立节奏；仪表编号、英文眉题、时间等采用等宽风格的小号大写/编号文字。
- **主视觉**：顶部深绿 Hero 卡内是一枚自绘的 **Signal Dial**：48 根径向刻度组成环形“声纹仪表”，中心显示当前唤醒词的两行文字（如“豆包 / 豆包”或“小爱 / 同学”）。待机时静止；启动、监听和执行时只让刻度相位缓慢移动、用呼吸式的亮度变化表示活跃，不播放夸张动画，也不持续喧闹。
- **布局节奏**：标题 → 深色仪表卡 → “01 唤醒词”选择卡 → “02 唤醒之后”目标应用卡 → “03 开始之前”权限清单 → 开始/停止主按钮 → 最近事件 → 页脚版本号。信息从上到下就是一次准备和启动的路径。
- **控件**：Material 3 风格按钮与卡片，但通过自定义圆角、描边、配色和等宽标签避免“默认模板”感。重要状态同时用文字、颜色和圆点表达，不单靠颜色。
- **唤醒词 Chip**：五个可选项使用 `Widget.Material3.Chip.Filter` 的定制样式；未选为灰绿浅底，选中为青柠底深字并带勾，配合下方的“当前只监听「…」”。监听中 Chip 组淡化且点击只会得到先停止的提示，不改变当前会话。
- **语言**：界面使用中文、简短可操作；无网络/不存录音等隐私信息在开始按钮附近直接说明。

实现使用单 Activity 与 XML View 体系，不引入 Compose；自定义 `SignalDialView` 直接继承 `View` 并用 `Canvas` 绘制，便于保持启动快、依赖少。

## 3. 界面与交互

### 主界面

1. **Hero 卡**
   - 顶部品牌 `WAKE ROUTINE`、右侧离线徽标和 `KWS / 16 kHz` 标签。
   - 状态标签（如“待机”“正在监听”）、Signal Dial 中央标题和随状态变化的消息。
   - 主标题与说明：“把一句‘豆包豆包’，变成一个即刻抵达的入口。声音不离开这台设备。” 其中唤醒词随当前选项动态更新。
2. **唤醒词卡**
   - 卡片包含眉题、说明、五个 Chip（豆包豆包、小爱同学、小艺小艺、小度小度、小布小布）及“当前只监听…”提示。
   - 点击即选中并写入 `wake_word_id`，同时更新 Hero 说明、麦克风说明、Signal Dial 中央文字和表盘 `contentDescription`。监听中不切换资源，先停止才可换词。
3. **目标应用卡**
   - 空状态：“还没有选择应用”；已选状态显示应用名和“唤醒后，直接打开这个应用”；如果目标不可解析则提示重新选择。
   - 监听中点击会提示先停止；停止状态点击打开应用选择器。选择器仅列出有 Launcher 入口的应用，优先将显示名恰为“豆包”的应用置顶，其余按名称排序；每行显示圆形字母徽记、应用名和包名。
4. **权限清单**
   - 三行：麦克风、通知、显示在其他应用上层。每行有说明和“去允许/去开启”或“已允许”状态。
   - 没有授予的权限行可点击；已授予的行禁用点击。麦克风和通知是必需条件，悬浮窗是可选条件。
5. **主按钮区**
   - 空闲时显示“开始监听”；启动、监听、执行中按钮禁用，并显示“停止监听”。
   - 错误后按钮文案变成“重新开始”。状态区域滚回顶部，用户仍能看到错误消息。
6. **最近事件**
   - 显示最近一次状态事件和 `HH:mm:ss` 时间，例如“引擎就绪”“命中『当前唤醒词』”“已发送提醒通知”“冷却结束 · 继续监听”。
7. **页脚**
   - 显示 “v0.2.0-debug / OFFLINE PROTOTYPE” 与隐私说明。

### 状态与按钮/通知

| `WakePhase` | 界面含义 | 主按钮 | 常驻通知 |
| --- | --- | --- | --- |
| `IDLE` | 待机，可以调整目标 | 开始监听可用 | 移除 |
| `STARTING` | 正加载离线模型并创建音频资源 | 禁用开始、可停止 | “正在准备离线监听” |
| `LISTENING` | 正在监听，可以说话 | 可停止 | “正在监听『当前唤醒词』”，附目标与停止操作 |
| `EXECUTING` | 已命中，正在尝试打开/已切换为提醒；也覆盖冷却期间 | 可停止 | “正在处理唤醒”，冷却结束后回到 `LISTENING` 通知 |
| `ERROR` | 启动/运行出错；须处理或重新开始 | “重新开始”可用 | 移除常驻监听通知；提醒通知可能仍保留 |

`WakeRuntime` 是进程内的状态总线，故意不持久化：进程死亡后 UI 不会误以为服务还在监听。它用主线程 `Handler` 串行发布 `WakeSnapshot(phase, message, lastEvent, lastEventMillis)`，Activity 在 `onStart`/`onStop` 注册和注销监听；新监听者会立刻收到最新快照。

### 首次开始与覆盖层决策

- 有目标且可解析 → 如果没有麦克风/Android 13+ 通知权限，通过 `RequestMultiplePermissions` 请求；返回后重新检查。
- 麦克风或系统通知总开关不可用 → 弹出解释对话框并打开本应用系统设置，不启动服务。
- 必需权限齐备但 `Settings.canDrawOverlays(this)` 为 false → 弹出选择：
  - **去开启**：打开本应用的“显示在其他应用上层”设置；
  - **仍然开始**：启动监听，每次命中走提醒通知；
  - **取消**：不启动。
- 权限/悬浮窗都可用 → 通过 `ContextCompat.startForegroundService` 发出 `ACTION_START_LISTENING`。

## 4. 运行时架构

```text
MainActivity / Notification
        │ start / stop
        ▼
WakeWordService (foreground, microphone type)
        │ worker Thread("wake-word-engine")
        ├── AudioRecord 16 kHz / mono / PCM16
        │        │ 1600 samples per loop (~100 ms)
        │        ▼
        │   FloatArray(read) → OnlineStream.acceptWaveform
        │        ▼
        │   KeywordSpotter.decode / isReady → keyword 命中
        │        │
        │        ├── reset 流，3 秒冷却（音频继续读但不喂模型）
        │        └── mainHandler → 启动目标 / 提醒通知
        │
        └── finally：停/释放 AudioRecord、Stream、Spotter、WakeLock
                 └── completeSession：IDLE 或 ERROR、移除前台通知、stopSelf
```

### 4.1 模型配置

`WakeWordService.buildKeywordSpotterConfig(keywordsAsset)` 与桌面验证脚本参数一致，唯一随选项变化的是 `keywordsFile`：

- `FeatureConfig(sampleRate=16000, featureDim=80, dither=0.0f)`。
- `OnlineModelConfig`：encoder `encoder-epoch-13-avg-2-chunk-16-left-64.int8.onnx`、decoder `decoder-epoch-13-avg-2-chunk-16-left-64.onnx`、joiner `joiner-epoch-13-avg-2-chunk-16-left-64.int8.onnx`、`tokens=kws/tokens.txt`；CPU、单线程、`modelType=""`（由文件自动推断）。
- `KeywordSpotterConfig`：`maxActivePaths=4`、`keywordsFile`＝所选唤醒词的独立 asset（见下表）、`keywordsScore=1.0f`、`keywordsThreshold=0.25f`、`numTrailingBlanks=1`。
- 使用 `KeywordSpotter(assets, config)` 资源构造，`createStream()` 不传自定义关键词串（避免在资源关键词之外再次追加）。`decode()` 后用 `getResult(stream).keyword`；命中即 `reset(stream)`。

| 唤醒词 | 别名 / 持久化 id | keywords asset |
| --- | --- | --- |
| 豆包豆包 | `doubao_doubao` | `kws/keywords.txt` |
| 小爱同学 | `xiaoai_tongxue` | `kws/keywords_xiaoai_tongxue.txt` |
| 小艺小艺 | `xiaoyi_xiaoyi` | `kws/keywords_xiaoyi_xiaoyi.txt` |
| 小度小度 | `xiaodu_xiaodu` | `kws/keywords_xiaodu_xiaodu.txt` |
| 小布小布 | `xiaobu_xiaobu` | `kws/keywords_xiaobu_xiaobu.txt` |

`WakeWordCatalog` 定义选项及映射，`AppPreferences.getWakeWord()` 用持久化 id 查找并在未知 id 时回退到豆包豆包。`startSession()` 时把选中的 `WakeWordOption` 捕获到本次会话；worker 只加载它对应的 asset，界面消息与通知使用同一个短语，避免停止/重开过程中显示错词。`tools/generate_keywords.py` 从 `keywords/keywords_raw.txt` 的每个别名分别生成一个资源。

### 4.2 音频与生命周期

- `AudioRecord` 使用 `MIC`、16 kHz、单声道、PCM16；每轮读取最多 1600 个样本（约 100 ms），只把实际 `read` 个样本转成 Float 喂给模型，避免缓冲区旧数据被当成新音频。
- 冷却：命中时把 `cooldownUntil` 设为当前 `elapsedRealtime()+3000`。等待期间仍从 `AudioRecord.read` 排空数据但不喂模型，以免之后读到陈旧积压；到期后将阶段从 `EXECUTING` 更新为 `LISTENING`。
- 会话用一个自增 `generation` 标识，所有异步回主线程的状态操作先检查代次与 `stopRequested`，防止旧会话的收尾消息覆盖新会话或停止后的状态。
- 停止来源：Activity 按钮、常驻通知的“停止监听”、系统销毁。`requestStop()` 置标记并停止 `AudioRecord` 使阻塞中的 `read` 返回，`interrupt()` worker；`finally` 释放所有资源后通过 `completeSession` 统一发布 `IDLE` 或 `ERROR`。
- 服务 `START_NOT_STICKY`，进程退出后系统不会自动把监听重新拉起来；没有 BOOT_COMPLETED 接收器。服务设置 `stopWithTask=false`，但实际后台存活仍取决于系统的电量和进程管理。
- 服务未持有 Binder；Activity 和服务只通过 `WakeRuntime`（进程内状态）和 `SharedPreferences`（目标配置）协作。

### 4.3 命中后的路径

1. 读取 `AppPreferences.getTarget()`；若监听过程中目标被清除/不可用，停止并进入 `ERROR`，同时发“目标应用已不可用”的高优先级通知。点击该通知回 WakeRoutine。
2. `resolveTargetIntent()` 的顺序：
   - `PackageManager.getLaunchIntentForPackage` 并验证可解析；
   - 保存的显式组件（仅当包名仍匹配且验证可解析）；
   - 该包当前可用的 MAIN/LAUNCHER Activity；
   - 三者都无 → 视为目标缺失。
3. 有 `SYSTEM_ALERT_WINDOW`：`startActivity(launchIntent)`（带 `NEW_TASK | RESET_TASK_IF_NEEDED`）。若过程抛异常，先重查目标是否还在；不在了走目标缺失，仍在则发送提醒通知并更新为执行状态。
4. 无 `SYSTEM_ALERT_WINDOW`：不调用 `startActivity`，直接发高优先级、可点击、自动取消的“已听到『当前唤醒词』”通知。PendingIntent 指向同一个目标 Intent，所以手动点击仍遵循系统对目标应用的正常权限。

因为 Activity 后台启动还受系统版本与厂商策略影响，提醒通知始终是明确的用户可见 fallback，不当成“必然成功”的静默替代。

### 4.4 设置与隐私

- `AppPreferences`：名为 `wake_routine` 的 `SharedPreferences`，只保存目标的 `packageName`、`label`、`componentName` 和所选唤醒词的 id（`wake_word_id`）；不保存识别结果、音频或模型路径。缺少或未知的唤醒词 id 回退为 `doubao_doubao`。
- `TargetApps.loadInstalledLauncherApps` 通过 `ACTION_MAIN + CATEGORY_LAUNCHER` 查询并去重、排除自身包名；`<queries>` 只声明这个 Intent，不申请 `QUERY_ALL_PACKAGES`。
- Manifest 不声明 `INTERNET`。`android:allowBackup=false`、`usesCleartextTraffic=false`。
- 模型/资源/许可文件都放在 APK `assets/kws` 与 `assets/licenses`；`androidResources.noCompress` 包含 `onnx` 和 `txt`，让模型可以直接被原生运行时映射，避免额外复制。

## 5. 通知

| Channel / ID | 重要性 | 内容 | 行为 |
| --- | --- | --- | --- |
| `wake_listening` / 2001 | `IMPORTANCE_LOW`，静音、不振动、无角标 | 启动中/监听中/执行中的持续状态 | 常驻 `ongoing`，点击回主界面；带“停止监听”动作 |
| `wake_alerts` / 2002 | `IMPORTANCE_HIGH` | 命中但需点击打开的通知，或目标不可用需返回应用的提醒 | 高优先级、自动取消、可点击；`SYSTEM_ALERT_WINDOW` 路线不会发提醒 |

主界面的 PendingIntent 使用 `FLAG_UPDATE_CURRENT | FLAG_IMMUTABLE` 和固定请求码；停止动作通过 `PendingIntent.getService` 发送服务内部 `ACTION_STOP_LISTENING`。

## 6. 代码与资源地图

| 路径（相对 `android/app/src/main/`） | 作用 |
| --- | --- |
| `java/com/wakeroutine/app/MainActivity.kt` | 单一界面、权限申请、选择目标、渲染状态、启动/停止 |
| `java/com/wakeroutine/app/WakeWordService.kt` | 前台服务、音频循环、KWS、冷却、目标启动/提醒、通知 |
| `java/com/wakeroutine/app/WakeRuntime.kt` | 状态枚举/快照、主线程监听总线 |
| `java/com/wakeroutine/app/WakeWords.kt` | 五个内置唤醒词、别名/资源映射、默认值 |
| `java/com/wakeroutine/app/AppPreferences.kt` | 目标与唤醒词 id 持久化 |
| `java/com/wakeroutine/app/TargetApps.kt` | 查询 Launcher 应用、解析目标 Intent |
| `java/com/wakeroutine/app/SignalDialView.kt` | Canvas 自绘 48 刻度声纹仪表与动画 |
| `res/layout/activity_main.xml` | 主界面布局 |
| `res/layout/item_app_choice.xml` | 应用选择器列表行 |
| `res/values/colors.xml`、`themes.xml`、`strings.xml` | 色板、Material 3 主题、Chip 样式与中文文案 |
| `res/color/chip_wake_*.xml` | 唤醒词 Chip 的背景、文字、描边状态选择器 |
| `res/drawable/`、`res/mipmap-anydpi-v26/` | 饼图/按钮背景、图标、adaptive icon |
| `assets/kws/` | 模型文件、tokens、编码后关键词 |
| `assets/licenses/` | Sherpa-ONNX 许可和第三方声明 |
| `AndroidManifest.xml` | 单 Activity、非导出服务、权限、`<queries>` |

构建采用 `compileSdk 35 / targetSdk 34 / minSdk 26`，applicationId 为 `com.wakeroutine.app`，debug 变体追加 `.debug` 后缀并使用 `-debug` versionName；`splits.abi` 生成三个 APK，universal 包含 arm64-v8a、armeabi-v7a、x86、x86_64。

## 7. 取舍与后续可做项

- 一次只加载一条唤醒词并只服务一个目标应用，以保持界面与状态机清晰；并发多关键词、任意文本唤醒词和快捷方式等未做。v0.2.0 的五个短语是固定内置选项，新增短语需要同时维护 `keywords_raw.txt`、生成的 asset、`WakeWordCatalog` 和布局中的 Chip。
- 没有悬浮窗时提供通知 fallback 而不是反复强拉 Activity；这降低了静默失败，但体验需要用户多一次点击。
- 模型和 native 库体积较大，因此提供按 ABI 拆分的 APK；这是有意取舍，没有做模型裁剪或按需下载。
- Debug 构建、无发布签名、无 CI 签名密钥；正式发布前需替换签名与 versionCode，并在真机/各厂商系统做兼容性测试。
- 没有自行选择顶层开源许可证；第三方许可见 `assets/licenses/THIRD-PARTY-NOTICES.txt` 和模型官方许可链接。
