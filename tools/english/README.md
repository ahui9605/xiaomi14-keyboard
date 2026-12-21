# 英文自动纠错与预测

## 英文纠错接入与真库回放

生产控制器使用平衡档。只有宿主允许大写且英文自动大写、自动纠错均开启时，独立的 `i` 才可转为 `I`。直接构造规则默认使用旧档，查询默认保留小写 `i`。原词锁只影响当前词。按空格或结束标点触发的替换经回读确认后，五秒内的下一次短按退格可以恢复原词。

「英文输入」分组包含六个默认开启的选项和独立清空操作。个人记忆使用 Android Keystore 和 AES-256-GCM，密文保存在 `noBackupFilesDir/english/personal/memory-v1.json`。密钥或解密失败时暂停个人学习。清空只处理个人目录。调试回放只使用内置题集，跳过个人记忆。

调试包安装后可用具备系统转储权限的 adb shell 发送广播。以下示例使用默认应用标识。若宿主构建添加了后缀，组件斜线前的包名和输出目录要一起调整。

```powershell
adb shell am broadcast -n com.ximegboard/com.kingzcheung.xime.english.EnglishReplayReceiver --es variant cap --es profile balanced --es touch edge --es queryMode prefix --ei seed 16001 --ei budgetMs 500 --ei shard 0 --ei shardCount 8
```

| 参数 | 取值 | 默认 |
|---|---|---|
| variant | cell、cap、cap4 | cap |
| profile | legacy、conservative、balanced、aggressive | legacy |
| touch | center、gaussian、biased、edge | center |
| queryMode | final、prefix | final |
| seed | 整数 | 16001 |
| budgetMs | 1 至 500，按单次查询计 | 500 |
| shardCount、shard | 1 至 200 个分片，编号从 0 开始 | 1、0 |

`prefix` 逐个前缀查词，再退格重打末字母。触点按固定输入序列生成，方向偏移取四成键宽，相邻按下相隔 70 毫秒。每轮覆盖句首和句中。等待本轮结束后从 `/sdcard/Android/data/com.ximegboard/files/<variant>/` 取走 `english_replay_quality.tsv`、`english_replay_detail.tsv`、`english_replay_summary.txt` 再跑下一轮，同目录会覆盖。按分片比较时，汇总质量表只保留一行表头。明细表保留原有前八列，追加规则来源、原生候选和归一分等字段。输出的 `SIMULATED` 表示拼接结果，排队和边界等待列为占位零。宿主编辑器的真实光标、退格撤销和输入延迟需要单独实测。

> 公开版 `replay_inputs.tsv` 保留 200 题，编号 183、184 改用合成姓名测试词。`score_replay.py` 的 `ARCHIVE_HASH` 校验外部冻结归档 `result_raw.tsv`，不校验此输入表。`--quality` 会逐题核对原输入，公开版读回不能直接与原归档混用。

## ①② 历史接线说明

以下说明基于早期英文纠错实现。接口以 `app/src/main/java/com/kingzcheung/xime/correction/english/EnglishModels.kt` 为准，规则在同包 `EnglishRules.kt`。接口和算法均可在 JVM 运行，拼音只按紧邻前词 `pinyin / 拼音` 或冻结短语表 `PINYIN_PHRASES` 保护。仅能切成音节的英文错拼照常判定。

## 调用

```kotlin
val rules = EnglishRules(null)
val row = rules.suggest(query, engine, deadlineNanos, cancelled)
```

- Controller 先判框。仅允许建议的普通框传入单词、原始紧邻前词及句首标志。核实不了上文、范围或右文时设置 `protectedToken`。地址、疑似账号、已知专名或品牌、个人词、原样锁、滑行、粘贴、隐私状态和非词末编辑等宿主信息也由此传入。拒绝单独传 `rejected`。规则额外检查字形、前词、简称、单位、拼音和缩写组。
- 传入的 `Query.taps`、`Geometry.keys`、`NativeBatch.items/emptyInput` 和所有输出集合均按不可变快照交付。调用前复制仍会变化的列表，之后不再改动。Tap.index 是词内 UTF-16 偏移，坐标为同一版键区的局部像素。按码点配对，缺点回退键中心。无合法坐标时引擎返回 null。
- Controller 为每次成词分配会话内唯一 wordId，词起点改变、重打、恢复、重新取词都换号。设置、上文、内容等变化都递增 revision。规则将同一个 Query 传给引擎，wordId 不进 JNI。仅当 session 和 wordId 及起点、前词和句首标志、geometryId 均不变，且相邻 revision 在上次有效非空查询末尾仅追加一个码点、已有点和时间均未变时才能续搜。漏前缀、取消、失败、超时、同长重查或不确定时重建。空输入预测用独立会话、同一上文。重建和关闭由引擎串行完成。
- 在后台串行调用，deadlineNanos 是从入队起算的绝对 `System.nanoTime()` 截止值。取消、失效或失败时引擎返回 null，规则返回 INCOMPLETE，撤旧行并走原键。此时禁止将 primaryText 用作上屏文字，尤其是原始输入含空白时它为空串。空串及 ≥48 码点同样不查询。原生项保留 kindAndFlags，未拆词的 secondWordIndex 为 -1。弯撇号转直撇号后，`exactFrequency` 只查原形，未命中填 -1。
- `validOriginal` 先核实原形。首字母大写（含全大写）且原形未确认为真词时，再依次查全小写、仅保留首字母大写、仅将首字母改为小写的形式，跳过重复项。例如 `The` 可由 `the` 确认为真词。任一形式有效就填 true，否则有属性无法核实就填 null，全部未收录或仅为纠错入口才填 false。普通词只有 false 可自动改。接线应传真实的 validOriginal、exactFrequency 和同一上文的 emptyInput，不能沿用回放中的模拟值。
- 常见和歧义组各显式传 AUTO 或 SUGGEST_ONLY。缩合词表以 EnglishRules 中的 CONTRACTIONS 为准。将 `lets` 移入只提示组，`He lets` 保留原词，可手选 `let's`。`cant / wont` 仍随常见组开关。could、should、would、might、must 后接 've 的五个缩合式随常见组开关。①② 的构造参数只接受 null，emojiEnabled 传 false，emojiByWord 为空。③ 引入 EmojiIndex 再接索引。①② 生产传 autoEnabled=false，仅测试配置启用自动判定。
- 先校验 session、revision 和 raw。展示按 `listOf(raw) + corrections.map { it.text } + completions.map { it.text }`，首屏取前三，余项展开。纠正至多 3 个，补全至多 2 个，原生分为空表示规则生成。primaryText 是高置信展示词或原词，粗体用 `autoText ?: raw`。仅 AUTO 有 autoText，补全仅手选。关闭总开关仍可显示高置信词。受保护或只提示的词用原词作 primaryText，精确表情跟原词，建议仍可点。原样点击只锁当前词。
- 分隔键不重查。Controller 复核已显示行、默认项和宿主范围，标点开关只可取消自动改。所有写入与旧补全路径再查空白。点选不补空格。①② 不负责表情、记忆、撤销或界面接线。

## 固定夹具与预期

`app/src/test/resources/english/native.tsv` 为 UTF-8 制表符分隔的模拟输入和预期，`-` 表示空字段。原生数组项格式为 `文字:十进制分:十六进制种类和标志:第二词位置`，多项用 `|` 分隔。corrections 和 completions 是展示顺序。末列标明来源。归档只有原样档的前五项及归一分，空输入、拆词位置、词频和标志等含模拟值。用于固定规则行为，不能用于声称真库逐项一致。

| SHA-256 口径 | 摘要 |
|---|---|
| Git 版本 LF | `aa2c785144415a295d29e6d75f2eca50e3c26eafe58d7cd2675fb9c1dfc15096` |
| Windows 工作区 CRLF | `c377461ca33124f2eb9dc266f42f44e598cb36381287554012a3c18e31205083` |

| 输入 | 自动判定测试配置下的首屏 | 决定 |
|---|---|---|
| Aople | Aople ｜ Apple ｜ Ample | AUTO，Apple |
| Converzation | Converzation ｜ Conversation ｜ Conversational | AUTO，Conversation |
| im | im ｜ I'm ｜ in | AUTO，I'm |
| whats | whats ｜ what's ｜ whatsoever | AUTO，what's |
| lets | lets ｜ let's | KEEP |
| teh（空输入 the 得 70） | teh ｜ the | AUTO，the |
| teh（空输入 the 得 69） | teh ｜ the | KEEP |
| teh（含不换行空格） | teh ｜ the | AUTO，the |
| youi | youi ｜ you ｜ your | KEEP |
| aand | aand ｜ and ｜ sand | AUTO，and |
| ok | ok ｜ OK ｜ of | KEEP |
| btw | btw ｜ BTW ｜ bye | PROTECTED |
| mL | mL ｜ ml ｜ no | PROTECTED |
| apple | apple ｜ apples | KEEP |
| 空串 | 无候选 | INCOMPLETE |

## 验证

在仓库根目录运行英文单测。下面的历史归档评分还需要自行准备同版本的原始表和评分脚本，单测本身无需这些文件。

```powershell
Set-Location "<仓库目录>"
.\gradlew.bat :app:testDebugUnitTest --tests '*correction.english*' -PximeAbi=x86_64 --quiet

# 仅在有历史归档时执行以下两行
$env:IME_SHOTS = "<测试结果目录>"
python -I -B -X utf8 tools/english/score_replay.py
```

脚本按 IME_SHOTS 只读 `<测试结果目录>/heliboard_c/result_raw.tsv` 和 `<测试结果目录>/heliboard/score.py`，也可传原始表路径和 `--score` 指定同版本脚本。逐行统一 NFC 和撇号，复用 score.py 的 score 和 judge，不按预期改写结果。归档 SHA-256 为 `b3a379e517a384cf15cb0e33a246dbc6c198a4a6b8aa4e8fb3121f08c41245f2`。

| 归档口径 | 改对 /150 | 错改 | 漏改 | 误改 /50 | 含空白 |
|---|---:|---:|---:|---:|---:|
| 原样 | 138 | 10 | 2 | 3 | 2 |
| 关拆词 | 139 | 8 | 3 | 3 | 0 |
| 关拆词加大小写否决 | 139 | 8 | 3 | 0 | 0 |

## 规则回放

先跑上面的英文单测以更新编译产物，再在同一 PowerShell 会话运行以下命令。

```powershell
$env:JAVA_HOME = "<JDK 17 目录>"
$env:GRADLE_USER_HOME = "<Gradle 用户目录>"
$lib = (Get-ChildItem "$env:GRADLE_USER_HOME\caches\modules-2\files-2.1\org.jetbrains.kotlin\kotlin-stdlib\2.5.0\*\kotlin-stdlib-2.5.0.jar").FullName
python -I -B -X utf8 tools/english/score_replay.py --rules $lib
```

脚本只把原串、归一分和前五建议交给测试目录里的 `ArchiveReplay.kt`。该入口用 `EnglishRules.suggest` 取 `autoText ?: raw`，Python 再和预期比较。归档只有句首数据。句中仅将 Query 改成前词 `think`、非句首，复用句首建议，不代表真实上文查词。没有模拟键盘写入。

- 单测中 `Teh` 与 `The` 的大写空输入预测仅用于验证加分边界。预测只有小写时，两项按原形匹配均得 0 分。
- 前五项已经过大小写还原和去原词。归档没有空输入预测、词频、真词属性和第二词位置，因此模拟空列表、-1、非真词和 -1。非白名单缺归一分时按无法核实真词属性处理。归一分取归档四位小数，不能复原 JNI 全部返回。
- #53、#102 的归一分属于含空格的旧首项。过滤后用 native.tsv 中已标注的模拟值 0.15 和 0.30，仅在原串和前两项完全匹配时使用。未使用目标词、归档决定或题号选词。
- `whats` 在 native.tsv 中故意移除 #149 的白名单建议，以验证冻结表能独立生成 `what's`。另将 `whatsoever` 标作补全验证分类。200 条回放直接使用原归档的建议。

| 规则回放 | 改对 /150 | 错改 | 漏改 | 误改 /50 | 逗号组原题 / 行为（推算） |
|---|---:|---:|---:|---:|---|
| 句首 | 139 | 8 | 3 | 0 | 20 / 20 |
| 模拟句中 | 137 | 8 | 5 | 0 | 19 / 20 |

两组均无空白输出、指定保护词变动或仅大小写变化。两组均将 #131 `couldve` 改为 `could've`。句首逐条与关拆词加大小写否决一致。模拟句中按首字母大写保护保留 #1 和 #2，仍计漏改。逗号组按 §5 将句中保留 #1 计为行为正确。真实上文和边界需在集成测试中验证。

## 首版接线读回

使用 UTF-8 TSV。每例重置为默认档且无既有拒绝记录，保留用户实际输入的空格。以下文件由接线测试采集。

- `--quality 读回.tsv` 的列为 `位置、边界、编号、打错的、原始读出、光标`。句首、句中各跑原 200 条一次。每组固定 20 条用逗号（脚本 PUNCT_IDS），其余覆盖空格和句号。位置填「句首」或「句中」，边界填「空格」「逗号」或「句号」。原始读出为全文，句中含前缀 `I think `，末尾保留唯一分隔键。光标为 UTF-16 偏移。脚本分别核对两组阈值和逗号行为，不事后修正成品。也兼容每个边界各有完整 200 条的表。
- `--behavior 行为.tsv` 的列为 `编号、原始读出、拒绝新增`。对照 `app/src/test/resources/english/behavior.tsv` 的 22 例，操作和预期中 `|` 分步，`␠` 表示手按空格。读回逐步全文用 `|` 连接，空格保留实际字符，拒绝新增填本例新增次数。按夹具末列「适用阶段」筛选。①② 关闭自动改，用 `--behavior 行为.tsv --stage 12` 核对 8 例。④ 开启自动改，用 `--stage 4` 核对其余 14 例。省略阶段参数时须交齐 22 例。只比较读回，不驱动按键。JVM 另验候选空白、码点边界及引擎失败。

behavior.tsv 的 SHA-256 在 Git LF 下为 `f0a8db79af0d6bd54586da8bae9736fea35034d22fe026028feb2fb711415b11`，工作区 CRLF 下为 `e2b93fa3108bd43087d9151382055a21fb53605cc9c9aa1d0a881e7f058b373e`。
