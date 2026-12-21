# 内置词级联想库（WordPredict DB）

开箱即用的中文词级联想：用户上屏「今天」后，候选栏给出「是 / 在 / 晚上 / 下午」这类接续词。
不联网、不需要下载模型，随 APK 分发。

## 数据来源与许可

| 项 | 说明 |
| --- | --- |
| 词表 | `app/src/main/assets/rime/cn_dicts/base.dict.yaml`（rime-ice 基础词库） |
| 词表许可 | **GPL-3.0**，见 `app/src/main/assets/rime/LICENSE-rime-ice` |
| 生成脚本 | `tools/prediction/build_word_predict_db.py`（本项目原创，随本项目许可） |
| 索引实现 | darts-clone 0.32（BSD-2-Clause / LGPL-2.1；与 librime 内置的 `include/darts.h` 同一实现） |
| 运行时读取 | `app/src/main/jni/librime_jni/prediction_jni.cc`（本项目原创） |

因为词表本身是 GPL-3.0，**生成的数据库按 GPL-3.0 分发**，与本项目（GPL-3.0）一致。
数据库里只有词与权重，不含任何用户数据。

## 为什么不用 librime-predict 的 PredictDb

librime-predict 的候选文本存在 marisa-trie 的 value table 里，候选 id 由 marisa 构建时的
LOUDS 节点序决定（不是字典序）。构建端必须与设备上的 libmarisa 0.3.x 完全同源才能让 id
对齐，一旦错位会**静默读错词**。所以这里保留 librime-predict 的思路（darts 精确查表 +
「前文 → 后续词」前缀切分），但把候选表换成自描述的定长 Entry + 内联 UTF-8 文本池：

- 键索引：仍是 darts-clone 双数组，和 librime 共用同一份 `darts.h`；
- 候选表：`u32 size + Entry[]`，`Entry = u32 text_offset | u16 text_len | i16 prior`；
- 文件头 56 字节 + 1024 字节保留区（与 `GramDb` 一致，darts 遍历不查边界）。

字节级格式见 `build_word_predict_db.py` 顶部注释。

## 重新生成

```bash
# 直接产出仓库里的随包资产（gzip + base64 文本，便于审阅 diff）
python tools/prediction/build_word_predict_db.py \
    --dict app/src/main/assets/rime/cn_dicts/base.dict.yaml \
    --out build/xime_words.db \
    --max-candidates 4 --max-context 2 --min-weight 2000 \
    --verify --emit-b64 app/src/main/assets/predict/xime_words.db.gz.b64
```

`--verify` 会用内置的独立读取器逐键回查（与 JNI 读取逻辑同构），任何错位都会报错。

当前参数与体积（2026-12）：

| 参数 | 值 |
| --- | --- |
| 词长 | 2–4 字，纯汉字 |
| 权重下限 | 2000 |
| 上下文长度 | 1–2 字 |
| 每键候选 | ≤ 4 |
| 结果 | 184,336 词 / 45,533 键 / 81,052 候选 |
| 体积 | 1.93 MB 原始 → 1.11 MB base64 资产（gzip 825 KB） |

想换更全的词表（如同时并入 `ext.dict.yaml`），只需改 `--dict` 并重跑；体积会同步变大。

## 运行时

1. `BuiltinPredictAsset` 首次启动把资产解压到 `files/predict/xime_words.db`（SHA-256 变了就覆盖）；
2. `BuiltinWordPredictEngine` 打开该文件并调 `prediction_jni.cc` 的 `nativeLookup`；
3. 结果交给 `PredictionManager` 回填 `associationCandidates`，与 MNN 分支走同一条
   异步 + 代际校验 + 主线程回填的路径；内置库不可用时自动回退到模型联想。

偏好键在 `PredictionSourcePreferences`（`builtin` / `mnn`，默认 `builtin`），
设置页「智能 → 智能联想 → 联想来源」可切换。

## 生成物为什么是 base64

仓库里不放二进制大文件，`xime_words.db.gz.b64` 是 gzip+base64 文本，diff 可读、CI 可比对。
运行时解压一次即可，无额外依赖。
