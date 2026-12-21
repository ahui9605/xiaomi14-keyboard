# librime 覆盖层（fork 侧持久化 native 补丁）

本目录把 Xime 上游近期几项 native 改动固化到父仓库，避免依赖「未提交的子模块改动」。
子模块是独立仓库：本地改了不会随父仓库分发，CI 还会按 SHA 重新拉取，改动会被覆盖。

## 内容

| 补丁 | 对应上游 | 作用 |
| --- | --- | --- |
| `patches/0001-userdb-repair-only-on-corruption.patch` | `51061e75`（rime/librime，stormeyes） | 只有 `status.IsCorruption()` 才允许 `RepairDB`。此前 LOCK 被别的实例占用也会被当损坏去修复，会把活着的写入方日志归档进 `lost/`。 |
| `patches/0002-t9-userdict-query-perf.patch` | `44826831`（ximeiorg/librime） | T9 增量合成的大词库卡顿：DFS 按图可达距离整枝剪枝、增量阶段跳过不可能产出新桶的起点、userdb 键值内存镜像（上限 5 万条）、去掉热路径 DLOG。 |
| `patches/0003-dict-entry-iterator-heap.patch` | `829c13a5` 中的堆式迭代那部分（`a104ec6c` 的 Iteration O(log n)） | `DictEntryIterator` 用 `make_heap/pop_heap/push_heap` 取代每次 `partial_sort`，大批量补全候选由 O(n²) 降为 O(log n)/条；`Skip()` 会失效堆序与缓存。 |

`src/**` 是补丁应用后的完整文件副本，`manifest.sha256` 记录「基线 hash → 改后 hash」。

## 机制

`app/src/main/jni/cmake/Rime.cmake` 在 `add_subdirectory(librime)` 之前 `include(LibrimeOverlay)`，
由 `cmake/LibrimeOverlay.cmake` 逐行比对 `manifest.sha256`：

- 当前文件哈希 == 改后 hash → 已应用，跳过（幂等，多次 configure 无副作用）
- 当前文件哈希 == 基线 hash → 用 `src/` 的副本覆盖
- 两者都不是 → `FATAL_ERROR`，说明子模块被换成了别的版本，必须重新评估补丁而不是盲目覆盖

## 基线

fork 子模块 `https://github.com/Murchey/librime.git`，分支 `xime-privacy`，提交 `c1832503`
（`1141816` UnwrapGenuineProtocol 判空修复 + `c183250` 用户词库学习运行时开关）。
这两项 fork 独有功能不受本覆盖层影响：补丁只碰 `user_dictionary`/`level_db`/`dictionary`/`user_db_recovery_task`/`script_translator`，
`gear/memory.*` 一行未改。

## 子模块升级时

1. `git -C app/src/main/jni/librime fetch && git checkout <新提交>`
2. `git apply --check librime-overlay/patches/*.patch` 看还能否套用
3. 能套用就重新生成 `src/**` 与 `manifest.sha256`；套不上就按上游新实现重读补丁

重新生成哈希：

```bash
cd app/src/main/jni/librime
git stash   # 回到基线
sha256sum src/rime/dict/{db.h,dictionary.cc,level_db.cc,level_db.h,user_db_recovery_task.cc,user_dictionary.cc,user_dictionary.h} src/rime/gear/script_translator.cc
```
