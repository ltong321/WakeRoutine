════════════════════════════════════════════════════════════════════ WakeRoutine 安卓离线唤醒应用 开发流程、迁移重建步骤与实战经验总结 ════════════════════════════════════════════════════════════════════

编写日期：2026-12-25 适用项目：wake-routine（v0.1.0 调试原型） 用途：把项目转移到另一台电脑，重新构建、安装、测试，或继续开发。

【先看三句结论】

1. 如果你只是想继续安装：复制 dist 里现成的 arm64 APK 到手机即可，不需要重建。  
   现成 APK 是调试签名，能安装到 Android 8.0+ 手机；首选 arm64-v8a 版（47.5 MiB）。

2. 如果你要在新电脑改代码、重新出包：复制源码、模型、AAR、Gradle Wrapper 和文档；  
   不要复制 .tools、.probe、build 缓存和 local.properties。新电脑装好 Android Studio/Android SDK  
   后，用 android\gradlew.bat lintDebug assembleDebug 即可。详见第 3 节。

3. 当前状态必须说清楚：
   
   * 已构建 APK；编译、Lint（0 errors / 29 warnings）、签名、zipalign、权限清单检查通过。
   
   * 已完成桌面模型验证（官方测试音频 + 合成语音正负样本）；没有在真机上安装和测试。
   
   * GitHub 上传没有完成：项目还没有 .git、没有远端仓库、本机也没有 GitHub 登录；  
     当时本机到 github.com 的连接超时。第 10 节给出在新电脑上传的步骤。

════════════════════════════════════════════════════════════════════ 一、这个项目是什么 ════════════════════════════════════════════════════════════════════

1.1 功能范围

* 个人侧载自用，不是应用商店/商用发行版本。

* 用户主动在应用里点击“开始监听”；监听期间有常驻通知和“停止监听”按钮。

* 手机本地用离线关键词模型监听唤醒词“豆包豆包”。

* 唤醒后打开用户在应用里选择的一个已安装 App（例如豆包，或任何其他可启动 App）。

* 不做唤醒后的自由语音识别、对话、云端大模型、账号、联网动作。

* 不支持用户在 App 里任意输入新唤醒词；第一版唤醒词在构建时生成并随 APK 打包。

* 3 秒冷却，命中即重置关键词流，不会排队重复执行。

1.2 技术路线

* 语言/界面：Kotlin + 单 Activity + Android View 体系 + Material 3 主题。  
  没有使用 Jetpack Compose。

* 唤醒引擎：sherpa-onnx 2.0.4 Android AAR（JNI + Kotlin API）。

* 模型：sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20，chunk-16；  
  int8 encoder、fp32 decoder、int8 joiner。

* 采样：16 kHz、单声道、16-bit PCM，约 100 ms 一块送入关键词引擎。

* 后台运行：foreground service，类型 microphone；PARTIAL_WAKE_LOCK；通知可停止。

* 动作：startActivity(FLAG_ACTIVITY_NEW_TASK) 打开所选 App；  
  需要用户授予“显示在其他应用上层”（SYSTEM_ALERT_WINDOW）这个特殊权限。  
  授权缺失或启动调用抛异常时，发“已听到豆包豆包，点此打开 X”的高优先级通知兜底。

* 数据：仅用私有 SharedPreferences 保存目标 App 的 label、包名、入口 Activity 名。  
  不写录音文件、不上传；APK 不声明 INTERNET 权限。

* 版本：versionCode=1，versionName=0.1.0；debug 包名 com.wakeroutine.app.debug，  
  debug 版本名 0.1.0-debug。release 构建类型没有配置正式签名，当前只交付 debug 原型。

1.3 交付物位置（项目根目录下的相对路径）

* dist\WakeRoutine-v0.1.0-arm64-v8a-debug.apk  
  49,806,231 字节（47.5 MiB），首选安装包，仅含 arm64-v8a。

* dist\WakeRoutine-v0.1.0-armeabi-v7a-debug.apk  
  38,558,163 字节（36.8 MiB），仅 32 位 ARM 老手机使用。

* dist\WakeRoutine-v0.1.0-universal-debug.apk  
  160,679,205 字节（153.2 MiB），含 arm64-v8a、armeabi-v7a、x86、x86_64。

* dist\SHA256SUMS.txt：以上三个 APK 的 SHA-256；三个都已重新计算核对一致。

* README.md：安装/使用/权限/范围说明。

* docs\design-v0.2.md：最终设计决策。

* docs\verification.md：验证记录和未验证项。

* android\：可导入 Android Studio 的完整 Gradle 工程。

* keywords\keywords_raw.txt：可读的唤醒词源头。

* tools\：本次使用的下载、生成、验证、构建辅助脚本。

1.4 重要数字

* wrapper 的 Gradle：8.9；Android Gradle Plugin：8.7.3；Kotlin：2.0.21。

* 构建用 JDK：Eclipse Temurin 17.0.21.1+2。

* compileSdk：35；targetSdk：34；minSdk：26（Android 8.0）。

* Build-Tools：显式装了 35.0.0；AGP 构建时又自动补装了 34.0.0。

* AndroidX core-ktx 1.15.0、appcompat 1.7.0、Material 1.12.0。

* AAR 文件：android\app\libs\sherpa-onnx-2.0.4.aar，58,117,176 字节。

* 模型推理文件加 tokens/keywords 约 5.2 MiB。

* 成功构建记录：Lint 0 errors, 29 warnings；lint + build 的 Gradle 输出 56 秒（不含首次下载依赖）。

════════════════════════════════════════════════════════════════════ 二、迁移到另一台电脑：哪些文件要带走 ════════════════════════════════════════════════════════════════════

2.1 需要带走的源码/资料 整个 wake-routine 文件夹中，除下面“不要带走”的目录以外的内容都值得带走：

wake-routine\ README.md .gitignore 安卓App重建流程与经验总结.txt （本文件） android\ build.gradle settings.gradle gradle.properties gradlew gradlew.bat gradle\wrapper\gradle-wrapper.jar gradle\wrapper\gradle-wrapper.properties app\ build.gradle libs\sherpa-onnx-2.0.4.aar ← 必需，58MB src\main\AndroidManifest.xml src\main\java\com\wakeroutine\app\ ← 4 个核心 Kotlin 文件 src\main\res... ← 布局、图标、颜色、主题 src\main\assets\kws... ← 模型量化文件和生成的关键词 src\main\assets\licenses... ← Apache 许可证和模型来源通知 keywords\keywords_raw.txt docs\design-v0.1.md docs\design-v0.2.md docs\verification.md tools\ download_artifacts.py、extract_toolchain.py、generate_icon.py、 generate_keywords.py、install_android_sdk.py、run_gradle.py、verify_keyword.py dist\ ← 可选，约 237.5 MiB

关键点：AAR 和 assets\kws 已经包含在项目里，正常重建不需要从网上下载模型。 先检查这两个位置，别漏拷： android\app\libs\sherpa-onnx-2.0.4.aar android\app\src\main\assets\kws\encoder-epoch-13-avg-2-chunk-16-left-64.int8.onnx android\app\src\main\assets\kws\decoder-epoch-13-avg-2-chunk-16-left-64.onnx android\app\src\main\assets\kws\joiner-epoch-13-avg-2-chunk-16-left-64.int8.onnx android\app\src\main\assets\kws\tokens.txt android\app\src\main\assets\kws\keywords.txt

2.2 不要带走的（可由新电脑重新生成/下载）

* .tools\ 本次本机工具链约 2.7 GiB：JDK、Gradle、Android SDK、模型缓存、  
  Python 依赖、Gradle 缓存等。大多可重建，且带本机绝对路径/缓存，  
  没有必要复制。不要把它当源码。

* .probe\ 本次排查用的临时文档、测试日志等；不是项目必需。

* android.gradle\ Gradle 本机状态/缓存。

* android.kotlin\ Kotlin 增量编译本机缓存（已加入 .gitignore）。

* android\app\build\ 旧 APK 和中间产物。

* android\build\ 旧构建输出。

* android\local.properties 本机 Android SDK 绝对路径，换电脑必错。

* 其它 IDE 配置（.idea、*.iml）以及旧 build 产物。

可选，只有“想用新电脑重新编译的 APK 覆盖安装旧手机 App”才需要：

* .tools\android-home\debug.keystore （约 2 KB 的本次 debug 签名私钥）  
  原 APK 用这把 debug 私钥签名。新电脑默认会生成新的 debug keystore，签名不同，  
  不能直接覆盖安装旧 APK。最简单的办法是新电脑构建后先卸载旧 App 再装；或者把  
  这个 debug.keystore 安全地复制到新电脑的用户 Android 目录再构建（默认  
  C:\Users\你的用户名.android\debug.keystore；也可通过 ANDROID_USER_HOME 指定）。  
  不要把这个私钥提交到公开 GitHub。要正式发布，应使用专门的 release keystore 并妥善保管。

2.3 推荐复制方式（PowerShell） 在 wake-routine 的上一级目录执行，例如原机器： cd C:\Users\yy_t823\Desktop\deepseek_workspace robocopy .\wake-routine .\WakeRoutine-transfer /E /XD .tools .probe .gradle .kotlin build .idea /XF local.properties

这会把源码、资料、AAR、模型和 dist 复制到新的 WakeRoutine-transfer 目录， 排除工具链、缓存、build、IDE 配置和 local.properties。 如果不需要旧 APK，可在 /XD 后再加上 dist，以少复制约 237.5 MiB。 复制后把整个 WakeRoutine-transfer 传到另一台电脑即可；也可以先在旧电脑上打包成 zip 再传。 不要直接用“复制整个文件夹”后忘记删掉 .tools 和 local.properties。

2.4 原机器上尚未完成的事

* 原项目目录还没有执行 git init，没有 .git、没有 remote、没有提交记录。

* 没有把任何内容推送到 GitHub；旧电脑没有 GitHub 登录、也没有可用的 gh CLI/SSH key；  
  且原机器到 github.com 的连接曾超时。

* 原机器上曾为排查外网而查看 DNS，但没有实际修改系统 DNS，也没有继续做 GitHub 授权。

* 因此迁移时应把 wake-routine 当普通文件夹传走；不要假设新电脑 clone 一下就有。

════════════════════════════════════════════════════════════════════ 三、新电脑环境准备 ════════════════════════════════════════════════════════════════════

3.1 推荐：Android Studio（最省事）

1. 安装当前稳定版 Android Studio（Windows x64）。首次启动让它安装 Android SDK。

2. 在 SDK Manager 中确认已安装：
   
   * Android SDK Platform 35
   
   * Android SDK Build-Tools 35.0.0 和 34.0.0（34.0.0 可由 Gradle 自动补装，接受即可）
   
   * Android SDK Platform-Tools

3. Settings → Build, Execution, Deployment → Build Tools → Gradle → Gradle JDK 选择 17。  
   如果电脑没有 JDK 17，可用 Android Studio 自带 JBR（需 JDK 17 或兼容版本）；  
   本工程实际验证用的是 Temurin 17.0.21.1。若求稳，安装 Temurin 17 并指向它。

4. 选择 Open，打开 wake-routine\android 这个子目录（不是 wake-routine 根目录）。  
   第一次 Gradle Sync 会下载 Gradle 8.9 和依赖，需要网络，可能要几分钟。

5. 如提示缺少 SDK 或 Build-Tools，点击提示安装即可；如提示找不到 SDK，见 3.2。

6. Sync 成功后，用 Build → Make Project 或命令行按第 4 节构建。

3.2 local.properties 的处理（换电脑最容易踩的坑） 原 android\local.properties 只有一行，指向旧电脑： sdk.dir=C:/Users/yy_t823/Desktop/deepseek_workspace/wake-routine/.tools/android-sdk 换电脑后必须：

* 最简单：删除这个文件，让 Android Studio 自动生成；或者

* 用新电脑实际路径改写，例如（Windows 的 .properties 推荐用正斜杠）：  
  sdk.dir=C:/Users/YourName/AppData/Local/Android/Sdk  
  如果坚持用反斜杠，需要按 Java properties 的规则把每个反斜杠写成两个；用正斜杠更省事。

* 如果只走命令行，也可以设置环境变量 ANDROID_HOME/ANDROID_SDK_ROOT；  
  但 local.properties 存在时它会优先被 Gradle 读取，不要把旧值留着。

* 不要把更新后的 local.properties 提交到 Git；原 .gitignore 已忽略它。

3.3 纯命令行（不打开 Android Studio）可选步骤

* 安装 JDK 17，并在 Windows 系统环境变量或 Android Studio 的 Gradle JDK 设置里指向它  
  （例如 C:\Program Files\Eclipse Adoptium\jdk-17...）。

* 从 Android 官网安装 Android Command-line Tools；在 SDK Manager 中执行：  
  sdkmanager --licenses  
  sdkmanager "platform-tools" "platforms;android-35" "build-tools;35.0.0" "build-tools;34.0.0"

* 设置 ANDROID_HOME 指向 SDK 根目录；或在 android\local.properties 写入正确 sdk.dir。

* 本工程已经带 gradlew.bat 和 gradle-wrapper.jar，不需要另装全局 Gradle 8.9。

* 首次运行 gradlew 会从 services.gradle.org 下载 gradle-8.9-bin.zip。

3.4 本机辅助脚本千万不要照搬 tools\run_gradle.py 是给原工作区写的，里面的路径是： .tools\jdk\jdk-17.0.21.1+2 .tools\gradle\gradle-8.9\bin\gradle.bat .tools\android-sdk .tools\gradle-home .tools\android-home 它还会加 --no-daemon --console=plain --no-watch-fs。 新电脑若没有把 .tools 整包复制到同版本位置，这个脚本会失败。 同理，README 中当前构建命令 “python tools\run_gradle.py ...” 属于原机专用； 新电脑请优先用： .\gradlew.bat lintDebug assembleDebug --stacktrace 或者修改 run_gradle.py 里的路径/改用环境中的 JDK、Gradle、SDK。 tools\generate_keywords.py 和 verify_keyword.py 也假设模型在 .tools\model 下，详见第 5 节。

3.5 与原环境一致的版本（尽量别乱升） JDK：17（本次 17.0.21.1+2） Gradle：8.9（gradlew 的 distributionUrl 已固定为 gradle-8.9-bin.zip） Android Gradle Plugin：8.7.3 Kotlin：2.0.21 compileSdk：35；targetSdk：34；minSdk：26 sherpa-onnx AAR：2.0.4 注意：升级 AGP 往往要求升级 Gradle/Wrapper，不要只改 build.gradle 的一个版本号。 如果必须升级，按 AGP 官方兼容矩阵一起改，并重新验证权限、前台服务和构建。 本机 gradle.properties 还有 org.gradle.vfs.watch=false；这是原沙箱环境的排错设置， 保留不会影响功能，新电脑普通终端也可保留。 还需要网络：第一次同步依赖需要 Google Maven、Maven Central、Gradle 分发站。 公司网络若有代理，请在 Android Studio 或 Gradle 中单独配置，不要把个人代理写进源码。

════════════════════════════════════════════════════════════════════ 四、在新电脑重建 APK（已有源码的最短路径） ════════════════════════════════════════════════════════════════════

4.1 构建命令 确保已安装并接受 SDK 许可、JDK 17 已设为 Gradle JDK，在 PowerShell 中：

cd <新目录>\wake-routine\android .\gradlew.bat --version .\gradlew.bat lintDebug assembleDebug --stacktrace

第一次运行：

* 下载 Gradle 8.9；

* 下载 AndroidX、Material 等依赖；

* 可能自动安装 Build-Tools 34.0.0；

* 耗时比后续构建长。需要耐心等网络，不要连续重复启动。

成功标志： BUILD SUCCESSFUL app\build\reports\lint-results-debug.html 中 0 个错误（本次原机为 29 个 warnings）

4.2 构建产物 构建在 \android\app\build\outputs\apk\debug\ 生成： app-arm64-v8a-debug.apk 仅 arm64-v8a（首选） app-armeabi-v7a-debug.apk 仅 armeabi-v7a（32 位 ARM） app-universal-debug.apk 含全部 ABI（arm64-v8a、armeabi-v7a、x86、x86_64，大） 原 dist 里的文件名是后来复制时重命名的（WakeRoutine-v0.1.0-...），不是 Gradle 直接输出的名字。 如需更新 dist： copy app\build\outputs\apk\debug\app-arm64-v8a-debug.apk ..\dist\WakeRoutine-v0.1.0-arm64-v8a-debug.apk copy ...
然后重新计算 SHA-256 并更新 dist_SHA256SUMS.txt 及 README_docs 中的校验值
==========================================================

注意：新电脑重新签名的 APK 内容/HASH 会不同；文档里现有 SHA-256 只对应原机构建的 APK。

4.3 安装到手机

* 直接把原 dist 里已经构建好的 arm64 APK 传到手机并安装即可（不用重建）。  
  大多数现代安卓手机是 arm64；如果不确定，先用 arm64，提示不兼容再用 universal。

* 首次需要允许“安装未知应用”；这是 debug 签名原型，不是商店版本。

* 或者连接 USB 开 USB 调试后：  
  adb install -r .\dist\WakeRoutine-v0.1.0-arm64-v8a-debug.apk

* 新电脑重建的 debug APK 会由新电脑的 debug keystore 签名，和旧 apk 的签名一般不同：  
  覆盖安装可能报 INSTALL_FAILED_UPDATE_INCOMPATIBLE。此时先卸载旧 WakeRoutine（会清掉目标 App  
  偏好）再装新版；或者提前把原机的 debug.keystore 带到新电脑的默认位置（见 2.2）。

4.4 手机上的首次设置（这段直接照做）

1. 打开 WakeRoutine，点“选择应用”，选择“豆包”或任何要自动打开的 App。

2. 点“去授权”，在系统设置里允许 WakeRoutine“显示在其他应用上层”（有的系统叫“悬浮窗”/  
   “显示悬浮窗”）。应用自己不画悬浮内容；这一步是为了取得 Android 后台启动另一个 App 的例外。

3. 返回应用，点“开始监听”；允许麦克风；Android 13+ 也允许通知。

4. 建议先解锁并保持屏幕可亮，对手机说“豆包豆包”。正常会打开第 1 步选的 App。

5. 首页或常驻通知里可停止监听；监听状态必须可见。

6. 重启手机后需手动打开应用再开始；应用没有开机自启。

4.5 真机自测要重点看

* 说 10 次“豆包豆包”，观察命中/漏检；换不同距离、背景音乐、旁人说话重复。

* 故意说相近词/日常对话，统计误唤醒（空闲多久误触发一次）。

* 息屏、锁屏（PIN/图案）、解锁后再说；是否如预期打开。

* 目标 App 已在前台、后台、已杀进程时分别试；授权被撤销后再试（应发可点击通知）。

* 手机有电话/微信语音占用麦克风时试；停服务后确认录音标记消失、通知消失、功耗回归。

* 查看应用通知栏是否常驻；点“停止监听”；重启服务多次，看是否可反复正常启动。

* 如出问题：adb logcat -s WakeRoutine；或把手机型号、Android 版本、操作步骤、现象记下来。

4.6 只想要“有 APK 就行”的最短流程 复制 dist\WakeRoutine-v0.1.0-arm64-v8a-debug.apk 到手机安装 → 按 4.4 操作。 无需安装 Android Studio、无需网络。现有 APK 的 SHA-256 应在 dist\SHA256SUMS.txt 核对。

════════════════════════════════════════════════════════════════════ 五、从零恢复模型、AAR、关键词（一般重建不需要，维护/改词才需要） ════════════════════════════════════════════════════════════════════

除非源码里的 assets/kws、app/libs 丢了，或你要换唤醒词/换模型，否则直接按第 4 节。 下面记录的是这次实际用到的原始来源和生成办法。

5.1 下载两个固定版本的构件

* AAR（58,117,176 字节）：  
  https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar  
  放到 android\app\libs\sherpa-onnx-2.0.4.aar。

* 中英 3M 模型包（约 33MB 压缩包）：  
  https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20.tar.bz2  
  官方文档页：  
  https://k2-fsa.github.io/sherpa/onnx/kws/pretrained_models/index.html

* 校验和：本次没有在项目内保留官方发布包的校验记录，下载请只认官方 k2-fsa 发布链接；  
  原 dist APK 的 SHA-256 不是模型包的 SHA-256。

5.2 解压模型，取需要的文件 解压后目录是 sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20。 Windows 自带 tar 在这次环境无法解 bz2（报 “Can't initialize filter; unable to run program bzip2 -d”）， 可用 7-Zip 或 Python： python -c "import tarfile; tarfile.open(r'模型.tar.bz2').extractall(r'模型目录')" 只打包到 App 的推理文件是（文件名带 chunk-16）： encoder-epoch-13-avg-2-chunk-16-left-64.int8.onnx 4,599,656 字节 decoder-epoch-13-avg-2-chunk-16-left-64.onnx 759,829 字节 joiner-epoch-13-avg-2-chunk-16-left-64.int8.onnx 86,629 字节 tokens.txt 不要打包 fp32 encoder、chunk-8、test_wavs 等，会变大/无需要。 为与原 tools 脚本一致，把解压后的完整模型目录放到：

.tools\model\sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20\ generate_keywords.py 和 verify_keyword.py 都从这一个路径读文件。

5.3 生成“豆包豆包”的关键词文件 关键词源头 keywords\keywords_raw.txt 内容： 豆包豆包 :1.0 #0.25 @doubao_doubao 各行格式：原词 :权重 #触发阈值 @别名

* 别名 @doubao_doubao 是运行时返回给代码匹配的；你不用改代码来匹配展示文字。

* “豆包豆包”的模型音素行（已生成在 assets\kws\keywords.txt）：  
  d òu b āo d òu b āo :1.0 #0.25 @doubao_doubao

* 不要手改音素串；用官方 text2token 生成。

生成办法（新电脑普通 Python 环境）： cd py -m venv .venv ..venv\Scripts\python.exe -m pip install "sherpa-onnx==2.0.4" pypinyin sentencepiece ..venv\Scripts\python.exe tools\generate_keywords.py 脚本会按 phone+ppinyin 用 tokens.txt + en.phone 编码 keywords_raw.txt，并写回 android\app\src\main\assets\kws\keywords.txt。 原机曾在 DSH 的 Python 环境里遇到 pip 临时目录权限问题，所以改用了手动下载 PyPI wheels 到 .tools\pydeps；这是原机器的环境问题，不是项目必需步骤。普通电脑上标准 venv+pip 即可。 如果不用脚本，官方 CLI 等价命令（在模型目录里）： sherpa-onnx-cli text2token --tokens tokens.txt --tokens-type phone+ppinyin --lexicon en.phone keywords_raw.txt keywords.txt en.phone 只在生成时需要，不用打包进 APK。

5.4 桌面验证（在装到手机前隔离模型问题） $model = ".tools\model\sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20" ..venv\Scripts\python.exe tools\verify_keyword.py --audio "$model\test_wavs\zh_5.wav" --keywords-file "$model\test_wavs\keywords.txt" --output ".tools\verify_official.json" 本次结果：官方 zh_5.wav 命中“周望军”“落实”两条，桌面单线程总耗时约 0.74 秒。 再用相同量化模型跑合成正样本“豆包豆包”与负样本，结果：

* 正样本（Google Translate TTS → 16k 单声道 WAV，2.38 秒）：命中 1 次，返回 doubao_doubao，  
  在送入约 1.8 秒音频时命中。

* 负样本“今天天气不错，适合出门散步。”（5.36 秒）：0 命中。

* 合成测试音频从未放进 App；SAPI 本机合成曾因 0x80045040 失败，没有在项目中依赖它。

以上只是两个合成样本；不能据此给出真人/噪声场景准确率。

5.5 换词或调阈值的方法

* 改 keywords\keywords_raw.txt 的文本（目前是豆包豆包）和 :score #threshold。

* 重新运行 generate_keywords.py，重建安装。

* WakeWordService.kt 中默认 keywordsScore=1.0f、keywordsThreshold=0.25f、  
  numTrailingBlanks=1；关键词行上的 : / # 会覆盖相应配置。改阈值时同步检查脚本/验证参数。

* 运行时识别结果用别名判断；当前代码只看是否非空触发已选的 App，不检查是哪一条关键词。  
  如果将来加多唤醒词映射不同动作，必须按返回的别名精确映射并处理重复触发。

* 阈值越低越容易触发也越容易误唤醒；必须在目标手机上做正负样本试验，不要凭桌面结果定死。

════════════════════════════════════════════════════════════════════ 六、代码结构与运行时逻辑（改需求前先看） ════════════════════════════════════════════════════════════════════

android\app\src\main\java\com\wakeroutine\app\

* MainActivity.kt  
  单 Activity；状态卡、目标 App 选择（queryIntentActivities + queries 声明；排除自身，  
  可按 label 找“豆包”并优先排序）、权限引导、首页开始/停止按钮、最近事件显示。

* WakeWordService.kt  
  应用核心，约 500 行：通知渠道、前台服务、模型初始化、AudioRecord 采集、KWS 解码、  
  命中冷却、startActivity、兜底通知、错误处理、资源释放。

* WakeRuntime.kt  
  进程内的 Phase 状态机 IDLE/STARTING/LISTENING/EXECUTING/ERROR 和监听器。  
  状态不持久化：进程被杀不会自动“看起来还在监听”。

* AppPreferences.kt  
  保存/读取目标 App；targetIntent 先取 getLaunchIntentForPackage，再显式 Component，  
  并 resolveActivity 验证，避免目标被卸载后使用坏入口。

android\app\src\main\AndroidManifest.xml

* RECORD_AUDIO、FOREGROUND_SERVICE、FOREGROUND_SERVICE_MICROPHONE、POST_NOTIFICATIONS、  
  SYSTEM_ALERT_WINDOW、WAKE_LOCK。

* 声明 MAIN/LAUNCHER intent，用于 Android 11+ 看到可启动应用。

* WakeWordService：exported=false、stopWithTask=false、foregroundServiceType=microphone。

* application：allowBackup=false、usesCleartextTraffic=false。

android\app\build.gradle

* compileSdk 35、minSdk 26、targetSdk 34。

* debug：applicationIdSuffix .debug、versionNameSuffix -debug。

* splits.abi：include arm64-v8a、armeabi-v7a；universalApk true（universal 仍含所有 ABI）。

* androidResources.noCompress += ['onnx','txt']，供原生 AssetManager 直接读取模型。

* AAR 通过 files('libs/sherpa-onnx-2.0.4.aar') 本地依赖。

* release 没配置 signingConfig；不要把未签名的 release 当可安装包。

运行时主路径： 用户选择目标 App → 检查 SYSTEM_ALERT_WINDOW 与运行时麦克风/通知权限 → ContextCompat.startForegroundService(WakeWordService) → onStartCommand 立即 startForeground（type=microphone；API30+ 三分支，旧版用两参） → 工作线程 KeywordSpotter(application.assets, config) config.modelType 不设置，自动从 encoder 元数据识别 keyWordsFile = "kws/keywords.txt"，score=1.0、threshold=0.25、trailingBlanks=1、单线程 kws.createStream() 不传关键词文本（空字符串会使用 keywordsFile） → AudioRecord(MIC, 16k, mono, PCM16)；100 ms ShortArray → FloatArray → kws.acceptWaveform；isReady 时循环 decode；getResult.keyword 非空： reset(stream)；3 秒内不重复；发 EXECUTING 状态；在主线程调用 startActivity → 授权正常：拉起所选 App，通知继续显示“正在监听豆包豆包” → 授权丢失/异常：NotificationManager 发高优先级可点通知“已听到豆包豆包 → 点此打开 X” → 停止：onDestroy 置 stopRequested、AudioRecord.stop() 唤起阻塞的 read、释放 stream/spotter/AudioRecord、释放 WakeLock、stopForeground、发布 IDLE。

实现细节提示：

* 关键词引擎调用从之前的 Python 验证路径保持一致，Android 里 modelType 留空自动识别。

* 传入 createStream 的非空文本不是“替换关键词文件”，而是“追加”到文件关键词；别重复传，  
  当前实现只用 createStream() 的空参路径（JNI strlen==0 -> CreateStream()）。

* 启动器选择：getLaunchIntentForPackage 为空时用显式 Component；resolveActivity 为空则报错。

* 权限拒绝时 UI 会显示原因/引导；用户拒绝后再次点开始可能弹系统权限或设置对话框。

* 所有 UI 文案目前是中文硬编码在 layout/代码里；多语言前要抽到 strings.xml。

权限/隐私声明（已验证的 APK 权限）： RECORD_AUDIO、FOREGROUND_SERVICE、FOREGROUND_SERVICE_MICROPHONE、POST_NOTIFICATIONS、 SYSTEM_ALERT_WINDOW、WAKE_LOCK；以及 AndroidX 自动附加的内部 DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION。 没有 INTERNET、没有存储/位置/联系人权限；语音只进内存推理，不写文件、不上传。 如果你未来加入联网动作或埋点，隐私声明必须同步修改，不能再声称无网络权限。

════════════════════════════════════════════════════════════════════ 七、本次验证记录（避免把“能编译”误当“能工作”） ════════════════════════════════════════════════════════════════════

已做：

1. Gradle 构建：lintDebug + assembleDebug 成功。Lint 0 errors, 29 warnings；  
   最终构建耗时 56 秒（不含首次依赖下载）。  
   warnings 包括硬编码中文文案(HardcodedText)、targetSdk旧(OldTargetApi 34)、依赖有新版  
   (GradleDependency)、无超时 WakeLock(WakelockTimeout)、DataExtractionRules、Overdraw 等。  
   原型可编译不等于这些 warning 已经处理。

2. APK 三个分片均通过 apksigner verify（v2 签名，debug 证书）和 zipalign -c 4。

3. aapt 核对包名/版本/SDK/ABI/权限；WakeWordService exported=false、type=microphone；  
   模型与许可证资源在 APK 内未压缩存储。

4. 模型桌面推理验证（见第 5.4 节）。

5. 原有 dist 的三个 APK 的 SHA-256 与 SHA256SUMS 已验证：  
   arm64-v8a: 463280826756e69fe835fe566b983f5607db5a7c1aa09d3f707d22f82e24f46a  
   armeabi-v7a: c7dd8e48762ad5b79f3785d8daa6d2208f9fdd3dd50f278e457e40299b0ed3d8  
   universal: 23801b226507fabfd588768fbe67d6450b8022119554113358b285e735744fae

没做（新电脑/手机必须补）：

* 没在真机或模拟器上安装、点 UI、说话、看通知和 Activity 是否真的出现。

* 未验证 Android 上 JNI 加载模型、AudioRecord 录音、前台服务/通知显示、麦克风被占用等运行时行为。

* 未验证真人语音对“豆包豆包”的命中率/误唤醒率/延迟；只验证了两条合成样本。

* 未验证 Android 各版本/厂商 ROM 的息屏、锁定、后台启动、省电杀进程和重启行为。

* 未验证长时监听功耗、发热、内存和稳定性。

* 未做正式签名、混淆、商店政策审查、长按/无障碍/多语言适配。

因此 README 中“APK 构建与静态检查通过；尚未真机验证”是准确状态。

════════════════════════════════════════════════════════════════════ 八、排错清单：这次实际踩过/验证过的坑 ════════════════════════════════════════════════════════════════════

8.1 模型与关键词

* “开放词表”≠用户可随便输入中文：仍需 text2token。先用官方 test_wavs 验证模型/解码器，  
  再生成自定义词，最后做正负样本；不要一上来直接怪 Android 界面。

* 关键词行是音素（部分拼音）如 “d òu b āo d òu b āo :1.0 #0.25 @doubao_doubao”，手改容易错。

* 别名 @doubao_doubao 是结果字符串，展示中文需另存 label。

* 空字符串传入 createStream() 使用 keywordsFile；非空字符串会追加。传了文件内容还可能重复。

* modelType 在 Python 验证里是默认/自动识别；Android 也别硬写错。自动识别验证过能工作。

* 量化文件要成套：encoder int8 + decoder fp32 + joiner int8 + tokens；chunk-16 与 chunk-8 别混。

* 模型要“未压缩” assets（noCompress onnx,txt）和正确 AssetManager 路径。

* 测试中有合成正样本和官方测试等；精度不能从桌面 CPU 耗时外推手机延迟。

8.2 权限、前台服务、后台启动（最影响实际可用性）

* 从 Android 10 起后台 Activity 启动受限。本项目是个人侧载，靠用户授予  
  SYSTEM_ALERT_WINDOW（显示在其他应用上层/悬浮窗）获得后台 startActivity 例外  
  （Android 官方 Activity security 文档列出该例外）。App 本身不画悬浮窗。  
  这不是适合直接上架/商用的设计，上架要重新评估政策；不要公开分发这种绕过方案误导用户。

* 只声明权限不够；用户必须实际授权。没授权时开始按钮会跳到系统设置。授权后返回再点开始。

* Android 14+ 前台服务必须声明类型并申请对应权限：FOREGROUND_SERVICE_MICROPHONE、  
  manifest foregroundServiceType="microphone"，startForeground 传类型。

* FOREGROUND_SERVICE_TYPE_MICROPHONE 常量要 API 30+ 才可用（Lint InlinedApi）；  
  我们用 SDK_INT >= R 三参分支，旧版用两参。之前用 >= Q 会报 warning，已改为 >= R。

* 麦克风前台服务只能从可见的 Activity 用户操作开始，不能在后台悄悄创建；  
  不能在 BOOT_COMPLETED（Android 15，target API 34+）里启动麦克风 FGS。  
  所以应用故意没有开机监听，START_NOT_STICKY，重启/进程死亡后要手动开始。

* 监听时必须常驻可见通知（用户可停止）。不是偷偷录音；通知权限在 Android 13+ 要请求。

* 锁屏的安全 PIN/图案无法绕过；锁屏下目标 App 可能显示不出来，要先解锁。

* 部分厂商的省电/自启动策略会杀服务；应用不申请忽略电池优化、不保活。

* 漏检/误触发与音频路由、噪声、阈值都有关，不能只调低阈值；先在真机收集数据。

* 应用需要 WAKE_LOCK 来息屏持续监听；Lint 提醒 acquire 无 timeout（WakelockTimeout），  
  目前依赖 onDestroy/finally 释放。正式版可改为有超时并续期，或用更安全方案。

* Activity 初始化和服务状态用进程内状态机；不要持久化“正在监听”让进程重启后假装还在跑。

* 处理麦克风被占用/读取负值/权限回收/模型加载失败/目标 App 卸载，不能让服务卡在假监听。

* 停止顺序：stopRequested → AudioRecord.stop() 解除阻塞 read → join/Interrupt →  
  release stream → release spotter → release AudioRecord → release WakeLock → stopForeground。  
  AudioRecord.stop() 从其它线程调用可解除阻塞的 read；捕获停止后的负值错误别上报误报。

8.3 Android 构建与 Lint

* MissingPermission：AudioRecord.Builder 构建前用 ContextCompat.checkSelfPermission 明确检查，  
  并在小函数上 @SuppressLint("MissingPermission")（注释说明已有检查）。不能只靠上层逻辑。

* windowLightNavigationBar 是 API 27 属性，放 values-v27/themes.xml；若放 values 会 NewApi。

* FOREGROUND_SERVICE_TYPE_MICROPHONE API30 的 InlinedApi warning 用 >= R 解决，别乱 suppress。

* AAPT/Lint 还提示旧 targetSdk、依赖版本、硬编码文案等；原型阶段接受，正式前逐项处理。

* 调试签名每台机器默认不同；覆盖安装旧 APK 会因签名不一致失败。  
  debug 包名后缀 .debug 与原 release 包名不同，也不能互相覆盖；两种 variant 要分清。

* assembleRelease 当前无正式 signingConfig，产物未签名不可安装；发布前必须生成并保护 release keystore。

* AGP 会自动装 Build-Tools 34.0.0（即使你装了 35）；首次构建时等它自行安装或预装。

* 原生库未经 strip 的 warning 不致命；AAR 提供预构建 .so。

* 项目体积：.tools 约 2.7 GiB，dist 约 237.5 MiB，AAR 55.4 MiB，模型+资源约 5.2 MiB。  
  带全 ABI 的 universal 160MB。GitHub 单文件 100MB 限制：别把 universal 直接 git add。  
  用 GitHub Releases 放 APK，或仅放源码（推荐源码 + Releases 二进制）。

* 新电脑不要再使用原机 hardcode 的 run_gradle.py / local.properties；用 gradlew 和本机 SDK。

* 若在受控/沙箱环境 Gradle 报 “Couldn't open current thread, error = 5”（文件监视线程）：  
  设 org.gradle.vfs.watch=false 并加 --no-watch-fs。我们已把该属性写入 gradle.properties。  
  这不是普通电脑的必需项。另若 Kotlin daemon 启动失败，可加 --no-daemon 或 in-process 策略再试。

* Gradle 提示 “C:\Users\xxx.android is not writable” 的 metrics warning 在本次沙箱里出现但不阻塞；  
  正常电脑一般无此问题；设置 ANDROID_USER_HOME 到可写目录可避免污染。

* 本次 DSH Python 的 pip 临时目录权限有问题，所以手动下载 wheels 到 .tools\pydeps；  
  不要把这个当作新电脑必须步骤。普通 PC 的 venv+pip 更简单。

* Windows 自带 tar 在本机无法解 bz2；用 7-Zip 或 Python tarfile。SAPI 合成失败用网络 TTS 做  
  临时桌面验证音频，不放进产品；这些仅是测试工具链，不是 App 依赖。

* 不要把密码、token、keystore、.tools 或 local.properties 提交 Git。

8.4 UI / 用户体验

* 首次默认不监听，按钮明确开始/停止；运行中不要允许改目标 App，先停止再选。

* “去授权”目标和权限状态要同步更新（Activity onResume/onStart 重新读取 prefs/overlay）。

* 选择 App 用 queryIntentActivities(MAIN+LAUNCHER)，要声明 ，去重、排除自己；  
  选择持久化；卸载目标后要提示重新选择而不是崩溃。

* 错误状态要显示原因，并给“重新开始”；持续监听的通知必须带停止按钮。

* 系统可能不回报 startActivity 是否真的把目标窗口带到最前；“无异常”不等于肉眼验证成功。

════════════════════════════════════════════════════════════════════ 九、安卓小项目开发流程：可复用的经验 ════════════════════════════════════════════════════════════════════

1. 先限定一条纵向路径：输入→核心能力→一个动作→结果反馈→可停止/恢复。  
   本项目只做“手动开始监听→唤醒→打开已选 App”。语音识别后的菜单、多动作、云设备  
   都先不做；范围小才容易先跑通、验证。

2. 开源选型不要只看 star/README 的 license：
   
   * sherpa-onnx 引擎与模型都为 Apache-2.0（模型许可维护者在 issue #3802 确认覆盖整个目录）。
   
   * openWakeWord 代码 Apache-2.0，但预训练模型 CC BY-NC-SA 4.0 且官方只英语，不适合本主线。
   
   * Porcupine 需 AccessKey/厂商条款；Vosk 跑 ASR/受限语法更重。

  查代码许可、模型许可、训练数据许可、维护活跃度，并保留 NOTICE/LICENSE。

3. 把核心风险从 UI 中隔离：先桌面跑模型、验证官方样本、再合成/真人口音、再做 Android。  
   这样能区分“模型/词不对”和“Android 权限/服务不对”。

4. 用同一份量化文件验证。Android 只加载 assets；Python 验证也用完全相同的 encoder/decoder/joiner。

5. 先真机，再过度开发界面：即使 UI 很漂亮，无真机数据不能判断是否能用。  
   本次最大未完成项就是真机验证；新电脑/新手机的首要任务不是继续堆功能，而是测这一闭环。

6. 权限是设计的一部分：一发现需要特殊权限，就在 UI 明确解释原因、何时去设置、失败兜底。  
   先列出每项能力的平台限制，再决定产品范围。

7. 做幂等与资源生命周期：命中后 reset、冷却、单飞行、异常统一清理；服务停止要可复现。

8. 用 Lint/静态检查/APK 自带工具形成验收闭环：
   
   * gradlew lintDebug assembleDebug；
   
   * apksigner verify、zipalign -c 4、aapt dump badging/permissions/xmltree；
   
   * 计算 SHA-256；
   
   * 记录结果和未做项，不把“编过了”说成“测过了”。

9. 版本和来源固定，保留可迁移的 wrapper、脚本说明和 artifacts 校验；别让构建依赖  
   某个人的全局 JDK/SDK 路径。

10. 先定签名策略：debug 用于快捷原型；如果要多次安装/多人协作/发布，尽早生成 release keystore  
    并 securely backup；否则换电脑/重装后无法覆盖安装，用户数据也会清掉。

11. 隐私从架构上做：本项目不声明 INTERNET、不保存音频、仅存目标 App，再次用 aapt 核对，  
    而不是只在 README 宣称。将来若加网络，要同时改权限、隐私承诺和测试。

12. 交付最小可复现文档：README（用户怎么用/怎么装）+ 设计决策 + 验证记录 + 本迁移总结。  
    尤其记录“没有测的”，新人才能知道风险在哪里。

════════════════════════════════════════════════════════════════════ 十、GitHub 上传：本次未完成，新电脑建议这样做 ════════════════════════════════════════════════════════════════════

现状：wake-routine 还没有 .git 目录，因此没有提交、远端或 CI；原机没有 gh 登录/GitHub token/SSH 密钥，且到 github.com 连接超时。以下不是已执行结果，而是后续操作建议。

10.1 先确定仓库可见性

* 默认建议先建 Private 仓库，等真机验证完、再加 LICENSE/清理后再决定是否 Public。

* 这是个人侧载原型：README 已说明不是官方豆包应用，没有冒用商标，勿用于上架或商用。

* 为仓库添加自己的 LICENSE（如 MIT/Apache-2.0；按自己意愿选），并保留第三方 Apache-2.0/NOTICE。

10.2 准备提交内容

* 不用 git add .tools、.probe、android/.gradle、android/.kotlin、android/app/build、android/build、  
  android/local.properties、.idea；原 .gitignore 已覆盖这些内容。

* dist 三个 APK 总计 237.5 MiB，其中 universal 153 MiB 超过 GitHub 单文件 100MB 限制；  
  不要直接提交 universal。建议把 dist/ 加入 .gitignore，把三个 APK 与 SHA256SUMS.txt 作为  
  GitHub Release 附件发布（Release 单文件上限 2GB）。如果只提交源码，仓库更小。  
  AAR 55.4MiB、模型资源 5.2MiB 可以提交（在 100MB 以下），前提是许可证允许并保留 NOTICE。

* 不要提交 debug.keystore、release keystore、账号 token、.local 路径。

10.3 新电脑首次上传命令（示例） cd <新目录>\wake-routine git init -b main git add . git status ← 检查没有 .tools、build、local.properties、keystore、Huge APK git commit -m "Initial WakeRoutine Android offline wake-word prototype"
先在 GitHub 网页创建一个空仓库（建议 Private），例如 WakeRoutine
==============================================

git remote add origin https://github.com/<你的GitHub用户名>/WakeRoutine.git git branch -M main git push -u origin main 也可用 GitHub CLI（先安装并 gh auth login）： gh repo create WakeRoutine --private --source . --remote origin --push 说明：原机的 git config 还没有 user.name/user.email；新机 git commit 前先设置自己的身份。 授权请走 GitHub 官方网站在线登录/OAuth；不要把 token 发到聊天、写进脚本或提交到仓库。 如果公司网络限制 GitHub，先解决网络/代理，不要盲目重复 push。

10.4 发布 APK（源码入库后可选） gh release create v0.1.0 dist\WakeRoutine-v0.1.0-arm64-v8a-debug.apk ^ dist\WakeRoutine-v0.1.0-armeabi-v7a-debug.apk dist\SHA256SUMS.txt ^

--title "WakeRoutine v0.1.0 (debug prototype)" ^

--notes "Personal sideload prototype. Not tested on a physical device." universal APK 可加在同一 Release 作为备用附件，注意它 153 MiB，不是 git 仓库内容。 发布说明中要保留“debug 签名、未真机验证、需悬浮窗授权和自担风险”等字眼。

════════════════════════════════════════════════════════════════════ 十一、新电脑/新手机验收清单 ════════════════════════════════════════════════════════════════════

迁移前： [ ] 复制源码、docs、tools、AAR、assets/kws、gradle wrapper；可选 dist。 [ ] 确认没有带 .tools、.probe、build 缓存、local.properties、debug.keystore 到公开仓库。 [ ] 若需用新构建覆盖旧 APK，决定是否带旧 debug.keystore，否则先卸载旧 App。

新电脑构建： [ ] JDK17 + Android SDK platform 35 + build-tools 35.0.0/34.0.0 + platform-tools 就绪。 [ ] local.properties 指向新 SDK 或删除，让 Android Studio 重建。 [ ] cd android；.\gradlew.bat lintDebug assembleDebug --stacktrace 成功。 [ ] lint 0 errors；如出现异常，保留完整 Gradle 日志。 [ ] 新 APK 经 apksigner verify / zipalign 检查（可选，但建议）。 [ ] 需要改唤醒词时：改 keywords_raw.txt → 装 Python 依赖 → generate_keywords.py → 重建。

手机实测（尚未完成，最高优先级）： [ ] 安装 arm64 APK；打开应用，选择目标 App。 [ ] 授权“显示在其他应用上层”；开始；授予麦克风+通知。 [ ] 屏幕亮、解锁状态说“豆包豆包”10 次；确认目标 App 打开。 [ ] 息屏（无 PIN/有 PIN）各试；加背景音乐/距离变化；记录漏检/误触发次数。 [ ] 撤掉 overlay 授权，确认出现“已听到...”可点通知。 [ ] 停止监听、杀 App、重启手机后确认不自动监听，并可重新手动开始。 [ ] 记录手机型号、Android 版本、厂商、观察结果；如失败抓 logcat -s WakeRoutine。 [ ] 测长时电量；再决定阈值、保活、目标 App 选择等迭代。

发布前（如果要做产品）： [ ] 处理 Lint warnings，抽取 strings.xml，更新 targetSdk 并按新行为回归。 [ ] 复核 SYSTEM_ALERT_WINDOW 的商店合规风险；建议改用合规的交互/设备所有者方案。 [ ] 配置 release 签名与 keystore 备份；改掉 debug applicationIdSuffix；确认包可覆盖升级。 [ ] 添加自己的 LICENSE，保留 sherpa-onnx 和模型 Apache-2.0 NOTICE。 [ ] 真机/多机型/长时间测试报告；不要以本次桌面合成测试替代。

════════════════════════════════════════════════════════════════════ 附录：命令与文件速查 ════════════════════════════════════════════════════════════════════

常用：
新电脑，源码级最快重建
===========

cd wake-routine\android .\gradlew.bat --version .\gradlew.bat lintDebug assembleDebug --stacktrace
Android Studio 产物位置
===================

android\app\build\outputs\apk\debug\app-arm64-v8a-debug.apk android\app\build\outputs\apk\debug\app-armeabi-v7a-debug.apk android\app\build\outputs\apk\debug\app-universal-debug.apk
现有 APK 校验（Windows，用 SDK 的 apksigner/zipalign 或直接看 dist\SHA256SUMS.txt）
======================================================================

certutil -hashfile dist\WakeRoutine-v0.1.0-arm64-v8a-debug.apk SHA256
重新生成关键词（先在项目 .tools\model 下放好解压的模型）
===================================

py -m venv .venv ..venv\Scripts\python.exe -m pip install "sherpa-onnx==2.0.4" pypinyin sentencepiece ..venv\Scripts\python.exe tools\generate_keywords.py
真机日志（若可连 adb）
=============

adb logcat -s WakeRoutine

文档： README.md 用户安装与使用 docs\design-v0.2.md 最终设计决策和平台限制 docs\verification.md 已做与未做验证清单 docs\design-v0.1.md 早期开源调研（部分范围已被 v0.2 取代） keywords\keywords_raw.txt 唤醒词生成源 dist\SHA256SUMS.txt 原机 APK 校验和

原始参考链接： https://github.com/k2-fsa/sherpa-onnx https://k2-fsa.github.io/sherpa/onnx/kws/index.html https://k2-fsa.github.io/sherpa/onnx/kws/pretrained_models/index.html https://github.com/k2-fsa/sherpa-onnx/tree/master/android/SherpaOnnxKws https://github.com/k2-fsa/sherpa-onnx/issues/3802 （模型许可确认） https://developer.android.com/guide/components/activities/secure-bal#exceptions https://developer.android.com/develop/background-work/services/fgs/service-types

════════════════════════════════════════════════════════════════════ 结尾提醒 ════════════════════════════════════════════════════════════════════

这份总结描述的是当前实际状态：源码可重建，APK 已出包，桌面模型冒烟通过， 但没有真机验证，也没有上传 GitHub。迁移后先复现构建和安装，再按第 11 节实测； 在这次测试通过前，不应对外宣称“可用的安卓唤醒应用”。

—— 完 ——
