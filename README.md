# 小米14键盘 v1.0.1

> [!IMPORTANT]
> **专供小米 14 的高度客制化安卓输入法。** 我用的是小米 14（HyperOS 3 / Android 16，16GB+512GB，6.36 英寸）。键位、纠错力度和功能取舍都按我的手感调整，换屏幕或换人使用，效果可能不同。
>
> **项目中约 99% 的代码、改动、参数调优与文档均由 AI 生成或由 AI 操作完成，不喜欢的可以不用、不喜勿喷。** 这是我对本次定制工作的估计。上游代码、模型和词典的著作权归各自作者。
>
> 感谢 [Xime](https://github.com/ximeiorg/Xime) 的 Kingz Cheung 与贡献者、[Xime-Gboardlike](https://github.com/Murchey/Xime-Gboardlike)、[librime](https://github.com/rime/librime) 和 [HeliBoard 4.2](https://github.com/HeliBorg/HeliBoard/tree/v4.2)。本分支沿用 **GPL-3.0**，各组件保留原署名和许可证，包括 **Apache-2.0** 和 **BSD-3-Clause**。详见[开源协议与致谢](#开源协议与致谢)。

日常使用以雾凇全拼 26 键、英文 QWERTY 和九宫格数字键盘为主。遇到不会读的字，打开工具菜单点「手写找字」。输入英文时，按空格接受自动纠错，发现改错可以马上短按一次退格。

**详细打字记录默认关闭。** 开启后，普通输入框的输入原文、应用包名和触点可能写入本机。导出包也含个人数据。只想使用纠错和预测，可以一直关着记录器。

[完整变更日志](CHANGELOG.md) · [功能与改动](#功能与改动) · [编译和签名](#编译和签名) · [安装与升级](#安装与升级) · [记录与离线分析](#记录与离线分析) · [修改与验证](#修改与验证) · [常见问题与回退](#常见问题与回退)

## 版本说明

- **v1.0.1 · Gboard `?123` 排版**　手机常用符号页第 3 排补回 `：` 和 `；`，`！` 和 `？` 紧靠退格键左侧。第 4 排的半角逗号和句号分列空格两侧，空格加宽到 4.4 个标准键宽。四排总宽各为 10 个标准键宽。平板布局保持原样。
- **v1.1 · 开发分支预览**　正在试验个人小模型的离线训练流程和本地上下文纠错规则。两项功能尚未接入输入法界面，本次发布仅在[变更日志](CHANGELOG.md)中记录进展。

## 功能与改动

### 中文快打与个人习惯

- **纠错候选**。雾凇解码器联合考虑邻键误触、相邻字母错序、漏键和多键，保护未打完的音节与中英混输。把握较大时，首格用微对比度的圆角芯片提示纠错，省去额外的「纠错」字样。原首选保留在第二格，点它即可按原意上屏。
- **常错码和触点偏移**。根据确认、拒绝、回删后改正的结果学习常错码和个人落点偏移。常错码权重按 90 天半衰期衰减，首次拒绝后冷却 7 天，再次拒绝会移除记录。在「设置 → 输入与联想 → 按偏纠错 → 个人常错码记忆」可查看数量或清空。
- **防止快打乱序**。双指交替按下、反序抬起时，按落指先后结算。修复轻微移动就被当作空格横划、导致空格丢失的问题。个人习惯预测可辅助开场短语和下一词建议。
- **工具菜单**。未固定到工具栏的功能池中，「手写找字」排第 1，「单手模式」排第 2。独立九宫格数字键盘继续保留。

### 英文自动纠错

以苹果 iOS 级的英文快打体验为调校目标，针对小米 14 的触点和屏幕尺寸特调。底层使用 HeliBoard 4.2 原生词典引擎和美式英语词典，默认使用 `BALANCED` 平衡档。

| 使用场景 | 英文输入的处理方式 |
| --- | --- |
| 快打时按偏 | 用同一版键盘的真实按下坐标和键区计算建议，缺少触点时回退到键中心。处理词尾重复折叠、尾部邻键多按和单词内部漏字重排。 |
| 按空格或结束标点 | 校验输入框、光标和待替换范围后，将纠正词与分隔符一次原子替换。支持 `im → I'm`、`whats → what's`。有歧义的 `lets` 默认只提示。 |
| 误改或想保留拼写 | 编辑器回读确认后，5 秒内下一次短按退格可撤回。开启学习时记住拒绝，依次保护 30 天、365 天和长期。点原词只锁定当前词。 |
| 连续写句子 | 支持句首大写、双空格句号和最多 3 格下一词预测。输入框允许大写且「自动大写」「英文自动纠错」均开启时，独立的 `i` 可变为 `I`。 |
| 个性化 | 个人词、拒绝记录、常错词和二元词频由 Android Keystore 管理密钥，使用 AES-256-GCM 加密保存在本机。密钥或解密失败时暂停个人学习。 |

在「设置 → 输入与联想 → 按偏纠错 → 英文输入」可分别控制 **英文自动纠错、标点时自动纠错、自动大写、下一词预测、自动补全缩略撇号、学习英文输入习惯**，也可单独清空个人英文记忆。

**本版调优时的真库回放成绩**（作者提供的历史测量）

| 错拼题改对 | 错改 | 漏改 | 保护题误改 | 前缀查询 p50 |
| --- | --- | --- | --- | --- |
| 148/150 | 0 | 2 | 0/50 | 0.85 ms |

回放使用固定题集。p50 衡量前缀查词的中位耗时，实际从按键到上屏还受编辑器和设备负载影响。原始测量文件未随仓库发布。[英文回放说明](tools/english/README.md) 包含分片方法和早期模拟规则成绩，两组测试口径不同。

### 图片、外观和精简

- **微信与 ChatGPT** 支持从剪贴板点图直发。按需转码并临时授权图片 URI，再核对编辑器、输入会话和选区。弹窗抢焦点或输入框切换时会中止过期操作。移除了冗余的分享胶囊按钮。
- **24 个手机浏览器包名**支持一键自动粘贴图片，统计包含测试渠道。覆盖 Edge、Chrome、Firefox 的多个版本，以及 Brave、Opera、Opera Mini、Vivaldi、Kiwi、三星浏览器、UC、夸克、QQ 浏览器、系统浏览器、Via、DuckDuckGo 和 Ecosia。实际能否接收取决于网页编辑器与宿主。
- **界面**让 Emoji 浏览面板尽量与键盘等高，搜索时按可用空间调整。中文全角标点按字形视觉居中，保留独立的按键触摸区域。
- **精简**了默认安装包和设置入口。移除五笔 86/98、7 套双拼、T9 拼音、14/17/18 键异体布局、滑行输入、内置自动更新和极简功耗模式。升级时按清单迁移旧方案，失效的当前方案回退到雾凇全拼。源码中仍保留部分兼容代码、上游资源与测试资料。
- **稳定性**。按版本审查记录，`owner.15` 修复 6 项 P0 和 16 项 P1/P2，涉及方案迁移与数据保护、图片粘贴竞态、手写并发和面板留白。`owner.16` 审查处理 1 项 P0、11 项 P1 和关键 P2，涉及英文边界替换、撤销、异步会话与记录器接入。另修复了 Android ICU 正则兼容问题。正式版默认关闭图片提交诊断追踪，精简关于页。

## 编译和签名

以下命令使用 PowerShell。先把尖括号中的占位符换成自己的值。仓库外单独存放签名文件、备份和导出的记录。

### 准备环境

| 工具 | 本版配置 |
| --- | --- |
| JDK | 用 JDK 17 设置 `JAVA_HOME`，把 `bin` 加入 `PATH`。Java 和 Kotlin 目标版本为 17，[Gradle 守护进程](gradle/gradle-daemon-jvm.properties) 另要求 JDK 21，可提前安装或允许 Gradle 下载 |
| Android SDK | Platform Tools、SDK 平台 `platforms;android-37.2`、相应 Build Tools。`minSdk = 28`，`targetSdk = 35` |
| 原生工具链 | NDK `29.0.14206865`、CMake `3.22.1` 和 Ninja |
| 构建工具 | 项目自带 Gradle Wrapper 9.9.3，AGP 9.4.1，Kotlin 2.5.0，KSP 2.3.15 |
| 其他工具 | Git、ADB。离线分析推荐 Python 3.10 以上，只用标准库。插件测试另需 `xipm` |

```powershell
git clone --recurse-submodules "<仓库地址>" "<仓库目录>"
Set-Location "<仓库目录>"
git submodule update --init --recursive
$env:JAVA_HOME = "<JDK 17 目录>"
$env:Path = "$env:JAVA_HOME\bin;<Android SDK 目录>\platform-tools;$env:Path"
java -version
adb version
```

已有克隆可跳过第一行。通过 Android Studio 的 SDK Manager 安装上表组件，在根目录 `local.properties` 中设置 `sdk.dir=<Android SDK 绝对路径>`。Windows 的属性文件建议用正斜杠。首次构建需要下载 Gradle、依赖和原生组件。

```powershell
.\gradlew.bat assembleDebug --quiet
```

调试包用于开发，不能覆盖下面的个人签名包。需要跨设备剪贴板时，另按[构建工作流](.github/workflows/release-manual.yml)准备 Rust、NDK 环境并用 Bash 执行 `ABI=arm64-v8a bash scripts/build/build-p2p-android.sh`，再构建 APK。缺少这一步会缺少 P2P 原生库。

### 生成或沿用个人签名

**已装个人测试版并想保留数据，请直接沿用原密钥、别名和签名配置，跳过新建步骤。** 新装才需要生成自己的密钥。在仓库外创建一个仅自己可访问的目录，按提示设置密码并离线备份。

```powershell
keytool -genkeypair -v -storetype JKS -keystore "<仓库外目录>\keyboard.jks" -alias keyboard -keyalg RSA -keysize 3072 -validity 10000
```

在仓库外新建 `<签名配置文件路径>`，填写下面四个属性。`storeFile` 用绝对路径，密码使用创建时的值。

```properties
storeFile=<仓库外目录>/keyboard.jks
storePassword=<密钥库密码>
keyAlias=keyboard
keyPassword=<私钥密码>
```

上游跟踪的 `app/keystore.properties` 和 `app/xime-gboard.jks` 是公开社区测试签名，任何人都能使用。请勿用它们证明发布者身份或签署自己的正式版本。使用 `ownerBuild` 时构建脚本只接受指定的个人配置，缺失就报错。

### 打包小米 14 正式版

```powershell
.\gradlew.bat :app:assembleRelease -PownerBuild=18 -PownerVersionName=1.0.1 "-PownerSigning=<签名配置文件路径>" -PximeAbi=arm64-v8a
Get-ChildItem .\app\build\outputs\apk\release\*.apk
```

产物位于 `app/build/outputs/apk/release/XimeGboard-1.0.1-arm64-v8a.apk`。应用名为「小米14键盘」，包名为 `com.ximegboard.owner`，显示版本为 `1.0.1`，内部版本号按 `2026121500 + ownerBuild` 计算，从 v1.0 的 `2026121517` 递增到 `2026121518`。后续构建从 19 起继续递增。`ownerBuild` 只用于 release，不能同时传 `useDebugSigning`、`releaseDebuggable`、`versionCode` 或 `versionName`。版本和输出规则见 [app/build.gradle.kts](app/build.gradle.kts)。

## 安装与升级

先备份重要词库和设置。手机与电脑连接同一可信网络，在手机「开发者选项 → 无线调试」中打开配对码窗口。配对端口和连接端口可能不同。
在电脑运行以下命令。第一条按提示输入手机显示的配对码。已配对可跳过。连接地址用无线调试主页显示的 IP 和端口。

```powershell
adb pair "<手机IP:配对端口>"
adb connect "<手机IP:端口>"
adb devices
adb -s "<手机IP:端口>" install -r "<正式版 APK 路径>"
adb -s "<手机IP:端口>" shell ime list -s
adb disconnect "<手机IP:端口>"
```

首次安装后打开「小米14键盘」，按「启用输入法」「选择输入法」完成设置。到普通文本框试打全拼、英文和数字，确认可正常切换。完成后关闭无线调试。

**保留旧数据的覆盖升级**需要包名、签名与已安装版本一致，版本号递增。用 `install -r` 原位更新，保留应用数据，升级后核对词库、记忆和开关。上游默认包 `com.ximegboard` 与个人包可并存，数据彼此独立。

## 记录与离线分析

### 10 GB 全维度本地打字习惯记录器

代码位于 [com.kingzcheung.xime.analytics](app/src/main/java/com/kingzcheung/xime/analytics)，由 [ImeTypingAnalytics.kt](app/src/main/java/com/kingzcheung/xime/service/ImeTypingAnalytics.kt) 接入输入会话。记录器和个人纠错学习各有独立开关。

1. 打开「设置 → 输入与联想 → 按偏纠错 → 打字习惯记录与 AI 导出」，开启默认关闭的「详细打字习惯记录」。可先在普通文本框输入几句无隐私的测试文字，返回查看事件数、占用空间和日期。
2. 「容量上限」可选 **1 / 5 / 10 / 20 GB**，默认 10 GB，按 1024 进制计算。记录器后台按日写入，超限时优先清理旧日文件。可用空间 **低于 5 GB** 时暂停落盘。队列拥塞或空间不足时可能漏记事件。
3. 记录内容包括按键、指针和触点偏移、键盘布局与方向、按键间隔、退格、中文候选位置与采纳、英文纠错与撤回、上屏原文、应用包名和会话统计。数据写入应用私有目录。详细日志与导出文件均应按明文敏感数据保管。
4. 需要分析时选择「最近 7 天」「最近 30 天」或「全部记录」，点击「导出 AI 分析包 (.zip)」，通过系统文件选择器保存到本机。默认文件名为 `xime-typing.zip`，建议通过 USB 复制到电脑的仓库外目录。
5. 完成采集后关闭开关。点「清空记录」会永久删除本机详细日志，个人记忆与已经导出的文件仍会保留，需分别管理。

> [!WARNING]
> **对已识别的敏感框执行 100% 硬拦截**。密码、终端、标记为网址或邮箱的输入框、禁止个性化学习的会话以及隐私输入模式等命中条件时，事件在入队前被拒绝，连时间戳和坐标也不写入。识别依赖宿主提供的信息。普通聊天框中手动输入的密码、地址和验证码仍可能被记录，输入私密内容前请关闭记录。
>
> 导出器流式生成 ZIP，内含 `meta.json`、`schema_guide.md`、`summary_stats.json` 和 `events/events_YYYYMMDD.jsonl`。若已有触点偏移、中文纠错记忆或个人词频缓存，还会附带 `memories/` 快照。**日期范围只筛选事件，不会裁剪记忆快照。请勿上传原始 ZIP、事件文件或个人记忆。**

### 在电脑上生成报告

[离线分析脚本](tools/analytics/analyze_typing_export.py) 逐行读取，无需解压大文件，也不会自动调用 AI。以下命令任选一条，`--out` 或 `-o` 后面填写 Markdown **文件名**。

```powershell
Set-Location "<仓库目录>"
python -B tools/analytics/analyze_typing_export.py "<仓库外目录>\xime-typing.zip" --out "<仓库外目录>\report.md" --top 30 --progress-every 500000
python -B tools/analytics/analyze_typing_export.py "<解压目录>" -o "<仓库外目录>\report.md"
python -B tools/analytics/analyze_typing_export.py "<事件文件路径>.jsonl" -o "<仓库外目录>\report.md"
```

`--top` 控制常错拼音和撤回词榜单条数，默认 30，范围 1–200。`--progress-every` 指定每扫描多少行输出一次进度，默认 0 表示静默。详见[分析工具说明](tools/analytics/README.md)。

先看报告中的左右偏移、按键对间隔 p50/p95、中文首选率、英文各条规则的撤回率和退格率。报告可能暴露本机路径、应用名和常用词。手工提取汇总数字，去掉词例、包名、时间和路径后，再向 AI 提问。

> 示例提问（虚构数据）
> 这一轮有 2,000 次按键，中排平均向下偏移 0.07 个键高。英文词尾重复规则触发 80 次，撤回 16 次。请先判断样本是否充分，只建议调整一个阈值，并列出应复测的误改、漏改和撤回指标。

## 修改与验证

下表中的 Kotlin 相对路径都从 [app/src/main/java/com/kingzcheung/xime](app/src/main/java/com/kingzcheung/xime) 算起。一次只改一个参数，用同一题集和触点条件比较前后差异。

| 要调整的行为 | 修改位置和起点 |
| --- | --- |
| 全拼纠错范围 | [ice_decoder.h](app/src/main/jni/librime-correction/src/ice_decoder.h) 的 `Budget(n)` 根据码长给出 1、2、3 次编辑预算，`kMaxLookups`、`kMaxGram` 限制查询量。改动后重新编译原生库并复测短码误抢。 |
| 个人常错码提首 | `correction/PersonalCorrectionMemory.kt` 的 `lookupPrimary` 要求至少确认 2 次，有效分至少 2.0，且领先第二名至少 0.25。误抢过多可先提高领先差值。 |
| 英文纠错 | `correction/english/EnglishTuning.kt` 中的 `BALANCED` 定义强度、词尾重复、邻键与漏字阈值。例如只提高 `repeatMinRatio`，再比较撤回和漏改。缩合词、拼音保护规则在同目录 `EnglishRules.kt`。 |
| 菜单与布局 | `ui/keyboard/MenuBar.kt` 的 `orderedTools` 管理功能池顺序。`keyboard/KeyboardDimensions.kt` 定义基础尺寸，`ui/keyboard/KeyboardLayout.kt` 负责实际布局。改键区后检查触点映射和横竖屏。 |
| 标点与 Emoji | `ui/keyboard/OpticalKeycapOffset.kt` 的 `deadzonePx` 控制微小偏移，`ui/emoji/EmojiPanel.kt` 的 `emojiPanelBrowseHeightDp` 计算浏览高度。 |
| 图片粘贴 | `service/ImeTextCommit.kt` 的 `autoImagePasteBrowsers` 按包名匹配。新增后测试普通网页、选区变化和弹窗切换。 |
| 记录容量 | 优先在手机设置中切换。新增档位时修改 `analytics/TypingAnalyticsModels.kt` 的 `TypingAnalyticsLimit`，并同步 `settings/SettingsPreferences.kt` 中 `typingAnalyticsLimit` 的默认 GB 数。低空间保护由 `MIN_FREE_BYTES` 控制。 |

运行单元测试前先准备[插件工具](tools/xime-plugin/README.md)和测试夹具。`xipm` 可由 Rust 工具链在 `tools/xime-plugin` 中运行 `cargo build --release` 生成，执行以下命令前将其加入 `PATH`。

```powershell
Set-Location "<仓库目录>"
xipm build
Push-Location tools/xime-plugin
xipm build test-fixture --out ../../build/plugin-js
Pop-Location
.\gradlew.bat :app:testDebugUnitTest --tests "*correction.english*" --tests "*TypingAnalytics*" -PximeAbi=x86_64
```

公开版排除了由真实滑行轨迹生成的两份旧测试夹具。若要跑全量 `.\gradlew.bat test`，请先按 [FUTO 夹具说明](tools/futo-eval/README.md) 用合成样本生成 `golden.json`。上面的英文和记录器专项测试无需这些数据。

中文纠错可用 `python -B tools/correction/test_rank.py` 配合 C++17 编译器回放，见[中文纠错工具](tools/correction/README.md)。英文真库回放需要调试包，按[分片回放步骤](tools/english/README.md)操作。最后在手机上复测速打、切换输入框、撤销和图片粘贴，再决定是否保留改动。

## 常见问题与回退

**安装提示签名不匹配或版本降级怎么办？**
先检查旧包是否为 `com.ximegboard.owner`，再核对原密钥和版本号。不要为了绕过安装错误直接卸载。签名不同无法原位继承私有数据，更换签名前请先导出支持备份的内容。

**找不到雾凇方案或构建缺少原生文件怎么办？**
确认已初始化所有子模块，检查 SDK、NDK、CMake 版本和首次下载结果。手机端从键盘菜单重新部署方案。旧版已移除的内置方案由 `OwnerPruneMigration` 处理，手动导入的同名方案需单独核对。

**英文没有自动替换，或按退格无法撤回？**
检查英文开关、是否处在词末，以及输入框是否允许建议。编辑器拒绝回读、光标移动、超过 5 秒或长按退格都会影响撤回。个人学习异常时先检查系统密钥状态，确认可以放弃旧记忆后再使用「清空个人英文记忆」。

**报告为空或导出失败怎么办？**
确认独立记录开关已开启，当前输入框允许记录，日期范围内确有事件，手机和导出目标都有足够空间。分析目录时保留 `events_*.jsonl` 文件名。导出到云盘会把文件交给对应服务，建议选择本机存储。

**怎样回退？**
先切换到另一款可用输入法并备份。若旧代码兼容现有数据，可用原签名和更大的 `ownerBuild` 重编旧版，再覆盖安装。若必须卸载，请先确认能接受丢失应用私有数据和密钥。详细日志的 ZIP 用于分析，不能作为整机或应用恢复备份。

## 开源协议与致谢

- [Xime](https://github.com/ximeiorg/Xime) © Kingz Cheung 与贡献者，提供 Rime 接入、插件体系、架构和大量基础代码。感谢 [Murchey / Xime-Gboardlike](https://github.com/Murchey/Xime-Gboardlike) 的界面与功能改进。该个人定制分支及新增修改沿用 [GNU GPL v3.0](LICENSE)，与上游独立维护。[上游原版说明](https://github.com/Murchey/Xime-Gboardlike/blob/V1.3.3/README.zh-CN.md) 中的功能和安装渠道对应上游版本。
- [Rime 中州韵](https://rime.im/) 和 [librime](https://github.com/rime/librime) 提供中文输入引擎，librime 采用 BSD-3-Clause。感谢雾凇拼音、八股文语法模型及词库贡献者。
- [HeliBoard 4.2](https://github.com/HeliBorg/HeliBoard/tree/v4.2) 提供英文原生库、词典与部分适配代码，采用 [GPL-3.0-only](app/src/main/assets/english/licenses/GPL-3.0.txt)。来自 AOSP LatinIME 的相关代码另保留 [Apache-2.0](app/src/main/assets/english/licenses/Apache-2.0.txt)。感谢 OpenBoard、Helium314/aosp-dictionaries 和 Open American National Corpus。具体来源、修改、校验值及对应源码说明见 [NOTICE_english.txt](app/src/main/assets/english/NOTICE_english.txt)。
- 感谢 [Trime 同文输入法](https://github.com/osfans/trime) 的配置参考、[fcitx5-android](https://github.com/fcitx5-android/fcitx5-android) 的布局参考和 [ONNX Runtime](https://github.com/microsoft/onnxruntime) 的推理支持。其他第三方声明见 [NOTICE.txt](app/src/main/assets/NOTICE.txt)。
- Xime 名称、Logo 和其他品牌资产遵循[商标与品牌资产声明](TRADEMARKS.md)。本项目与小米、Apple 及各上游项目无官方隶属关系。
