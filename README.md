# WakeRoutine

一个离线、只在本机运行的 Android 唤醒词原型：从内置短语中选一句，说出口令，打开你事先选好的应用。在 v0.4.0 中，还可以先校准一个屏幕位置，让它在打开目标后自动点一下（例如豆包里的通话入口）；每次唤醒都是单次的，执行命令时会立即停止监听并释放麦克风。

> v0.4.0 行为变化：每次唤醒都是**单次**的。命中后在启动目标（或发送通知回退）前停止并释放 `AudioRecord`、结束音频线程；本次会话不会自动恢复监听，再次使用请手动点“开始监听”。若开启自动点击，等待这一次待执行手势期间不会录音。v0.3.1 的手势时长兼容性修复继续保留：一次点击使用设备的 `ViewConfiguration.getTapTimeout()`（通常约 100 ms）。

> 这是独立的个人原型，**不是**豆包或字节跳动的官方应用，也不包含聊天、账号或云服务。识别在本机完成，应用没有 `INTERNET` 权限，不保存录音，不保存截图。

内置 5 个可选唤醒词：**豆包豆包**（默认）、**小爱同学**、**小艺小艺**、**小度小度**、**小布小布**。它们只是本模型使用的短语文本，不代表与这些品牌有合作或官方关联，识别效果也不能等同于对应品牌的官方设备。

## 选择哪个 APK

三个文件都发布在 [GitHub Releases v0.4.0](https://github.com/ltong321/WakeRoutine/releases/tag/v0.4.0)，是同一份代码的 debug 构建，区别只在包含哪些 CPU 架构的原生库。多数近年手机选 **arm64-v8a** 即可。

| 文件 | 适用设备 | 大小（字节） |
| --- | --- | ---: |
| [`WakeRoutine-v0.4.0-arm64-v8a-debug.apk`](https://github.com/ltong321/WakeRoutine/releases/download/v0.4.0/WakeRoutine-v0.4.0-arm64-v8a-debug.apk) | 64 位 ARM 手机，首选 | 48,916,183 |
| [`WakeRoutine-v0.4.0-armeabi-v7a-debug.apk`](https://github.com/ltong321/WakeRoutine/releases/download/v0.4.0/WakeRoutine-v0.4.0-armeabi-v7a-debug.apk) | 仅支持 32 位 ARM 的旧手机 | 37,668,115 |
| [`WakeRoutine-v0.4.0-universal-debug.apk`](https://github.com/ltong321/WakeRoutine/releases/download/v0.4.0/WakeRoutine-v0.4.0-universal-debug.apk) | 同时含 ARM 与 x86 四种 ABI，备用 | 159,789,157 |

校验值在 [`SHA256SUMS.txt`](https://github.com/ltong321/WakeRoutine/releases/download/v0.4.0/SHA256SUMS.txt)。可在 PowerShell 中用 `Get-FileHash <apk> -Algorithm SHA256` 对照。三个 APK 使用同一个 Android Debug 证书签名（包名为 `com.wakeroutine.app.debug`），只适合侧载试用，不是可上架的正式签名包。

## 手机使用

系统要求：Android 8.0（API 26）或更新；本项目按 `targetSdk 34`、`compileSdk 35` 构建。

1. 把 APK 传到手机并安装。系统可能要求允许“安装未知应用”或暂时关闭 Play Protect 的安装拦截。
2. 在 **01 唤醒词** 卡片里点选一个短语。默认是「豆包豆包」，也可以切到「小爱同学」「小艺小艺」「小度小度」或「小布小布」；本版本只识别当前选中的这一句。监听中不能更换唤醒词，要先停止监听。
3. 在 **02 唤醒之后** 点目标应用卡片，选择唤醒后要打开的 App；列表会优先显示名为“豆包”的应用，也可以在列表中选择其他可启动应用。监听中同样不能更换目标。
4. 按页面提示开启权限：
   - **麦克风**：必需，用于本机监听唤醒词。
   - **通知**：必需，用于展示常驻监听状态、停止按钮和唤醒失败时的提醒。Android 13 及以上还要在系统弹窗中允许通知，并保持系统的 WakeRoutine 通知总开关开启。
   - **显示在其他应用上层**：未开启自动点击时是可选的。开启后，命中唤醒词时可直接在后台启动目标 App；不开也能开始监听，但每次命中只会发一条高优先级通知，点通知后打开目标 App。开启自动点击后，它也是显示选点准星和把目标带到前台的必要条件。
   - **无障碍服务**：只在自动点击开启时需要。进入系统“无障碍”设置，打开 **WakeRoutine 自动点击**；如果开关是灰色，请回到应用信息右上角选择“允许受限设置”。它只监听窗口切换并执行已校准的一次点击，**不读取屏幕文字或页面内容**。
5. **可选：自动点击**（默认关闭）。先在第 4 步打开悬浮窗和无障碍服务，回到 WakeRoutine 的 **AUTO TAP / 自动点击** 卡片：
   1. 点 **选择点击位置**。WakeRoutine 会启动目标 App，并在屏幕上方显示一个可拖动的“选点”小胶囊。
   2. 在目标 App 里进入目标界面（例如豆包的会话页），点胶囊上的 **选点**。会出现全屏半透明准星。
   3. 拖动准星，对到要自动点击的按钮上，确认面板中的坐标，再点 **记住这里**。回到 WakeRoutine 后，打开自动点击开关。
   4. 点 **清除位置** 会同时关闭自动点击并删除坐标。更换或清除目标也会清掉旧位置。
   - 一次只保存一个屏幕坐标，并记录当时的屏幕宽高与方向。换手机、改分辨率/横竖屏、分屏、目标 App 改版或弹窗位置变化后，请重新选点。
6. 点击 **开始监听**。加载模型时状态为“正在启动”，就绪后变为“正在监听”，通知栏会有常驻通知。对着手机说当前选中的唤醒词（例如 **「豆包豆包」**）。
7. 命中且在可启动条件下，WakeRoutine 会打开之前选好的目标应用（没有悬浮窗权限时改为发送可点击提醒），并**立即停止监听、结束音频线程并释放麦克风**。本次会话随之结束，界面回到待机并提示“监听已停止，麦克风已释放。再次使用请点「开始监听」。”。它不会在几秒后自动恢复，也不会继续录音。
   - 如果自动点击已开启，并且本次是通过悬浮窗权限成功打开目标，应用会等待目标窗口出现；界面稳定约 0.9 秒后，在保存的位置发送一次点击。等待点击期间音频线程和录音已经结束，前台服务只为这一次待执行手势短暂保活。单次手势时长取自设备的 `ViewConfiguration.getTapTimeout()`（通常约 100 毫秒），总等待上限约 8 秒；成功、失败或超时都会显示在界面/通知中，不会把“已发起”当作“已点击”。一次唤醒只尝试一次，**不重试**。
   - 目标未被打开、切到了别的 App、已锁屏/熄屏、屏幕尺寸或方向变了、无障碍服务断开或系统拒绝手势，都会明确报“自动点击未完成”的原因并发高优先级通知；本次监听同样已结束，**不会继续监听**。它不会识别屏幕上的“通话”文字，也不会自动滚动或找按钮。
8. 随时可在界面点 **停止监听**，也可点常驻通知上的“停止监听”。**监听中不能更换唤醒词、目标或自动点击位置**，请先停止再选。进程退出后不会自动恢复监听，也没有开机自启。

建议先在**解锁、亮屏**且其他应用在前台时测试。锁屏、息屏、各厂商省电/后台限制、麦克风占用，以及目标 App 自身的行为均可能影响结果。开发者尚未在真机上验证；目前有用户报告 v0.3.0 出现“系统取消了点击手势。”，v0.3.1 已按上述时长修改、v0.4.0 继续沿用，但在该手机上的效果尚待复测（详见 [验证记录](docs/verification.md)）。

### 如果命中了却没有直接打开

- 先检查“显示在其他应用上层”是否已开启。未开启自动点击时，请打开通知栏里“已听到唤醒词”的提醒，点通知打开目标。
- 开启了自动点击却没有自动点：检查无障碍服务是否已在系统设置中开启并连接（可回应用重开关一次）；确认目标 App、屏幕尺寸/方向与选点时一致；查看通知里“自动点击未完成”的具体原因。自动点击只按一次，目标界面加载慢或按钮位置变了时不会重试。
- 如果提示“系统取消了点击手势”：请确认目标窗口出现后没有触摸屏幕，并检查是否同时开启了其他基于无障碍手势的自动点击工具。系统没有在回调里说明取消原因；若更新到 v0.4.0 后仍出现，请反馈手机型号、Android 版本和提示时间。
- 目标 App 升级后若入口名或按钮位置变化，回 WakeRoutine 重新选择目标或重新选点。
- 部分系统禁止后台启动 Activity 或限制前台麦克风服务；请检查系统的电池/后台管理，并确认 WakeRoutine 的通知和麦克风权限没有被收回。
- 如果安装时提示签名冲突，先卸载旧版再装；不同 debug 签名或应用版本间不可直接覆盖升级。

## 隐私与权限

应用声明的普通权限只有：

| 权限 | 用途 |
| --- | --- |
| `RECORD_AUDIO` | 开始监听后读取麦克风 PCM 进行关键词检测；唤醒命中或用户停止时立即释放 |
| `POST_NOTIFICATIONS` | 显示常驻监听通知与提醒 |
| `FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_MICROPHONE` | 监听时展示前台服务；开启自动点击后，等待一次手势的短暂时段也保持前台服务 |
| `WAKE_LOCK` | 尽量保持 CPU 运行，降低息屏时被挂起的可能 |
| `SYSTEM_ALERT_WINDOW` | 可选的悬浮窗：后台启动目标；自动点击时显示选点准星并保证目标能在前台出现 |

此外，`TapAccessibilityService` 受签名级 `BIND_ACCESSIBILITY_SERVICE` 保护并可由用户在系统设置中启用。它配置为 `canRetrieveWindowContent=false`，只按包名处理窗口状态变化事件来确认目标在前台，然后调用系统手势 API 点击一次已保存的坐标；**不读取页面文字或控件树，不保存截图、窗口历史或点击结果之外的屏幕数据**。无障碍权限敏感，不需要自动点击时请保持关闭并在系统设置中停用该服务。

APK **没有** `INTERNET` 权限，也没有 `QUERY_ALL_PACKAGES`；只查询带 Launcher 入口的应用。音频只在内存中处理，不写文件、不上传；`SharedPreferences` 只保存所选目标的包名/显示名/组件名、所选唤醒词 id、自动点击开关、屏幕坐标 `x/y` 和校准时的屏幕 `width/height/rotation`。没有有效点位时不能开启自动点击；更换/清除目标会清除自动点击配置。应用设置 `allowBackup=false`。许可声明随包放在 `assets/licenses/`。

## 从源码重建

需要：

- JDK 17（本项目用 Corretto 17.0.21.1 验证）
- Android SDK；`compileSdk 35`、`build-tools 35.0.0`（`aapt2` 等构建工具）
- 首次下载 Gradle 8.9 需要网络；工程依赖和 sherpa-onnx AAR 已随仓库提供

在 Windows PowerShell 中：

```powershell
cd android
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug
```

首次运行 wrapper 会按 `gradle/wrapper/gradle-wrapper.properties` 下载并校验 Gradle 8.9。`ANDROID_HOME` 指向 Android SDK；也可以在 `android/local.properties` 写 `sdk.dir=...`（该文件不随仓库提交）。构建产物在 `android/app/build/outputs/apk/debug/`，分别为 `app-arm64-v8a-debug.apk`、`app-armeabi-v7a-debug.apk`、`app-universal-debug.apk`。本机 SDK 和 JDK 放在被忽略的 `.tools/` 中，重建时不依赖它。

主要技术版本：Gradle 8.9、Android Gradle Plugin 8.7.3、Kotlin 2.0.21、Material 1.12.0、AppCompat 1.7.0、Sherpa-ONNX Android 2.0.4。工程保留 JUnit 4.13.2 的 `AutoTapTest`（4 个纯 JVM 测试）。

### 关键词与模型

- 原始短语在 [`keywords/keywords_raw.txt`](keywords/keywords_raw.txt)：每行一个短语、权重/阈值和唯一别名，当前共 5 行。
- `tools/generate_keywords.py` 会为每个别名生成独立资源：`doubao_doubao` → [`assets/kws/keywords.txt`](android/app/src/main/assets/kws/keywords.txt)，其余 → `assets/kws/keywords_<alias>.txt`（例如 `keywords_xiaoai_tongxue.txt`）。Android 端一次只把选中的那个文件交给模型，见 [`WakeWords.kt`](android/app/src/main/java/com/wakeroutine/app/WakeWords.kt)。
- 模型为 `sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20` 的 int8 encoder / joiner 与 fp32 decoder；模型文件、tokens、许可文本都随工程提供。
- 更换唤醒词时，需要完整的官方模型目录（其中 `en.phone` 只在生成关键词时需要，不打包进 APK）：

```powershell
python -m pip install -r tools/requirements.txt
python tools/generate_keywords.py --model-dir <官方模型目录>
cd android; .\gradlew.bat assembleDebug
```

`tools/generate_keywords.py` 默认从 `.tools/model/sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20` 读取模型，仅在本地开发时有该缓存。模型下载地址和许可链接见 [`app.md`](app.md)。如果要修改内置词条，请同步维护 `WakeWords.kt` 的选项和 `activity_main.xml` 里对应的 Chip；当前版本只在界面提供这 5 个固定选项，不提供任意文本输入。

### 复验交付物

```powershell
# 需要 JDK 17 在 PATH 上；默认使用 build-tools 35.0.0 和 .\dist
powershell -NoProfile -ExecutionPolicy Bypass -File .\tools\verify-artifacts.ps1 -AndroidSdk "$env:ANDROID_HOME"
```

该脚本校验三个 APK 的 SHA-256、包信息、权限（拒绝意外出现 INTERNET）、zip 对齐和 v2 签名，不检查手机运行时行为。自动点击相关 manifest/无障碍配置的复验输出另见 [`docs/evidence/apk-autotap-manifest.txt`](docs/evidence/apk-autotap-manifest.txt)；4 个单测结果见 [`docs/evidence/autotap-unit-tests.xml`](docs/evidence/autotap-unit-tests.xml)。

还可以用桌面模型检查脚本对 16 kHz、16-bit 单声道 WAV 跑一次模型（参数与 Android 端一致）：

```powershell
python tools/verify_keyword.py `
  --audio <16k-mono.wav> `
  --keywords-file android\app\src\main\assets\kws\keywords.txt
```

把 `--keywords-file` 换成其他 `keywords_*.txt` 可以检查对应选项是否能被模型加载。官方中文样本的实测结果与限制见 [验证记录](docs/verification.md)。该桌面检查不能代替真机、词条正样本或识别准确率评估。

## 目录

- [`android/`](android/)：完整可构建的 Android 工程（Kotlin + XML Views + Material 3）。
- [GitHub Releases v0.4.0](https://github.com/ltong321/WakeRoutine/releases/tag/v0.4.0)：三个已签名 debug APK 与 `SHA256SUMS.txt`。
- [`docs/design-v0.4.md`](docs/design-v0.4.md)：当前版本的界面、一次性唤醒与麦克风释放、自动点击状态机、调度与权限设计。
- [`docs/design-v0.3.md`](docs/design-v0.3.md)：v0.3.0 / v0.3.1 自动点击的初始设计（历史文档）。
- [`docs/design-v0.2.md`](docs/design-v0.2.md)：v0.2.0 五选一唤醒词的视觉与架构设计。
- [`docs/verification.md`](docs/verification.md)：v0.4.0 验证结果、lint 告警和未验证事项。
- [`docs/evidence/`](docs/evidence/)：构建/lint 日志、单测 XML、APK/无障碍 manifest/关键词资源检查输出、桌面模型检查结果。
- [`keywords/`](keywords/)：原始关键词。
- [`tools/`](tools/)：关键词编码、桌面模型验证、交付 APK 校验脚本及 Python 版本清单。
- [`app.md`](app.md)：原始任务说明（保留，未改写）。

`android/local.properties`、`.tools/`、`android/.gradle/` 和 `android/**/build/` 是本地缓存/构建产物，已被 `.gitignore` 忽略。`dist/` 的 v0.4.0 APK 是发布附件，按仓库既有约定被 `.gitignore` 忽略而不提交进 Git。仓库不替使用者选择顶层开源许可证；Sherpa-ONNX 与其模型的第三方许可文本见 `android/app/src/main/assets/licenses/`。
