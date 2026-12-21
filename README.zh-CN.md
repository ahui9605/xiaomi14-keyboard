<p align="center">
  <img src="docs/branding/app-icon.png" alt="XimeGboard Logo" width="128">
</p>

<h1 align="center">XimeGboard — 五笔/拼音输入法</h1>

<p align="center">
  <a href="README.md">English</a> · <a href="README.zh-TW.md">繁體中文</a>
</p>

<p align="center">
  <sub>基于 <a href="https://github.com/ximeiorg/Xime">Xime</a>（Kingz Cheung 与贡献者）的个人分支 — 不是上游项目。</sub>
</p>

[<img src="https://f-droid.org/badge/get-it-on.png"
    alt="Get it on F-Droid"
    height="80">](https://f-droid.org/packages/com.kingzcheung.xime)

<sub>此 F-Droid 徽章指向**上游** Xime 包。本分支未在 F-Droid 发布，安装包请从 [GitHub Releases](https://github.com/Murchey/Xime-Gboardlike/releases) 或 [Gitee Releases](https://gitee.com/Murchey/Xime-Gboardlike/releases) 下载。</sub>

[Xime 输入法 (Windows 版)](https://github.com/ximeiorg/XimeYao) | [Xime 输入法 (Linux 版)](https://github.com/ximeiorg/XimeChe) | [联想词预测模型](https://github.com/ximeiorg/predictive-text) | [手写输入法模型](https://github.com/ximeiorg/ochwpro)

一款基于 <a href="https://rime.im/">Rime</a> 引擎构建的 Android 五笔/拼音输入法，专注于简洁高效的中文输入体验。

## UI 风格不一定适合所有人

> **这是本分支最重要的一条说明，请先读它再决定要不要用。**

本分支对界面做了较大幅度的改造：候选栏更宽、候选之间有竖分隔线、键帽圆角更大、主题配色向 Gboard 靠拢、工具栏与菜单都重排过。**这些改动是审美选择，不是普适改进**——它们可以让一部分人觉得更清爽，也同样会让另一部分人觉得占地方、不习惯、不如上游顺手。

举几个具体的例子，说明"同一种设计有人喜欢有人不喜欢"：

- **候选栏的竖分隔线**：有人觉得它让每个候选边界清楚、点选不容易错；也有人觉得它纯占横向空间，候选字多的时候可用候选反而变少。
- **更宽的候选格**：有人喜欢宽松不挤手；也有人一屏能看到的候选数变少了。
- **Gboard 风格配色**：有人觉得克制耐看；也有人更喜欢上游原本的观感。

这些都没有对错。**如果你觉得哪里不对劲，最直接的做法是换成适合你的版本**：

| 你的诉求 | 建议 |
|---|---|
| 想要简洁、接近原版的行为 | 直接用上游 [ximeiorg/Xime](https://github.com/ximeiorg/Xime) |
| 想用本分支但不喜欢某处配色/键帽 | 设置 → 主题与定制 → 个性化调色，自己调；或换主题 |
| 有代码能力，想彻底按自己喜好改 | fork 本仓库自行修改（已公开社区 keystore，见下文「为什么公开打包密钥」） |

**我们不认为本分支的 UI 比上游更好，只认为它是另一种选择。** 上游才是项目的源头，它的设计经过更长时间打磨；本分支只是把 Gboard / fcitx5-android 的一些习惯搬了过来，供口味相投的人使用。

---

## 关于本分支

> **这是个人分支：[Xime-Gboardlike](https://github.com/Murchey/Xime-Gboardlike)，基于 Kingz Cheung 与贡献者维护的原项目 [Xime](https://github.com/ximeiorg/Xime)。本分支不是上游项目，也不代表原作者。**

**设计理念。** 本分支围绕 **Gboard** 与 **fcitx5-android** 的使用习惯做改造：候选栏更安静、更宽松；采用 Gboard 风格主题色；字体与个性化入口更直接；剪贴板保留策略更实用；同时保持对个人安装友好的构建方式。目标是和社区一起打造一款现代化、可定制、支持插件的优秀输入法，而不是取代上游的设计。

**本分支的修改（在上游基础上）：**

- 候选排序更聪明：内置一个「搭配模型」，会看着前文把更搭的词往前提——打了「就」，「绪」自动提前拼成「就绪」。装上即用，无需任何配置。
- 同音字选得更准：拼音/双拼总在一堆同码字里挑花眼？实测「第 1 个就是对的」从约 6 成提到 9 成，按数字翻候选的次数明显变少；五笔这类编码唯一的输入不受影响。
- 模型你说了算：模型就是个本地文件，可导入/导出/删除/停用，不联网、不上传，数据放哪由你掌控；联想模型还可以用你自己积累的输入训练专属版本。技术细节见 [语法模型（gram）](#语法模型gram)。
- 字体选择：系统默认 / 内置字体 / 已导入字体，一次选择全局生效。
- 精选现代主题：微信、QQ、Telegram、X、GitHub、ChatGPT、Gboard 灰、Gboard 黑、Claude；每套都适配浅色/深色，并支持浅色与深色分别选择；另有支持 JSON 导入导出的个性化调色面板。
- Gboard 风格候选栏：更宽的候选格、竖向分隔线、更多候选下箭头；编码注释默认关闭。
- 剪贴板自动清理支持 1 小时到 90 天，保留条数支持手动输入，并兼容旧版按天设置；过期条目按定时器主动删除。
- 输入方案页提供「部署方案 / 重新编译」智能按钮，可一键清除已编译缓存释放存储空间。
- 提供公共打包密钥与 `scripts/build-apk.bat`，便于生成按 ABI 分开的已签名个人安装包。
- 重新设计应用图标：原创 SVG 标识（蓝色圆角底、白色键盘、青色 X 键），借鉴 Gboard 清爽圆润的风格但不照搬其图形。源文件见 [docs/branding/app-icon.svg](docs/branding/app-icon.svg)，可用 `python scripts/generate-icons.py` 重新生成 Android 资源。

**近期更新（V1.1.3，距 V1.1.2 共 14 个提交）：**

- **万象拼音可用性修复**：三个叠加的缺陷一并解决——方案引用的语法模型文件不存在导致加载卡死/无响应；方案自带的 `custom/` 补丁没被初始化，导致简拼等规则失效、长编码不出候选；`gram` 导入上限从 128MB 放宽到 2GB（万象 LTS 的模型有 418MB）。实测全拼 `nihaoshijie` 每步都有候选、编码气泡正常分段，选词后不残留；九键同样正常。
- **键盘真正铺满屏幕宽度**：竖屏时部分 ROM 会报出非 0 的左右 inset，此前照单全收导致键盘两侧各留一条边。现在只在横屏避让（横屏的挖孔/刘海/三键导航确实需要让开）。
- **符号面板符号半角化**：全角 `＠` → `@`（半角才能触发微信等聊天工具的 @ 提醒）、全角 `＿` → `_`（全角下划线在代码、邮箱里不可用）。
- **导入方案更可靠**：部署前自动清理 YAML 文件头部的 UTF-8 BOM（记事本另存常带，会让 librime 解析整份配置失败），并校验每个启用方案是否真的编译出产物——以前「部署成功」可能是假的，方案实际不可用。
- **键盘高度与宽度支持横竖屏分别设置**：此前是单一存储键，竖屏调窄后横屏会跟着变窄。
- **主题预览与实机对齐**：`?123` 与回车键在预览里也使用实机的 24dp 大圆角；「强调第一个候选」开关现在会即时反映到预览。
- **Gboard 主题更还原**：Gboard 灰/黑不再强调第一个候选词，候选文字改为纯黑（浅色底）/纯白（深色底），不再是灰色。
- **新增自定义配色项**：回车键背景、回车键图标色（可「跟随强调色」）、强调候选开关。
- **跟进上游功能**：语音识别长文本可滚动查看（不再截断 4 行）、新增 `cycle_schema` 方案轮换动作、补齐 OpenCC 简繁转换数据。
- **长按气泡补齐消失动画**：松手时气泡会缩回并淡出（此前是瞬间消失），与 Gboard 的观感一致。
- **插件**：备份扩展点超时从 180s 放宽到 300s，且超时不再把插件标记为停用（慢网络上传不再被误判成死循环）。

**尊重原作者的代码与劳动。** Rime 引擎接入、插件体系、整体架构、文档以及绝大部分代码，均来自 **Kingz Cheung 与 Xime 贡献者**。本分支只在其成果之上做增量修改，并沿用 **GPLv3** 许可证；原项目的全部荣誉归原作者及贡献者所有。上游才是项目的源头：如果你希望使用原始行为、官方发布或官方支持，请使用 [ximeiorg/Xime](https://github.com/ximeiorg/Xime)。

**为什么公开打包密钥？** 单一构建产物不可能完全符合所有人的审美、习惯和设备环境。公开社区 keystore（密码同样放在 `app/keystore.properties`），是为了让任何人都能 fork 本项目、按自己的喜好修改，并直接打出可安装、签名一致的 APK，而不必等待维护者。该密钥**仅用于个人侧载构建**，不要用于应用商店发布，也不要用来冒充上游项目；正式对外发布请替换为你自己的密钥。

**如果不适合你？** 本仓库只是对 Gboard / fcitx5-android 风格个性化的一次尝试。如果你的习惯与本分支不同，**推荐直接使用原仓库项目**。

---

> 本地输入法内置雾凇拼音的所有方案，本人以小鹤双拼为主，全拼为辅，因此资源注重全拼和双拼。如果你是五笔用户，建议使用上游项目，或者导入基于 RIME 打造的更好的五笔方案使用。

## 界面截图

以下截图取自本构建在真机（Android 13）上通过 ADB 实拍：

<table align="center">
  <tr>
    <td><img src="docs/screenshots/keyboard-light.png" width="180"><br><p align="center">键盘（亮色）</p></td>
    <td><img src="docs/screenshots/keyboard-dark.png" width="180"><br><p align="center">键盘（暗色）</p></td>
    <td><img src="docs/screenshots/settings-main.png" width="180"><br><p align="center">设置主页</p></td>
    <td><img src="docs/screenshots/theme-settings.png" width="180"><br><p align="center">主题与定制</p></td>
  </tr>
</table>

## 最近更新

当前状态，**v1.3.1**：

- **安装引导重做** — 第二步直接问「你主要用哪种方式输入」：拼音展开键位布局（26 键 / 中文九键 / 其他键位）与七种双拼方案；五笔展开 86 / 98，混输与繁体收在「展开更多」里。点确定即启用对应方案并自动部署，不用再跳去方案管理手动操作。
- **部署改为后台执行** — 编译词库时不再卡住引导页，可以切屏离开；编译期间拉起键盘会显示 loading 提示，完成后自动消失。
- **升级后自动补部署** — APK 版本变化后首次启动强制校验一次产物，缺了就自动重建，升级完不需要手动部署。
- **输入统计** — 语音上屏字数计入总字数并单独按日统计；每日字数与每日语音改成 GitHub 风格热力图，可点击查看单日数据；导出与加载入口移到「数据」选项卡。
- **分享修复** — 分享卡片与文案改用 XimeGboard 品牌名（不再沿用旧名），「分享图片」恢复正常出图（此前缺少 FileProvider 路径声明）。
- **删除键位置统一** — 候选展开页的删除键与主键盘退格键同位置，26 / 14 / 17 / 18 键布局均生效。
- **工具链升级** — Gradle 9.9.3、AGP 9.4.1、Kotlin 2.5.0、Compose BOM 2026.12.00；SDK 档位不变（compileSdk 37.2 / targetSdk 35 / minSdk 28）。

## 功能特点

- **多种输入方案** — 内置雾凇拼音全系方案（含小鹤/自然码/微软等各双拼），另保留五笔86/98；支持自定义方案（笔画等），可通过方案市场下载或无线导入
- **Rime 引擎** — 使用成熟稳定的 Rime 输入法引擎，精准可靠的中文输入体验
- **丰富键盘布局** — QWERTY 全键盘、**14 / 17 / 18 键合并布局**（QWERTY 或 ABCDE）、T9 九宫格拼音、九宫格笔画、手写、数字（含计算器）
- **悬浮键盘** — 悬浮卡片样式，支持拖拽移动、半透明圆角设计
- **语音转文本** — 内置离线模型，以及**免插件的内置在线识别**（阿里百炼 / MiMo / MiniMax / OpenAI，填 Key 即用，地址可自定义）；亦可继续使用在线 ASR 插件（FunAsr、火山等）
- **AI 智能增强** — 可选联想词预测，输入更高效；联想 ONNX 模型不再随包（体积更小），首次使用在 设置 → 智能 → 智能联想 里下载或导入
- **上下文语法模型（gram）** — 内置八元语法模型，候选随上文整句重排；模型为用户可控的本地文件
- **简洁界面** — Material Design 3 风格，浅色/深色主题多配色，支持浅色与深色分别选择
- **键盘调节** — 支持键盘高度调整和位置移动
- **工具栏定制** — 可自定义工具栏按钮布局和功能
- **按键反馈** — 可调节音效和振动强度
- **滑动手势** — 光标移动、删除、符号输入等滑动手势操作
- **剪贴板管理** — 剪贴板历史记录，支持快捷发送、置顶与可配置保留策略
- **剪贴板同步** — 通过插件与远端设备双向同步剪贴板（WebDAV、ximed、S3 等）
- **候选词编码提示** — 候选词可显示五笔编码，辅助学习（默认关闭）
- **字根显示** — 下滑按钮显示五笔字根，方便健忘用户
- **实体键盘支持** — 连接物理/蓝牙键盘时显示浮动候选栏
- **WebDAV 同步** — 通过 WebDAV 备份和恢复方案与配置
- **插件市场** — 通过内置扩展商店安装可扩展 TypeScript 插件（颜文字、剪贴板同步、在线 ASR 等）

## 语法模型（gram）

**上游 Xime 没有这套设计。** 上游的智能预测工作在**应用层**：ONNX 联想模型 + 用户输入自学习的二元/三元组缓存（JSON 持久化），融合后对联想词排序——`.gram` 在上游只是文件管理器里的普通二进制文件。本分支在其之上增加了一条完整的 **Rime 引擎层**语法模型（librime-octagram `*.gram`）链路：

| | 上游 Xime | 本分支 |
| --- | --- | --- |
| 预测层次 | 应用层（ONNX 联想 + 用户 n-gram 缓存） | 同上游，另加 Rime 引擎层八元语法模型 |
| 语法模型 | — | 内置 `XimeGboard.gram`（字符 n-gram，约 26MB），随 APK 分发 |
| 生效范围 | 联想候选 | 全部已启用方案的候选排序（一键全局激活） |
| 模型管理 | — | App 内导入 / 导出 / 删除 / 停用，带文件格式校验 |
| 自定义模型 | — | 可导入任意兼容的 `.gram`；联想模型的完整训练流水线在 [`ModelTrainning/`](ModelTrainning/) |

**工作原理。** 激活时向每个方案的自定义配置写入 `grammar/language` 与 `translator/contextual_suggestions`，由 Rime 引擎在取词阶段按上文整句对候选重排。它直接作用于候选列表，与应用层联想互补。

**打分机制（给想深挖的读者）。** 排序由 `Octagram::Query(context, word)` 完成：取上文末尾 ≤3 字 + 候选开头 ≤3 字拼成 2~6 字键，在 Darts 双数组 trie 上做最长前缀命中；每个命中得 `ln P(gram|prefix) + 10`，再按搭配长度施加惩罚（`collocation_penalty = -12`、`weak = -24`，未命中恒为 `-12`），取最大值。训练侧的值域与此严格对齐（`value = P·e¹⁰`，低强度搭配截断为 0 分退化为默认）。

**实测判别力。** 在 26 组同音易混候选集上，对比「gram 重排」与「语料字频序（模拟纯词典默认序）」：

| 排序方式 | 正确候选排第 1 | MRR |
| --- | --- | --- |
| gram 重排 | 24/26（92%） | 0.96 |
| 字频序（纯词典近似） | 15/26（58%） | 0.77 |
| 随机序 | ≈19% | — |

（离线抽测，衡量的是排序判别力；端到端上屏还受词典召回与个人词频影响——常打的词本来就排第 1，gram 的增益集中在低频词与首次输入的搭配上。）

**开箱即用。** 模型随 APK 内置并默认启用，且是纯本地文件：可随时导出、备份、删除或停用（停用后排序恢复引擎默认）——数据存放位置始终由用户掌控。

**自训模型。** 导入任意八元语法兼容的 `.gram` 即可替换内置模型。联想模型方面，[`ModelTrainning/`](ModelTrainning/) 提供完整流水线（语料 → 训练 → int8 量化 → 可导入模型包），分步指南见 [`ModelTrainning/modelGuide.md`](ModelTrainning/modelGuide.md)。

## 系统要求

- Android 9.0 (API 28) 及以上

## 安装

### 从 Release 下载

1. 在 [本分支 Releases](https://github.com/Murchey/Xime-Gboardlike/releases) 页面下载与设备架构匹配的最新 APK：

   - **arm64-v8a**: 适用于大多数现代手机（**绝大部分人的手机都是这个**）
   - **armeabi-v7a**: 适用于旧款32位手机
   - **x86_64**: 适用于模拟器

   > 不再提供 universal 包：原生库改为安装时不再解压后，universal 会比单架构包大出一倍多；四个 ABI 已覆盖真机与模拟器。

2. 安装应用
3. 在系统设置中启用 XimeGboard 输入法
4. 将 XimeGboard 设为当前输入法

### 国内下载

本分支在 Gitee 同步分发安装包，国内访问更快、更稳定：

- 仓库：[https://gitee.com/Murchey/Xime-Gboardlike](https://gitee.com/Murchey/Xime-Gboardlike)
- 安装包：到该仓库的 **发行版（Releases）** 页面下载与设备架构匹配的最新 APK，选择方式同上（arm64-v8a / armeabi-v7a / x86_64）。

GitHub 与 Gitee 的 Release 内容一致，任选其一即可；若两边都下载不稳定，也可以[从源码构建](#从源码构建)后自行安装。

### 从源码构建

环境要求：JDK 17+、Android SDK/NDK（见 `local.properties`）、CMake 3.22+，并初始化 git 子模块。

```bash
# 克隆本分支（包含子模块）
git clone --recursive https://github.com/Murchey/Xime-Gboardlike.git

# 或者在已克隆的项目中初始化子模块
git submodule update --init --recursive

# Debug 构建（开发验证用）
./gradlew assembleDebug

# Release 构建（存在 app/keystore.properties 时自动签名）
./gradlew assembleRelease
```

Windows 下在仓库根目录运行 `scripts\build-apk.bat`，会生成按 ABI 分开的已签名 release APK，并复制到 `dist/`。

> 构建中间产物（`app/build/`、`app/.cxx/`）可能达到数 GB；它们是生成文件而非源码，打包完成后可以安全删除。

### 个人签名打包

本分支随仓库提供公共社区证书（`app/xime-gboard.jks` + `app/keystore.properties`），无需额外配置即可生成可安装、签名一致的 APK。该密钥**仅用于个人侧载构建**；如需对外正式发布，请替换为你自己的密钥。

## 插件（可选）

插件为 TypeScript 模块打包的 `.xipk` 归档，可在主应用"设置 > 扩展商店"中安装和启用。本仓库维护的部分插件：

- **kaomoji**: 颜文字插件（提供精选颜文字）
- **meme-bunny**: 恶搞兔表情包插件
- **funasr-asr** / **volc-asr** / **tencent-asr**: 在线语音识别服务
- **webdav-clipboard-sync** / **ximed-clipboard-sync** / **s3-clipboard-sync**: 剪贴板同步服务
- **webdav-backup**: WebDAV 备份与恢复
- **ai-reply** / **ai-write** / **qwen-translate**: AI 辅助插件
- **quick-phrase** / **typing-stats**: 输入效率工具

更多插件请查看 [插件中心列表](https://ime.ximei.me/plugin-list.html)，或直接到手机应用的"设置 > 扩展商店"中浏览安装。部分插件仅托管在远程插件中心，不随本仓库附带。

### 插件开发

插件源码为 TypeScript 模块（`plugins/<name>/main.ts` + `manifest.json` + `resources/`），用 `definePlugin({...})` 定义扩展点，由 `xipm` CLI 编译为 QuickJS 可执行的单文件 `main.js`，再打包为 `.xipk`：

```bash
xipm build          # 编译全部插件 -> build/plugin-js/
xipm pack           # 打包全部插件 -> build/plugin-release/*.xipk
xipm test           # 运行插件测试（QuickJS + mock host，无需真机）
```

完整 CLI 用法见 [tools/xime-plugin/README.md](tools/xime-plugin/README.md)。

## 使用文档

详细使用说明请查看 [使用文档](https://ime.ximei.me)。

- [常见问题 FAQ](https://ime.ximei.me/faq.html)
- [Rime 方案列表](https://ime.ximei.me/rime-list.html)
- [插件列表](https://ime.ximei.me/plugin-list.html)
- [AI 模型列表](https://ime.ximei.me/model-list.html)

## 测试报告

针对具体功能做的真机测试记录，包含原始数据、复现步骤和通俗解释：

- [智能纠错引擎测试](docs/智能纠错测试报告.md) —— 两个纠错引擎是否真的有用、修了哪些问题、为什么去掉“实验性”标注

## 技术栈

- Kotlin 2.5.0
- Jetpack Compose（BOM 2026.12.00）
- Material Design 3
- Gradle 9.9.3 · AGP 9.4.1
- Rime (librime)
- JNI (Native C++)

SDK 档位：compileSdk 37.2 · targetSdk 35 · minSdk 28。

## 贡献

欢迎贡献！在提交 PR 之前，请先阅读 [CONTRIBUTING.md](CONTRIBUTING.md) 了解贡献流程。

核心规则：
- **先提 Issue** — 所有改动必须先创建 Issue 讨论
- **最小修改** — PR 只包含所需的最小改动
- **GPG 签名** — 所有 commit 必须 GPG 签名

## 赞赏和捐赠
**请注意，您的赞赏会成为作者继续开发的动力，但不代表和开发成果有直接关系，赞赏是自愿行为，不是本软件出售服务的任何方式！**
请前往 [Xime-Gboardlike 上游仓库](https://github.com/Murchey/Xime-Gboardlike) 查看原作者的赞赏说明。

## 致谢

- [Rime](https://rime.im/) - 中州韵输入法引擎
- [Trime](https://github.com/osfans/trime) - 同文输入法，配置参考
- [fcitx5-android](https://github.com/fcitx5-android/fcitx5-android) - 键盘布局参考
- [onnxruntime](https://github.com/microsoft/onnxruntime) - 联想词预测与语音识别的 ONNX 推理引擎

## 内置对象存储同步与备份

在**设置 → 同步与备份 → 对象存储**填写腾讯云 COS / 阿里云 OSS / S3 兼容存储桶信息，即可在
XimeGboard 的 **Android 版本之间**同步剪切板历史（文字与图片），并备份用户词典；高级选项可
备份当前所有方案的完整形态。目前暂无电脑版，因此不能与电脑同步。上游 WebDAV 等插件式
同步/备份保留在「更多同步方式（WebDAV 等）」二级页面。

## 许可证

GPLv3 License

原 Xime 项目 © Kingz Cheung 与贡献者；本分支的新增修改同样以 GPLv3 发布，详见 [LICENSE](LICENSE)。

"Xime" 名称、Logo 及其他品牌资产**不在** GPLv3 开源授权范围内，详见 [TRADEMARKS.md](TRADEMARKS.md)。

## Star 趋势

<a href="https://star-history.com/#Murchey/Xime-Gboardlike&Date">
  <img src="https://api.star-history.com/svg?repos=Murchey/Xime-Gboardlike&type=Date" alt="Star 趋势图" width="640">
</a>

<sub>图表由 <a href="https://star-history.com">star-history.com</a> 生成，会自动更新。</sub>
