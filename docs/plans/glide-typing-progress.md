# 滑动输入实现进度

按同目录的 `glide-typing-plan.md` 阶段 A→E 推进。本文件补充 `PROGRESS.md`
（该文件在 .gitignore 中，不随仓库分发），只记录滑动输入这条线。

## 已完成

### 阶段 A/B 地基
- 提交契约：`GlideCompositionSession`（IDLE/COLLECTING/DECODING/PENDING_CONFIRM/CONFIRMED/CANCELLED）、
  `GlideCoordinator`、`GlideSentenceLookup`。
- 几何与轨迹：`GlideGeometry`、`GlideGeometryRegistry`（容差聚类推导 row/col）、
  `GlideTrace`（重采样、特征提取）。
- 手势：`GlideGestureArbiter`；glide 开启时字母键的拖动/点击 pointerInput 整体不挂载，
  整条手势交给父层采集（解决逐键上屏乱码）。
- 已移除 26 键整区横滑光标（用户要求，无空格替代方案）。

### 阶段 C 解码
- `GlideTrajectoryDecoder`：空间概率 beam search + 回摆去重（窗口 3）+ 弧长重采样；
  转折点（>0.9rad）/停留点（≥80ms）作为强按键意图；行列跳跃惩罚。
- 候选投影：`onGlideCandidates` → `applyGlideCandidates` 写入候选栏（不提交）。

## 关键修复记录

### 确认后键盘失联（已修，c27a2169）
- 现象：确认候选后点字母完全无字符，整个键盘失效。
- 根因：候选用 `CandidateAction.plugin` 直接 commitText，而 `setInput` 留下的
  Rime 组合态未清，导致 InputConnection 失联（dumpsys: mServedView=null）。
- 修复：候选优先映射为 `CandidateAction.engine(index)`，走 Rime 正常选词让引擎自行清组合。
- 真机验证：连续三轮滑动 + 确认均正常。

## 已知问题

### 1. 组合态干扰新滑动（代码已改，真机未验证）
Rime 处于组合态时，新的滑动行为异常；退格可缩短编码（cvghyuio→cvghyui）
证明组合态确实存在。已采用**新建语义**并实现：

- `GlideKeyboardController.onGlideStart` 在首次升级为 Glide 时回调一次；
- UI 层转给 `KeyboardCallbacks.onGlideStart` → `XimeInputMethodService.beginGlideComposition()`，
  清空 Rime 组合与候选态（不动已上屏文本）；
- 单测 `GlideStartSemanticsTest` 4 项锁定：点按不触发、一次滑动只触发一次、
  两次独立滑动各触发一次、glide 关闭不触发。

**真机验证受阻**：本轮设备上小米备忘录 `isActive()=false`（第三方输入法输入连接
未激活，点字母无字符），设置页测试框又反复失焦，未能取得端到端截图。
下次需换稳定宿主（如短信/浏览器地址栏）重新验证。

### 2. 准确率尚未建立有效基线
此前的准确率判断部分基于错误手法，需更正：
- 用水平横滑顶行 `qwerty` 验证不成立——qwerty 非合法拼音串，解出「卡而」属合理结果。
- 用多段 `input swipe` 模拟折线不成立——每段是独立手势，会合成无意义轨迹。
- 应用**合法拼音串的一次连续手势**（如 nihao = n-i-h-a-o）建立基线后再评价。

### 3. 点按被误禁用（本轮已修）
早前为阻止滑动时逐键上屏，把字母键的**点击与长按** pointerInput 也一并卸载，
导致 glide 开启时普通点按无法输入。现只卸载**拖动**手势（滑动需独占），
点击与长按恢复。注意：设备上 Xime 主题应用窗口的输入连接存在
`isActive()=false` 的环境现象（glide 关闭时点按同样无响应），
与本次改动无关，验证时需先确认输入连接可用。

### 4. DOWN 被无条件消费导致整键盘失效（本轮已修）
`glideTouchModifier` 在 Initial pass 对 DOWN 调用了 `down.consume()`，
使所有子键（含空格）收不到按下事件。真机现象：glide 开启后点任何键都无字符。
修复：不再消费 DOWN，只在升级为 Glide 后消费 MOVE/UP。
（注：该轮真机未能取得截图验证，依据为 Compose 事件分发语义与现象一致性。）

### 环境排查记录（重要）
本轮查明前几轮「键盘显示但点任何键无字符」的**真正原因**：
设备当前输入法被切换成了 **小企鹅输入法（org.fcitx.fcitx5.android）**，
Xime 只是被「启用」但未被「选中」。`dumpsys input_method` 中 `mCurId` 指向 fcitx5 即为证据。

排查命令：
```
adb shell ime list -s                       # 列出可用 IME
adb shell ime set <Xime IME id>             # 切换回 Xime
adb shell dumpsys input_method | grep mCurId # 确认 mCurId 与 mBoundToMethod=true
```

**教训**：真机验证前必须先确认 `mCurId` 是 Xime，否则所有"功能失效"的结论都不可信。
这也意味着此前几轮里部分「点按无响应」的观察需要重新验证。
设备曾出现 `mBoundToMethod=false / mVisibleBound=false`，导致键盘显示但不响应。
用 `ime disable` → `ime enable` → `ime set` 重置后可恢复为
`mBoundToMethod=true mVisibleBound=true`。后续真机验证前应先确认这两项。

### 5. 真机端到端已打通（本轮，在正确前提下）
前提：`adb shell dumpsys input_method | grep mCurId` 必须指向 Xime。

在小米备忘录 + 万象全拼、确认 `mCurId` 正确后实测：
- 点按字母：能上屏并出候选（验证了移除 `down.consume()` 的修复）；
- 连续滑动两次：均正常产生中文候选（`szxdfgv` → 实质性的风格 / 实质性的 / 市中），
  第二次滑动还追加了编码 —— 说明**连续滑动可用**。

### 6. 触摸坐标偏移（本轮已修）
实测 `GlideTouch: pos=174,461` 对应屏幕 (180,2135)，即 `down.position` 是相对键盘根容器的
局部坐标，比屏幕坐标少了约 1674px 的垂直偏移；而几何注册用的是 `boundsInRoot` 的 root 坐标。
两者坐标系不一致，导致滑动命中的键与视觉位置有偏差。

**修复**：`GlideGeometryRegistry` 增加 originX/originY 字段，`beginFrame` 接收键盘
root 原点，`snapshot()` 输出时把键矩形减去该原点，统一为键盘局部坐标，
与 `down.position` 一致。新增 `GlideOriginTest` 4 项锁定。

**真机验证（修正后）**：滑屏幕 Z 行 (180→560, y=2135) 得到 `zxcv`（此前为 `szxdfgv`），
精确命中 Z-X-C-V，候选为 自行车/展现出/周星驰/在现 —— 坐标系已对齐。

### 7. 候选栏在 IME 触摸区之外（新发现，阻塞阶段D）
`dumpsys window` 显示 IME 窗口 frame 为 `[0,96][1080,2400]`，但
`touchable region=SkRegion((0,1542,1080,2400))` —— 从 y=1542 开始。
而候选栏渲染在 y≈1287 附近，**落在触摸区之外，点不到**。
`onComputeInsets` 非浮动分支用 `keyboardContainer.getLocationInWindow` 的 top 作为
`contentTopInsets` 并设 `TOUCHABLE_INSETS_VISIBLE`，说明候选栏位于 keyboardContainer 之上
（在容器外绘制），导致触摸区不含候选栏。

影响：抬手后的候选**无法点选确认**，只能靠空格/回车等键确认（用户认可的备选路径）。

这属既有布局问题，非 glide 引入；但阻塞阶段D「候选点击确认」的端到端验证。

**本轮尝试与结果**：
- 把 `onComputeInsets` 改为 `TOUCHABLE_INSETS_REGION` 并显式 set 全窗口 region，
  dumpsys 确认触摸区变为 `(0,96,1080,2400)`（已覆盖候选栏 y≈1287）；
- 但**点击候选仍然无效**（无任何点击日志、画面不变，多次不同坐标探测一致）；
- 说明阻塞点不在窗口触摸区，而在候选栏自身不接收触摸（很可能绘制在键盘内容 Box 之外）。
- 该改动已回退，未提交（无法验证的改动不留）。

**结论**：候选点击是既有缺陷，修复需要调整键盘内容容器与候选栏的层级/高度关系，
超出 glide 范围且风险较高。当前阶段D 依赖空格/回车确认路径。

**决定性对照实验（本轮）**：
- 用**原生输入**（点按 w）产生候选「我/为/握/万/问/外」，点候选「我」**同样无反应**，
  画面完全不变。
- 这证明候选栏点击无效是**全系统既有缺陷**，与 glide 投影无关，也不是本次改动引入。
- 空格确认路径实测可用：点空格后「我」正常上屏（正文 1 字）。

**onGlideStart 清空组合已验证生效**：在存在旧组合的情况下滑动，
编码区为干净的 `qwert`（无旧编码残留），候选为 请问儿童/去玩儿/七五二/气。

### 8. 准确率评估的方法论限制（本轮）
尝试用 adb 建立准确率基线未成功，原因不是解码缺陷，而是**输入手段本身不成立**：

- `adb shell input swipe x1 y1 x2 y2` 只能画**直线**。真实滑动 nihao 是沿
  n→i→h→a→o 的**折线**；用直线从 n 连到 i 会途经 r/t/y/u，解码器正确解出
  `rtyuio`，这不是错误。
- 分段多次 swipe 同样不成立：每段是独立手势，会被 `beginGlide` 当作新一次输入。
- 键盘高度会随候选栏出现/消失变化（实测 Q 行 y 在 1392 与 1560 之间跳变），
  固定屏幕坐标会命中错行。

**结论**：准确率评估不能用 adb 直线滑动。需要：
1. 用 Instrumentation/Compose 测试直接注入 `GlidePoint` 序列（可构造折线），
   在 JVM/仪器层跑解码器；或
2. 人工真机滑动 + 截图判读（可采信但样本少）。
建议采用 1：把「轨迹→编码→候选」做成可注入的纯函数测试，用真实折线样本回归。

### 9. 解码器核心修正：只在关键点产出字符（本轮，重要）
**发现的严重缺陷**：原实现在**每个采样点**都追加字符。手指从 A 键划到 B 键会经过中间键，
这些"经过"的键被全部当成输入——例如 `wo`（2 键）解出 `qwertyuiop`（10 字符）。

**修复**（对齐 Gboard 的 HMM 思路）：把采样点分为两类
- **key point**（起点、终点、方向转折 >0.55rad、驻留 ≥24ms）：产生字符
- **过渡点**：只参与打分，不产生字符

**效果对比**（同一批拼音路径）：

| 输入 | 修复前 | 修复后 |
|---|---|---|
| wo | qwertyuiop | on / wo（编辑距离 1） |
| zhong | zxdcfvghjuiopkjmnbhg | hong（差首字母） |
| asdf | asdfg | asd / asdf |
| nihao | bnjkiujhgfdsasdfrgyhuiop | nihso（a→s 相邻歧义） |

**准确率基线**：`GlideAccuracyBaselineTest` 5 项，用**折线轨迹注入**（绕开 adb 只能画直线），
当前基线：同行路径完全正确，跨行路径编辑距离 ≤1。
`GlideTrajectoryDecoderTest` 相应改为"每键多点带驻留"的真实轨迹模型。

glide 单测 78 项全绿；全量 1629 项 5 失败仍为既有基线。

### 10. 候选合并引入语言模型权重 + 发现丢键缺陷（本轮）
**改动**：`decodeWithHypotheses` 原先按 `h.score - i*0.1` 排序，完全忽略 Rime 的
候选位次（语言模型信号）。现改为：
- 位次惩罚 `RANK_PENALTY_WEIGHT = 0.45`（大于假设间空间分差）
- 假设惩罚 `HYPOTHESIS_PENALTY_WEIGHT = 0.15`
使语言模型能压过相邻键的微弱空间分差（a/s、z/h 这类歧义）。

**同时暴露一个真实缺陷（未修）**：解码器在特定轨迹下会**丢键**。
- 轨迹 q(50,50)→s(150,150)→d(250,150)，每键多点，解码出 `qd`（s 丢失）
- 轨迹 q→w→e（每 10px 一点，20 点），解码出 `qe`（w 丢失）
- 而同样的键序列若直接给解码器 21 个点，能正确解出 `qwe`

初步定位：`resampleByArc` 步长为 `键宽 × 0.6`，可能整键落在两个采样点之间。
尝试改为 `0.3` 导致 5 项测试失败（过度采样引入噪声），已回退。
**下一轮需要用更系统的办法修**（例如按"每键至少保留一个点"的自适应重采样）。

保留的改动：候选合并权重（语义正确，无回归）。
glide 单测 78 项全绿。

### 11. 按键行程重采样：修复丢键（本轮，重要）
**改动**：新增 `GlideTraceSampler.resampleByKeyRun` —— 按轨迹**先后穿过键的顺序**，
每个键取"落在该键内且最接近键中心"的点作为代表点，替代等弧长采样。
这从根上保证每个被穿过的键都留一个点，不会整键落在两个采样点之间。

**验证**：之前 `q→w→e` 解成 `qe`、`q→s→d` 解成 `qd`，现在不再丢整键。
`asdf` 等同行路径精确还原。

**新暴露的真实问题：过渡键被误插**。当前 8 条样本的首选结果：

| 输入 | 输出 | 说明 |
|---|---|---|
| asdf | asdf | ✅ 完全正确 |
| nihao | njihao | 插入 j |
| zhong | zhiokng | 插入 i、o |
| jintian | jinhtyian | 插入 h、y |
| women | wokmen | 插入 k |
| shijie | shije | 少一个 i |
| gongzuo | gokngzuio | 多次插入 |
| xiexie | xiedxie | 插入 d |

特征：**首尾字符全对，中间插入过渡键**。

**尝试过的判定方案**：
- 固定阈值（行程采样数 ≥2）：稳定，但会插入过渡键（上表）
- 相对阈值（≥ 平均值 ×1.35）：减少插入，但**丢键**（asdf→af、zhong→zg），已回退

**结论**：用"行程采样点数"判断停留/掠过不够可靠，因为采样密度取决于设备与滑动速度。
下一轮应改用**与密度无关的几何特征**（例如：轨迹在该键内的行程长度 / 键宽、
或到键中心的最近距离相对于键半径的比值）。

glide 单测 79 项全绿（新增 `GlideAccuracyReportTest`，断言首字符正确作为不劣化护栏）。

### 12. 移植水杉输入法的几何解码器（本轮，重大突破）
**来源**：`msime`（水杉输入法，GPL-3.0）的 `crates/engine/src/pinyin/glide.rs`（721 行）
与 `syllables.rs`（421 音节表）。本项目同为 GPL-3.0，已按用户授权移植。

**移植内容**：
- `GlideGeometryDecoder`：按几何代价枚举完整音节字母串的 DP 解码器
- `GlideSyllableTrie`：421 完整拼音音节前缀树

**关键设计（解决了我此前的根本错误）**：
不再用离散阈值判"停留/经过"，改用**连续几何代价**：
1. 对齐点到键中心的距离平方
2. 两对齐字母之间每个采样点到**两键连线**的距离平方（拐弯处必须对齐字母）
3. 沿连线**反向走**付费（所以来回折返的 `keneng` 不会被读成 `keng`）
4. **被跳过的停留**付固定罚分
5. 每个字母的固定价（相同质量下短串胜出）

坐标除以键宽键高归一化（一键=单位正方形），**与像素/密度无关**，
这正是我此前"阈值随设备漂移"困境的正解。

**准确率对比（同一批拼音路径，首选结果）**：

| 输入 | 旧解码器 | 新解码器 |
|---|---|---|
| nihao | njihao / nihso | **nihao** ✅ |
| women | wokmen | **women** ✅ |
| zhong | zhiokng | **zhong**（zong 排后）✅ |
| sada | sada | **sada** ✅ |
| asdf（非拼音） | 乱码串 | **空**（正确拒绝）✅ |

`GlideGeometryDecoderTest` 8 项全绿；全量 1638 项 5 失败仍为既有基线。

**尚未接入**：新解码器还没有替换 `GlideKeyboardController` 里的旧解码路径，
也还没接 Rime 词典重排（`rank_by_dictionary` 的对应实现）。下一轮接入。

### 13. 替换解码路径 + 登记开源参考（本轮）
- `GlideKeyboardController.onUp` 改为调用 `GlideGeometryDecoder.decode`（16 条假设），
  英文模式直接用其字母串，中文模式经 `decodeWithHypotheses` 按
  「几何代价 + Rime 候选位次 + 假设序位」合并后投影到候选栏。
- 删除已无引用的旧解码器 `GlideTrajectoryDecoder`、`GlideTraceToCode` 及其 4 个旧测试，
  避免死代码与两套准确率基线并存。
- 新增 `GlideGeometryIntegrationTest`：验证控制器查询到的是几何解码器给出的完整拼音串、
  候选含对应词、查询串均为小写字母串。
- 更新 `GlideKeyboardControllerTest` 的 26 键几何与合法拼音轨迹（旧测试只注册 3 键，
  新解码器的音节前缀树要求 a..z 齐全）。
- `AppInfo.dependencies` 新增「水杉输入法 (msime) — 滑行解码算法与音节表」，
  GPL-3.0，链接 https://github.com/metasequoiaime/msime —— 显示在「关于 → 开源许可证」。
- glide 单测 73 项全绿；全量 1638 项 5 失败仍为既有基线。
- 真机：日志确认新解码器被调用（`points=14 hyps=[axv, xv, axvxv, xvxv]`），
  产出均为完整音节串。adb swipe 点数过少（14 点）导致候选为空，
  属测试输入工具局限（此前已记录），非解码缺陷。

## 待办
1. 滑动与既有组合的追加/新建策略。
2. 用合法拼音串建立准确率基线。
3. 空间模型改进（方向特征、中心穿越奖励）。
4. Gboard `Range` 分段候选对齐。
5. 英文模式滑动实测。
