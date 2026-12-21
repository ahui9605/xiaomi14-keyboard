# 打字习惯导出包离线分析工具

本工具为**完全独立的纯 Python 标准库离线分析脚本**（零第三方依赖），用于流式分析从手机端导出的打字习惯 `.zip` 分析包或解开后的 `events_*.jsonl` 目录，生成供人工审阅和脱敏的简体中文 Markdown 报告。

## 特性

- **流式读取**：逐行流式读取 `.zip` 内部或目录中的 `events/events_*.jsonl`，绝不一次性解压或将 10GB 级历史日志读入内存。
- **有界内存统计**：
  - 26 个字母的均值/标准差 `(meanDx, meanDy, stdDx, stdDy)` 采用 Welford 在线算法（O(1) 内存）。
  - 连续字母按键对间隔 `p50 / p95` 采用分段固定桶直方图估算（每按键对最多 401 桶，毫秒级精度）。
  - 高频错误词排行榜内置超大容量裁剪保护，防止极端规模日志撑爆内存。
- **容错跳过**：遇到损坏 JSON 行或非法编码字节自动跳过并计数，不会中断整份分析。
- **跨平台零依赖**：仅使用 Python 3.9+ 标准库（`zipfile`、`json`、`argparse`、`collections`、`math` 等）。

## 命令行用法

```powershell
# 直接分析导出的 ZIP 分析包（推荐，无需解压）
python tools\analytics\analyze_typing_export.py "<导出包路径>.zip" --out "<仓库外目录>\report.md"

# 分析已解压的目录（自动查找 events/events_*.jsonl）
python tools\analytics\analyze_typing_export.py "<解压目录>" --out "<仓库外目录>\report.md"

# 分析单个 JSONL 文件
python tools\analytics\analyze_typing_export.py "<事件文件路径>.jsonl" --out "<仓库外目录>\report.md"

# 10GB 级大包建议加上进度打印与自定义 Top 榜条数
python tools\analytics\analyze_typing_export.py "<大文件路径>.zip" --out "<仓库外目录>\report.md" --top 30 --progress-every 500000
```

## 参数说明

| 参数 | 说明 | 默认值 |
| :--- | :--- | :--- |
| `input` | `.zip` 分析包、解开后的目录或单个 `.jsonl` 文件路径 | 必填 |
| `--out` / `-o` | 输出的简体中文 Markdown 报告路径 | 必填 |
| `--top` | 错误拼音 / 被撤回英文词排行榜条数（1–200） | `30` |
| `--progress-every` | 每扫描 N 行向 `stderr` 输出一次进度（`0` 为静默） | `0` |

## 报告包含内容

1. **导出包元信息与事件概览**：文件数、有效事件数、损坏跳过行数、时间跨度、模式/方向/方案分布及键盘布局快照摘要。
2. **26 个字母击键与落点偏移**：各排与单键的击键次数、`(meanDx, meanDy)`、`(stdDx, stdDy)`、紧跟退格率以及偏左/偏右/偏上/偏下方向提示。
3. **双指交替 / 连续按键对间隔**：按左右手分区与触控指针 `ptr` 统计 `p50 / p95`（ms），并列出高频按键对 Top 25 与最慢高频按键对 Top 15。
4. **中文选词与纠错分布**：第 1 / 2 / 3 / 4+ 格与翻页占比、选词方式、中文纠错采纳率/拒绝率、最常出错又回删的拼音 Top 30。
5. **英文纠错分布**：按 `NATIVE`、`REPEATED_TAIL`、`INTERNAL_OMISSION`、`ADJACENT_TAIL`、`CONTRACTION_COMMON`、`CONTRACTION_AMBIGUOUS`、`PRONOUN_I`、`PERSONAL_TYPO` 等规则统计自动纠错次数、退格撤回率、点原词锁定次数，以及最常被撤回的英文词 Top 30。
6. **分应用打字表现对比**：微信、QQ、ChatGPT、Edge 等宿主的击键数、退格率、纠错率、英文撤回率与中文首选率。
7. **其他行为与会话摘要**：`commit.origin`、双空格标点间隔、`session_end` 平均时长与退格原因。
8. **推荐调参方向建议**：基于真实指标阈值（如某排 `|meanDy| > 0.06` 键高、英文规则撤回率 `> 15%`、中文拒绝率 `> 25%` 等）自动生成可执行的调参建议。

## 隐私说明

- 脚本**完全离线本地运行**，不会发起任何网络请求，也不会修改原始导出包。
- ZIP 可能含输入原文、应用包名和个人记忆。请在仓库外保存，勿上传原包。分享报告前删除应用标识、路径和词例，仅保留必要的汇总指标。
