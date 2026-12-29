# WakeRoutine 设计说明 v0.4

> 本文件记录按 [`app.md`](../app.md) 重做的 Android 实现与界面选择、v0.2.0 新增的内置可选唤醒词、v0.3.0 新增并在 v0.3.1 修订的可选“校准自动点击”，以及 v0.4.0 的一次性唤醒与麦克风释放。它是设计说明，不是原 APK 的反编译或逐像素复制。

## 1. 目标与边界

**一句话体验**：用户在手机上选好一句唤醒词和目标应用；需要时，再校准一个要点按的屏幕位置并开启“自动点击”。点一次“开始监听”，之后说出选中的唤醒词，就能在系统允许的前提下直接进入目标应用，并在目标界面稳定后自动点一下校准的位置。

本版只做明确的主流程，并把它做稳：

- 内置 5 个离线可选唤醒词：`豆包豆包`（默认）、`小爱同学`、`小艺小艺`、`小度小度`、`小布小布`。它们由 Sherpa-ONNX 的同一个 zipformer KWS 模型在本机识别；一次监听只加载所选短语的资源，不并发监听其他选项。这些只是通用短语，不代表与对应品牌的官方合作或识别效果。
- 停止监听时才可更换唤醒词、目标或自动点击配置；监听中点击其他唤醒词或改动相关开关会提示先停止，并恢复原选择。
- 一个用户选择的可启动应用作为目标，默认排序优先“豆包”，但也可选其他应用。
- 可选的**自动点击**默认关闭：用户先在目标 App 的界面上校准一个屏幕坐标；之后每次由本应用唤醒打开目标，若目标界面稳定在前台，则通过已启用的无障碍服务在该坐标轻点一次。它不读取页面文字或控件树，不重试，也不在目标未打开时点击。
- 手动开始监听；每次成功命中后立即停止监听并释放麦克风，不自动恢复。等待自动点击期间只保留一次已武装的点击能力，不再录音。有常驻前台通知；不进云端、不保存录音、不保存音频文件、不保存截图。
- 未开启自动点击时，命中后后台启动目标；没有悬浮窗权限或启动抛异常时，不假装成功，而是发一条可点击的高优先级提醒。开启自动点击时，悬浮窗权限是选点和后台启动的必需条件。
- 开启自动点击时，目标未打开、无障碍服务未连接、屏幕变化、设备锁定或手势被拒绝，都会在界面和提醒通知中拿明原因；不会把“已发起点击”当成“已点击”。
- **一次性唤醒（one-shot）**：命中并得到合法目标后立即离开音频循环，在后台启动目标（或走通知回退）之前停掉并释放 `AudioRecord`；界面和执行流程最终进入 `IDLE`，再次监听需用户手动点“开始监听”。自动点击的回调仍可在无麦克风时完成。
- 不自动开机启动，不在进程被杀后假装仍在监听，不加入额外的后台保活或定时任务。

这不是一个聊天入口，也没有豆包账号、对话、云端或插件能力；它与豆包/字节跳动没有官方关联。

## 2. 视觉方向

设计提案取题为 **“语音是一枚仪表上的开关”**：不用通用聊天界面，而把它做成一张暖纸色、有编辑感的小型监听仪表。

- **色彩**：暖纸底 `paper_50 #F2F3ED`、墨绿 `pine_800 #123C32`、文字墨 `ink_900 #12231E`、青柠信号色 `lime_400 #D0F28A`、陶土提示色 `clay_400 #E56B46`。绿色表示待机/监听，陶土色用于执行与错误。
- **文字层级**：大号、偏书卷气的标题“说一句，打开它。”与克制的无衬线标签并置；大标题用两行断句和留白建立节奏；仪表编号、英文眉题、时间等采用等宽风格的小号大写/编号文字。
- **主视觉**：顶部深绿 Hero 卡内是一枚自绘的 **Signal Dial**：48 根径向刻度组成环形“声纹仪表”，中心显示当前唤醒词的两行文字（如“豆包 / 豆包”或“小爱 / 同学”）。待机时静止；启动、监听和执行时只让刻度相位缓慢移动、用呼吸式的亮度变化表示活跃，不播放夸张动画，也不持续喧闹。
- **布局节奏**：标题 → 深色仪表卡 → “01 唤醒词”选择卡 → “02 唤醒之后”目标应用卡 → `AUTO TAP / 自动点击`校准卡 → “03 开始之前”权限清单 → 开始/停止主按钮 → 最近事件 → 页脚版本号。自动点击卡紧跟在目标卡之后，信息从上到下就是一次准备和启动的路径。
- **控件**：Material 3 风格按钮与卡片，但通过自定义圆角、描边、配色和等宽标签避免“默认模板”感。重要状态同时用文字、颜色和圆点表达，不单靠颜色。
- **唤醒词 Chip**：五个可选项使用 `Widget.Material3.Chip.Filter` 的定制样式；未选为灰绿浅底，选中为青柠底深字并带勾，配合下方的“当前只监听「…」”。监听中 Chip 组淡化且点击只会得到先停止的提示，不改变当前会话。
- **自动点击卡**：眉题为 `AUTO TAP / 自动点击`，标题为“打开后，自动点一下”，右上角是 `MaterialSwitch`，默认关闭。下方依次显示当前状态或已保存的坐标，以及“选择点击位置 / 清除位置”两个轻量按钮。开关与选点入口按目标、屏幕签名和无障碍连接状态启用；监听中禁用。
- **选点准星**：选点阶段先在目标 App 上方悬浮一个可拖动的“选点 / 关闭”胶囊；点击“选点”后换成全屏半透明变暗的圆形准星，可拖动对准按钮，面板实时显示 `X · Y` 坐标，底部是“取消”和青柠色的“记住这里”。它只保存坐标，不读取页面内容。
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
   - 更换或清除目标会同时清除自动点击位置和开关，避免把旧目标的坐标误用到新目标。
4. **自动点击卡**
   - 状态依优先级显示：未选目标 / 尚未选点 / 已保存坐标（目标名和 `(x, y)`）/ 屏幕尺寸或方向已变化。无有效点位时隐藏“清除位置”。
   - 开关默认关闭；只有存在有效点位且目标匹配时才能打开。打开时若无障碍服务尚未开启，会弹出解释并提供“去开启”按钮；真正开始监听前还会检查服务已连接。
   - “选择点击位置”需要目标可解析、悬浮窗权限已允许，以及无障碍服务已启用并连接；“清除位置”会关闭并清除自动点击配置。监听中这些控件禁用。
   - 已保存点位不属于当前屏幕尺寸/方向时，界面会关闭自动点击并提示重新选点，不会把旧坐标准确性当作仍然有效。
5. **权限清单**
   - 四行：麦克风、通知、显示在其他应用上层、无障碍服务。每行有说明和“去允许/去开启”或“已允许”状态。
   - 麦克风和通知是监听必需；悬浮窗在未开启自动点击时是可选的，未授权时只能走提醒通知；开启自动点击后悬浮窗是必需条件。无障碍服务只在自动点击开启时是必需条件。
6. **主按钮区**
   - 空闲时显示“开始监听”；启动、监听、执行中开始按钮禁用，并显示“停止监听”。
   - 错误后开始按钮文案变成“重新开始”。状态区域滚回顶部，用户仍能看到错误消息。
7. **最近事件**
   - 显示最近一次状态事件和 `HH:mm:ss` 时间，例如“引擎就绪”“命中『当前唤醒词』”“等待自动点击”“自动点击完成”“自动点击未完成”“已停止监听 · 麦克风已释放”。
8. **页脚**
   - 显示 “v0.4.0-debug / OFFLINE PROTOTYPE” 与隐私说明。

### 状态与按钮/通知

| `WakePhase` | 界面含义 | 主按钮 | 常驻通知 |
| --- | --- | --- | --- |
| `IDLE` | 待机，可以调整目标、唤醒词和自动点击 | 开始监听可用 | 移除 |
| `STARTING` | 正加载离线模型并创建音频资源 | 禁用开始、可停止 | “正在准备离线监听” |
| `LISTENING` | 正在监听，可以说话 | 可停止 | “正在监听『当前唤醒词』”，附目标与停止操作 |
| `EXECUTING` | 已命中，正在启动目标、等待自动点击或已切换为提醒；音频 worker 已结束，麦克风正在或已经释放 | 可停止 | “正在处理唤醒”；本次执行结束后进入 `IDLE` 并移除常驻通知 |
| `ERROR` | 启动/运行出错；须处理或重新开始 | “重新开始”可用 | 移除常驻监听通知；提醒通知可能仍保留 |

`WakeRuntime` 是进程内的状态总线，故意不持久化：进程死亡后 UI 不会误以为服务还在监听。它用主线程 `Handler` 串行发布 `WakeSnapshot(phase, message, lastEvent, lastEventMillis)`，Activity 在 `onStart`/`onStop` 注册和注销监听；新监听者会立刻收到最新快照。

### 首次开始与覆盖层决策

- 有目标且可解析 → 先检查自动点击配置（若开启）是否完整：
  - 点位不存在、与当前屏幕不匹配、无障碍服务未开启或尚未连接 → 不启动，界面提示并给出对应设置入口或重新选点提示。
  - 无障碍服务已开启但尚未连接 → 提示回到系统设置重新开关一次。
- 再检查麦克风/Android 13+ 通知权限；缺失时通过 `RequestMultiplePermissions` 请求，返回后重新检查。
- 麦克风或系统通知总开关不可用 → 弹出解释对话框并打开本应用系统设置，不启动服务。
- 开启自动点击但没有悬浮窗权限 → 弹出解释对话框，打开本应用的“显示在其他应用上层”设置；此时没有“仍然开始”的选项。因为校准和把目标带到前台都依赖悬浮窗权限，宁可不启动也不在没有确认点击路径时假装会自动点击。
- 未开启自动点击、必需权限齐备但 `Settings.canDrawOverlays(this)` 为 false → 沿用原选择：
  - **去开启**：打开本应用的“显示在其他应用上层”设置；
  - **仍然开始**：启动监听，每次命中走提醒通知；
  - **取消**：不启动。
- 权限/覆盖层条件齐备 → 通过 `ContextCompat.startForegroundService` 发出 `ACTION_START_LISTENING`。

### 自动点击的校准与执行

1. 用户先在主界面选中目标应用，再点“选择点击位置”。主界面打开一个全屏透明的 `PointPickerOverlay`，先显示可拖动的“选点 / 关闭”悬浮胶囊，然后尝试启动目标 App。
2. 用户在目标 App 内把界面调到要点击的页面（例如豆包会话页），点胶囊上的“选点”。此时胶囊被移除并换成全屏半透明变暗的准星层。拖动圆形准星到按钮上，确认面板中的 `X · Y` 后点“记住这里”。
3. 确认时会把屏幕坐标四舍五入并限制在 `0 .. width-1` / `0 .. height-1` 内，然后和当前屏幕的 `width / height / rotation`、当前目标包名一起保存。目标若已改变，本次选点作废；按返回键会取消选点并回到 WakeRoutine。
4. 回到主界面后，自动点击开关不会因保存点位而自动打开，仍需用户主动打开。
5. 监听中命中后：先启动目标 App。带悬浮窗权限的启动路径成功且开启自动点击时，`AutoTapEngine.arm` 开始一次性的等待：
   - 记录 8 秒总等待上限；无障碍服务每次收到 `TYPE_WINDOW_STATE_CHANGED` 只把包名交给引擎，输入法包会被过滤；
   - 目标包第一次出现后，再等 900 ms 让界面稳定；如果又切到其他包，立即以“目标离开前台”失败；如果目标包重新出现，则重新等待；
   - 900 ms 后再次检查目标仍在前台、屏幕签名一致、设备亮屏且未锁屏；然后以 `ViewConfiguration.getTapTimeout()` 作为时长的单点手势向已保存坐标发送一次点击（当前 Android 通常为 100 ms）；
   - 手势完成后显示“已自动点击已保存的位置”；失败则显示具体原因并发送高优先级提醒。一次唤醒最多一次尝试，不重试。重新开始监听会取消上一次尚未完成的等待。
6. 没有悬浮窗权限的命中路径仍只发高优先级提醒，不会自动点击。目标启动失败或目标不可用时也不会武装自动点击。

自动点击依赖无障碍服务的 `dispatchGesture`，系统可能因为设备策略、透明度/动画限制或厂商实现拒绝手势；这类失败会明确显示，不会悄悄重试或假装成功。

**v0.3.1 修订**：用户真机反馈 v0.3.0 显示“系统取消了点击手势。”。v0.3.0 固定使用 64 ms 的 `StrokeDescription`；v0.3.1 改用 `ViewConfiguration.getTapTimeout()`（当前 Android 通常为 100 ms，Android CTS 的点击辅助代码也使用该值），以符合系统对点击的预期节奏。`GestureResultCallback.onCancelled()` 不返回取消原因；真实手指触摸、其他无障碍服务的新手势、厂商实现或系统策略都可能取消注入手势。v0.3.1 保留“一次唤醒只派发一次、不自动重试”的策略，并在失败文案中提示避开触摸和其他无障碍手势、反馈机型和 Android 版本。这是根据公开资料和用户真机反馈做的兼容性修复；开发者没有连接真机复现，也不能保证已消除所有取消原因。

**v0.4.0 修订**：命中后不再进入“音频继续读取但不喂模型、3 秒冷却后自动恢复监听”的路径。`WakeWordService` 在命中后立刻离开采样循环，`finally` 先停止并释放 `AudioRecord`，随后才由主线程完成启动/提醒流程。若开启自动点击，音频 worker 可以比点击回调更早退出；此时前台服务仅为这一次待执行点击保活（不持有录音），点击成功、失败或超时后统一进入 `IDLE` 并 `stopSelf()`。最终状态文案明确提示“监听已停止，麦克风已释放。再次使用请点「开始监听」。”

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
         │        ├── reset 流 → 立即结束音频循环（不再进入下一轮采样）
         │        └── mainHandler → 启动目标 / 提醒通知
        │                 └── 若已开启自动点击且有悬浮窗权限：
        │                     AutoTapEngine → 等目标窗口 → 无障碍手势点击一次
        │
         └── finally：停/释放 AudioRecord、Stream、Spotter、WakeLock
                    └── mainHandler → completeSession；若有点击待执行则只保活、不取消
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
- 一次性唤醒：命中后设 `wakeHandled = true` 并立即跳出内层解码循环，再跳出外层采样循环，不再调用 `AudioRecord.read`。`finally` 停掉并释放 `AudioRecord`、`OnlineStream`、`KeywordSpotter` 和 wake lock，然后投递 `completeSession`。没有 3 秒冷却，也不会在唤醒后自动回到 `LISTENING`。
- 正常命中且没有自动点击时，`finally` 清理完成后 `completeSession` 调用 `finishStoppedSession()`，发布 `IDLE`、移除常驻通知并 `stopSelf()`。开启自动点击时，`autoTapPending` 为 true 的期间音频线程和录音已经结束；`completeSession` 只让出线程、不取消 `AutoTapEngine`，等回调到达后由 `finishStoppedSession(outcome)` 统一发布终态。自动点击回调和 worker 清理无论谁先到，都只产生一次 `IDLE` 转换。
- 会话用一个自增 `generation` 标识，所有异步回主线程的状态操作先检查代次与 `stopRequested`；自动点击的异步回调同样检查，防止旧会话的收尾消息覆盖新会话或停止后的状态。
- 停止来源：唤醒命中（一次性结束）、Activity 按钮、常驻通知的“停止监听”、系统销毁。`requestStop()` 会取消未完成的自动点击、置标记并停止 `AudioRecord` 使阻塞中的 `read` 返回，`interrupt()` worker；`finally` 释放所有音频资源，之后通过 `completeSession` 统一发布 `IDLE` 或 `ERROR`。若此时音频线程已退出、仅剩待执行点击，`requestStop()` 直接收尾。
- 服务 `START_NOT_STICKY`，进程退出后系统不会自动把监听重新拉起来；没有 BOOT_COMPLETED 接收器。服务设置 `stopWithTask=false`，但实际后台存活仍取决于系统的电量和进程管理。
- 服务未持有 Binder；Activity 和服务只通过 `WakeRuntime`（进程内状态）、`AutoTapEngine`（进程内一次性调度）和 `SharedPreferences`（目标、唤醒词及自动点击配置）协作。

### 4.3 命中后的路径

1. 读取 `AppPreferences.getTarget()`；若监听过程中目标被清除/不可用，停止并进入 `ERROR`，同时发“目标应用已不可用”的高优先级通知。点击该通知回 WakeRoutine。
2. `resolveTargetIntent()` 的顺序：
   - `PackageManager.getLaunchIntentForPackage` 并验证可解析；
   - 保存的显式组件（仅当包名仍匹配且验证可解析）；
   - 该包当前可用的 MAIN/LAUNCHER Activity；
   - 三者都无 → 视为目标缺失。
3. 有 `SYSTEM_ALERT_WINDOW`：`startActivity(launchIntent)`（带 `NEW_TASK | RESET_TASK_IF_NEEDED`）。若过程抛异常，先重查目标是否还在；不在了走目标缺失，仍在则发送提醒通知并更新为执行状态。
   - 启动成功后，如果自动点击已开启，则把目标包名和已校准点位交给 `AutoTapEngine.arm` 并更新为“等待自动点击”状态。
   - 点击成功、失败或超时都会回到主线程报告；成功显示“已自动点击已保存的位置。监听已停止，麦克风已释放。”，失败显示原因并发送提醒通知；两者最终都进入 `IDLE`，不恢复监听。等待点击期间不再录音。
4. 无 `SYSTEM_ALERT_WINDOW`：不调用 `startActivity`，不武装自动点击；直接发高优先级、可点击、自动取消的“已听到『当前唤醒词』”通知。PendingIntent 指向同一个目标 Intent，所以手动点击仍遵循系统对目标应用的正常权限。提醒已发出后本次监听也结束并释放麦克风。

因为 Activity 后台启动还受系统版本与厂商策略影响，提醒通知始终是明确的用户可见 fallback，不当成“必然成功”的静默替代。

### 4.4 自动点击的安全闸门与调度

- 开启自动点击前：必须已选可解析目标、有有效点位且点位匹配当前屏幕签名；设置入口还要求无障碍服务已启用并已连接。`ensureAutoTapReady()` 会在真正开始监听前重新检查这些条件。
- 记录等待后，`AutoTapEngine` 会先检查点位有效性、服务连接、屏幕签名、设备亮屏未锁；不满足立即通过回调报告失败，不发送手势。
- 到达 900 ms 稳定等待时再次检查；`dispatchGesture` 返回 false、系统 `onCancelled`、2 秒无回调或 8 秒没等到目标窗口，都各自对应明确的失败原因。
- 窗口判定只使用 `AccessibilityEvent.packageName`，不调用节点读取 API（配置里 `canRetrieveWindowContent=false`），不保存窗口历史。输入法包名会被过滤，避免键盘弹起时误判“目标已离开”。
- 停止监听或再次开始监听（generation 改变）时取消旧的待处理点击，旧回调不能改变新会话状态；一次唤醒之后不会再自动回到监听去接续下一次触发。
- 设备锁屏、熄屏、屏幕旋转/尺寸改变、切到其他 App、目标未打开，都会导致不点击或失败提示；没有“稍后自动重试”。

### 4.5 设置与隐私

- `AppPreferences`：名为 `wake_routine` 的 `SharedPreferences`，保存目标的 `packageName`、`label`、`componentName`、所选唤醒词的 id（`wake_word_id`），以及可选的自动点击开关、目标包名、坐标 `x/y`、校准时的屏幕 `width/height/rotation` 与是否有点位。缺少或未知的唤醒词 id 回退为 `doubao_doubao`；未知或无效自动点击配置被当作未配置。
- `saveAutoTapPoint` 只保存属于当前目标的合法点位，不会把开关自动打开；`saveAutoTapEnabled(true)` 在没有有效点位时拒绝写入。更换/清除目标会清除自动点击点位和开关；清除点位也会关闭开关。
- 不保存识别结果、音频、截图、页面文字、窗口历史或模型路径。`adb` 备份被 `android:allowBackup=false` 禁用。
- `TargetApps.loadInstalledLauncherApps` 通过 `ACTION_MAIN + CATEGORY_LAUNCHER` 查询并去重、排除自身包名；`<queries>` 只声明这个 Intent，不申请 `QUERY_ALL_PACKAGES`。
- Manifest 不声明 `INTERNET`。`usesCleartextTraffic=false`。
- 无障碍服务声明 `canRetrieveWindowContent=false`，只接收窗口状态变化事件并在内存中比较包名；它不会抓取屏幕内容。无障碍权限本身很敏感，只有用户为了自动点击主动在系统设置打开后才生效；不需要自动点击时可以在主界面保持关闭并撤回该权限。
- 模型/资源/许可文件都放在 APK `assets/kws` 与 `assets/licenses`；`androidResources.noCompress` 包含 `onnx` 和 `txt`，让模型可以直接被原生运行时映射，避免额外复制。

## 5. 通知

| Channel / ID | 重要性 | 内容 | 行为 |
| --- | --- | --- | --- |
| `wake_listening` / 2001 | `IMPORTANCE_LOW`，静音、不振动、无角标 | 启动中/监听中/执行中的持续状态，包括等待自动点击和点击完成消息 | 常驻 `ongoing`，点击回主界面；带“停止监听”动作 |
| `wake_alerts` / 2002 | `IMPORTANCE_HIGH` | 命中但需点击打开、目标不可用需返回应用，或自动点击未完成需检查的提醒 | 高优先级、自动取消、可点击；未开启自动点击且悬浮窗可用时不会发提醒 |

主界面的 PendingIntent 使用 `FLAG_UPDATE_CURRENT | FLAG_IMMUTABLE` 和固定请求码；停止动作通过 `PendingIntent.getService` 发送服务内部 `ACTION_STOP_LISTENING`。自动点击失败提醒使用同一 `wake_alerts` 通道，通知正文包含具体原因和“点此回到 WakeRoutine 检查”。

## 6. 代码与资源地图

| 路径（相对 `android/app/src/main/`） | 作用 |
| --- | --- |
| `java/com/wakeroutine/app/MainActivity.kt` | 单一界面、权限申请、目标/唤醒词/自动点击配置、选点入口、渲染状态、启动/停止 |
| `java/com/wakeroutine/app/WakeWordService.kt` | 前台服务、一次性音频循环与麦克风释放、KWS、目标启动、自动点击挂接、通知 |
| `java/com/wakeroutine/app/WakeRuntime.kt` | 状态枚举/快照、主线程监听总线 |
| `java/com/wakeroutine/app/WakeWords.kt` | 五个内置唤醒词、别名/资源映射、默认值 |
| `java/com/wakeroutine/app/AppPreferences.kt` | 目标、唤醒词 id 与自动点击配置持久化 |
| `java/com/wakeroutine/app/TargetApps.kt` | 查询 Launcher 应用、解析目标 Intent |
| `java/com/wakeroutine/app/SignalDialView.kt` | Canvas 自绘 48 刻度声纹仪表与动画 |
| `java/com/wakeroutine/app/AutoTap.kt` | 点位/屏幕签名模型、屏幕测量与边界限制 |
| `java/com/wakeroutine/app/AutoTapEngine.kt` | 一次性自动点击调度、窗口稳定判定、安全复核、手势与失败原因 |
| `java/com/wakeroutine/app/TapAccessibilityService.kt` | 无障碍服务：接收窗口状态事件并执行系统点击手势 |
| `java/com/wakeroutine/app/PointPickerOverlay.kt` | 悬浮胶囊、全屏准星选点、保存点位并返回主界面 |
| `res/layout/activity_main.xml` | 主界面布局（含自动点击卡） |
| `res/layout/item_app_choice.xml` | 应用选择器列表行 |
| `res/values/colors.xml`、`themes.xml`、`strings.xml` | 色板、Material 3 主题、Chip 样式与中文文案 |
| `res/color/chip_wake_*.xml` | 唤醒词 Chip 的背景、文字、描边状态选择器 |
| `res/xml/accessibility_service_config.xml` | 无障碍服务配置：仅窗口状态事件、禁止读取节点、允许手势 |
| `res/drawable/`、`res/mipmap-anydpi-v26/` | 饼图/按钮背景、图标、adaptive icon |
| `assets/kws/` | 模型文件、tokens、编码后关键词 |
| `assets/licenses/` | Sherpa-ONNX 许可和第三方声明 |
| `AndroidManifest.xml` | 单 Activity、非导出监听服务、无障碍服务、权限、`<queries>` |

单元测试位于 `android/app/src/test/java/com/wakeroutine/app/AutoTapTest.kt`，覆盖点位边界限制、屏幕签名匹配和 `AutoTapSettings` 的默认配置；需要真机验证的部分不算在 JVM 单测里。

构建采用 `compileSdk 35 / targetSdk 34 / minSdk 26`，applicationId 为 `com.wakeroutine.app`，debug 变体追加 `.debug` 后缀并使用 `-debug` versionName；`splits.abi` 生成三个 APK，universal 包含 arm64-v8a、armeabi-v7a、x86、x86_64。

## 7. 取舍与后续可做项

- 一次只加载一条唤醒词并只服务一个目标应用，以保持界面与状态机清晰；并发多关键词、任意文本唤醒词和快捷方式等未做。v0.2.0 的五个短语是固定内置选项，新增短语需要同时维护 `keywords_raw.txt`、生成的 asset、`WakeWordCatalog` 和布局中的 Chip。
- 自动点击是**一个校准坐标 + 一次系统手势**，不是 OCR、控件识别或脚本化流程。目标 App 改版、字号/布局变化、弹窗覆盖或换到其他分辨率/横竖屏都可能需要重新选点；它不会自动寻找按钮文字，也不会验证点到的到底是不是“通话”按钮。
- 自动点击依赖无障碍服务。它为任务提供了必要能力，但也是敏感权限；不读取页面内容、不上传数据、不重试，用户不用时应关闭开关并撤回无障碍权限。部分厂商系统可能要求先允许“受限设置”。
- 没有悬浮窗时提供通知 fallback 而不是反复强拉 Activity；这降低了静默失败，但体验需要用户多一次点击。
- 模型和 native 库体积较大，因此提供按 ABI 拆分的 APK；这是有意取舍，没有做模型裁剪或按需下载。
- Debug 构建、无发布签名、无 CI 签名密钥；正式发布前需替换签名与 versionCode，并在真机/各厂商系统做兼容性测试。
- v0.4.0 的一次性监听与麦克风释放实现已完成 JVM 编译、单测与 lint；开发者没有连接真机，不能替用户确认在具体机型上“打开其他应用后”系统录音指示是否立即消失、自动点击是否完成及目标 App 的交互行为。v0.3.1 的手势时长修订同样仍待真机复测。相关验证口径见 [`docs/verification.md`](verification.md)。
- 没有自行选择顶层开源许可证；第三方许可见 `assets/licenses/THIRD-PARTY-NOTICES.txt` 和模型官方许可链接。
