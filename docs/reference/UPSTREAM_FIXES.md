# 上游功能修复追踪

对比基准：上游 `ximeiorg/Xime` 的 `v3.4.3` 之后提交。
本分支只借鉴**功能修复与行为改进**，不复制上游的 UI 设计。

## 已整合（本分支已有等价实现）

| 上游提交 | 内容 | 本分支实现 |
| --- | --- | --- |
| `166b377e` | 模糊拼音配置 | `FuzzyPinyinScreen.kt` + `FuzzyPinyinManager` |
| `b64451d1` | 插件长耗时网络调用不误停用 | `JsScriptRuntime` 的 `poisonOnTimeout` 参数 |
| `137427c7` | 只在主进程预初始化 Rime，避免 userdb 丢失 | `XimeApplication.preInitializeRimeEngine()` |

## 未整合（按价值排序）

| 上游提交 | 内容 | 影响 | 建议 |
| --- | --- | --- | --- |
| `d74f4a16` | 快捷发送只上屏、不写回系统剪贴板 | 中：避免快捷短语污染剪贴板历史 | 易移植 |
| `6fa218fe` | 候选选中背景色可配置 | 低：纯外观 | 与主题系统耦合，优先级低 |
| `861c1e6f` | 纠错结构化信道核 + 词频表 + 方向先验 | 高：显著提升纠错准确率 | 工作量大，需 native 侧配合 |
| `a76298a4` | 分体键盘语音入口静默失效修复 | 中：横屏分体键盘语音 | 易移植 |
| `e0b66f32` / `cc270a16` | english 内置方案 + ascii 模式修复 | 中：纯英文输入体验 | 需新增方案资源 |
| `906d0ba6` / `22732043` | OpenCC 简繁转换 + 方案轮换 | 中：简入繁出、手势切方案 | 需引入 OpenCC 资产 |
| `c1c7923d` | 设置页布局调整 + 模糊拼音重构 | 低：UI 组织 | 本分支已有自己的布局 |
| `4d7ff2ab` | 子页面头部缩进 + 横屏网格布局 | 低：UI | 本分支 UI 独立演进 |
| `82b1e2a4` | 移除覆盖层 backStack | 低：架构简化 | 与本分支路由不同 |
| `5370f0df` | 方案开关独立二级页 | 低：UI | 本分支已有方案管理页 |

## 2026-12-03 本轮跟进（上游 11-10～12-02，对齐到 v3.6.0-alpha.6）

| 上游提交 | 内容 | 本分支落地 |
| --- | --- | --- |
| `8a59602b` | 联想 v2 模型编码不前置 `[BOS]`，序列截到 64 token | `PredictionModelProfile` 按模型目录名判定；`mnn_jni.cc` 的 `g_bos_prefix` + 64 token 截断 |
| `f77cec35` + `545b3132` | 手写删除键：短按删字、长按撤笔；叠写只删最后一个字（issue #1314） | `HandwritingStrokeFx.deleteGesture` / `deleteCharCount`；手写页按按下时长分派，删字前清笔画窗口 |
| `2efff9b0`（前半） | 编码气泡改独立 Popup，避免窗口裁剪 | 气泡改小窗渲染，视觉参数不变；新增 `preeditBubbleOffset` 纯函数与单测 |

### 待定（需要前提条件）

| 上游提交 | 内容 | 为什么还没做 |
| --- | --- | --- |
| `2efff9b0`（后半） | `isSelfSizedWindowHeight`：自撑高窗口不算宿主预算 | 需真机复现（玻璃 + IME 窗口模糊 + 快捷发送/工具面板同时开） |
| `b72fcab5` / `83b560a1` / `bde3f099` | 词库导入多格式（sogou scel/bin、百度 bdict/bdpy、libime bin/txt）+ URL 导入 | 成本大（新模块 + 各格式样本测试），取决于是否需要收非 `.scel` 词库 |
| `269433dc` 等 | 玻璃主题细化 | 本分支已有 GlassEffect/glassRim/glassFill，属外观微调 |
| `22e030dc` / `3ae2fe05` | Room 统一数据层 | 大重构、收益低（本分支仅剪贴板用 Room） |
| `e13830d0` | 手写方案走「虚拟方案」 | 本分支无 SchemeStore 方案包机制，`assets/rime/handwriting.schema.yaml` 每次部署下发，问题不成立 |
| `c8703190` / `ad22aa6d` | 字面数字组合模式 | 本分支布局的 `swipe_up: "1"` 是字符串简写，无 `composition` 概念 |

## 说明

- 上游 CI/依赖更新（`529a4692`、`9b39d79f`、`c279419e`、`9fae9135`）不属于功能修复，未单独追踪。
- 上表「已整合」以本分支实际代码为准，非逐行 cherry-pick。
- 本仓库与上游**没有共同祖先**（历史重写），因此只能按内容比对，不能 merge/cherry-pick。
