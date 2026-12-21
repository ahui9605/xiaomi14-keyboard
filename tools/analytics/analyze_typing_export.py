#!/usr/bin/env python3
"""本地打字习惯导出包离线流式分析脚本（纯 Python 标准库，零第三方依赖）。

支持输入：
1. 导出的 `.zip` 分析包（流式读取内部 `events/events_*.jsonl` 或 `events_*.jsonl`，绝不解压/全量载入内存）
2. 解压后的目录（自动扫描 `events/events_*.jsonl` 或 `events_*.jsonl`）
3. 单个 `events_*.jsonl` 文件

输出一份结构清晰、可直接粘贴给 AI 深度分析的简体中文 Markdown 报告。
"""

from __future__ import annotations

import argparse
import io
import json
import math
import re
import sys
import zipfile
from collections import Counter, defaultdict
from dataclasses import dataclass, field
from datetime import datetime
from pathlib import Path
from typing import Any, Iterator, Optional, TextIO

ALPHABET = "abcdefghijklmnopqrstuvwxyz"
ALPHABET_SET = frozenset(ALPHABET)

# QWERTY 键盘分区（标准英文键位）
ROW_GROUPS: list[tuple[str, str]] = [
    ("第一排 (Q–P)", "qwertyuiop"),
    ("第二排 (A–L)", "asdfghjkl"),
    ("第三排 (Z–M)", "zxcvbnm"),
]
LETTER_TO_ROW: dict[str, str] = {
    ch: row_name for row_name, letters in ROW_GROUPS for ch in letters
}
LEFT_HAND_KEYS = frozenset("qwertasdfgzxcvb")
RIGHT_HAND_KEYS = frozenset("yuiophjklnm")

# 已知常见英文纠错规则（保持报告固定展示顺序，同时兼容额外规则）
KNOWN_EN_RULES: list[str] = [
    "NATIVE",
    "REPEATED_TAIL",
    "INTERNAL_OMISSION",
    "ADJACENT_TAIL",
    "CONTRACTION_COMMON",
    "CONTRACTION_AMBIGUOUS",
    "PRONOUN_I",
    "PERSONAL_TYPO",
]

# 常见宿主应用中文显示名
APP_DISPLAY_NAMES: dict[str, str] = {
    "com.tencent.mm": "微信",
    "com.tencent.mobileqq": "QQ",
    "com.openai.chatgpt": "ChatGPT",
    "com.microsoft.emmx": "Edge",
    "com.android.chrome": "Chrome",
    "com.ss.android.ugc.aweme": "抖音",
    "com.xingin.xhs": "小红书",
    "com.zhihu.android": "知乎",
    "com.sina.weibo": "微博",
    "com.alibaba.android.rimet": "钉钉",
    "com.tencent.wework": "企业微信",
    "com.larus.nova": "豆包",
    "com.deepseek.chat": "DeepSeek",
    "com.google.android.gm": "Gmail",
    "com.miui.notes": "小米笔记",
    "com.android.mms": "短信",
    "com.tencent.tmgp.sgame": "王者荣耀",
    "tv.danmaku.bili": "哔哩哔哩",
}

# 推荐调参建议阈值
OFFSET_HINT_THRESHOLD = 0.04      # 单键方向提示阈值（相对键宽/键高）
ROW_Y_ADVICE_THRESHOLD = 0.06     # 某排平均 Y 偏移建议阈值
KEY_ADVICE_THRESHOLD = 0.08       # 单键显著偏移建议阈值
KEY_STD_ADVICE_THRESHOLD = 0.28   # 落点离散度较大阈值
KEY_BS_RATE_ADVICE = 0.12         # 单键紧跟退格率高风险阈值
EN_RULE_UNDO_ADVICE = 0.15        # 英文规则撤回率收紧阈值
ZH_CORR_REJECT_ADVICE = 0.25      # 中文纠错拒绝率偏高阈值
ZH_FIRST_CAND_LOW = 0.60          # 首选命中率偏低阈值
ZH_PAGE_RATE_HIGH = 0.08          # 翻页选词率偏高阈值

# 防爆内存上限（适用于 10GB+ 极端规模）
MAX_COUNTER_KEYS = 200_000
TRIM_COUNTER_KEEP = 100_000
MIN_GAP_MS = 1.0
MAX_GAP_MS = 2000.0
EVENTS_FILE_PATTERN = re.compile(r"(^|/)events_.*\.jsonl$", re.IGNORECASE)
PINYIN_LIKE_PATTERN = re.compile(r"^[a-z']{1,32}$")


def _to_float(val: Any) -> Optional[float]:
    if val is None or isinstance(val, bool):
        return None
    if isinstance(val, (int, float)):
        f = float(val)
        return f if math.isfinite(f) else None
    if isinstance(val, str):
        try:
            f = float(val.strip())
            return f if math.isfinite(f) else None
        except ValueError:
            return None
    return None


def _to_int(val: Any) -> Optional[int]:
    if val is None or isinstance(val, bool):
        return None
    if isinstance(val, int):
        return val
    if isinstance(val, float) and math.isfinite(val):
        return int(val)
    if isinstance(val, str):
        try:
            return int(val.strip())
        except ValueError:
            return None
    return None


def _to_str(val: Any, max_len: int = 128) -> str:
    if val is None:
        return ""
    s = str(val).strip()
    if len(s) > max_len:
        return s[:max_len]
    return s


def _pct(num: int | float, den: int | float, digits: int = 1) -> str:
    if den <= 0:
        return "-"
    return f"{(num * 100.0 / den):.{digits}f}%"


def _fmt_num(val: Optional[float], digits: int = 4) -> str:
    if val is None or not math.isfinite(val):
        return "-"
    return f"{val:+.{digits}f}" if digits >= 3 else f"{val:.{digits}f}"


def _fmt_ms(val: Optional[float]) -> str:
    if val is None or not math.isfinite(val):
        return "-"
    return f"{val:.1f}"


def _escape_md(text: str) -> str:
    """转义 Markdown 表格单元格中的竖线与换行。"""
    return text.replace("\\", "\\\\").replace("|", "\\|").replace("\r", " ").replace("\n", " ")


def _format_ts(ts_ms: Optional[int]) -> str:
    if ts_ms is None or ts_ms <= 0:
        return "未知"
    try:
        dt = datetime.fromtimestamp(ts_ms / 1000.0)
        return dt.strftime("%Y-%m-%d %H:%M:%S")
    except (OSError, OverflowError, ValueError):
        return str(ts_ms)


def _format_bytes(num_bytes: int) -> str:
    value = float(num_bytes)
    for unit in ("B", "KB", "MB", "GB", "TB"):
        if value < 1024.0 or unit == "TB":
            return f"{value:.2f} {unit}" if unit != "B" else f"{int(value)} B"
        value /= 1024.0
    return f"{num_bytes} B"


def _app_label(pkg: str) -> str:
    if not pkg:
        return "(未标注)"
    name = APP_DISPLAY_NAMES.get(pkg)
    return f"{name} (`{pkg}`)" if name else f"`{pkg}`"


def _trim_counter(counter: Counter[Any]) -> None:
    """当 Counter 超过阈值时裁剪低频尾部，防止 10GB 极端数据撑爆内存。"""
    if len(counter) <= MAX_COUNTER_KEYS:
        return
    kept = dict(counter.most_common(TRIM_COUNTER_KEEP))
    counter.clear()
    counter.update(kept)


class OnlineMoments:
    """Welford 在线均值与标准差（O(1) 内存）。"""

    __slots__ = ("n", "mean", "m2")

    def __init__(self) -> None:
        self.n: int = 0
        self.mean: float = 0.0
        self.m2: float = 0.0

    def add(self, x: float) -> None:
        self.n += 1
        delta = x - self.mean
        self.mean += delta / self.n
        delta2 = x - self.mean
        self.m2 += delta * delta2

    def get_mean(self) -> Optional[float]:
        return self.mean if self.n > 0 else None

    def get_std(self) -> Optional[float]:
        if self.n < 2:
            return None
        var = max(0.0, self.m2 / (self.n - 1))
        return math.sqrt(var)


class GapHistogram:
    """分段固定桶时间间隔直方图，O(1) 有界内存估算 p50 / p95。

    桶精度设计：
    - [0, 500) ms：步长 2 ms（250 桶）
    - [500, 1000) ms：步长 5 ms（100 桶）
    - [1000, 2000] ms：步长 20 ms（51 桶）
    总计最多 401 桶，稀疏字典存储，毫秒级精度且绝对不爆内存。
    """

    __slots__ = ("count", "total_ms", "buckets")

    def __init__(self) -> None:
        self.count: int = 0
        self.total_ms: float = 0.0
        self.buckets: dict[int, int] = {}

    @staticmethod
    def _bucket_id(ms: float) -> int:
        if ms < 500.0:
            return int(ms // 2.0)
        if ms < 1000.0:
            return 250 + int((ms - 500.0) // 5.0)
        return 350 + min(50, int((ms - 1000.0) // 20.0))

    @staticmethod
    def _bucket_midpoint(bid: int) -> float:
        if bid < 250:
            return bid * 2.0 + 1.0
        if bid < 350:
            return 500.0 + (bid - 250) * 5.0 + 2.5
        return 1000.0 + (bid - 350) * 20.0 + 10.0

    def add(self, ms: float) -> None:
        if ms < MIN_GAP_MS or ms > MAX_GAP_MS:
            return
        bid = self._bucket_id(ms)
        self.buckets[bid] = self.buckets.get(bid, 0) + 1
        self.count += 1
        self.total_ms += ms

    def percentile(self, q: float) -> Optional[float]:
        if self.count <= 0:
            return None
        target = self.count * q
        cumulative = 0
        for bid in sorted(self.buckets):
            cumulative += self.buckets[bid]
            if cumulative >= target:
                return self._bucket_midpoint(bid)
        return self._bucket_midpoint(max(self.buckets))

    def mean(self) -> Optional[float]:
        if self.count <= 0:
            return None
        return self.total_ms / self.count


@dataclass
class LetterStats:
    hits: int = 0
    dx: OnlineMoments = field(default_factory=OnlineMoments)
    dy: OnlineMoments = field(default_factory=OnlineMoments)
    next_delete: int = 0

    def direction_hint(self, threshold: float = OFFSET_HINT_THRESHOLD) -> str:
        mx = self.dx.get_mean()
        my = self.dy.get_mean()
        if mx is None and my is None:
            return "无坐标"
        parts: list[str] = []
        if mx is not None:
            if mx <= -threshold:
                parts.append("偏左")
            elif mx >= threshold:
                parts.append("偏右")
        if my is not None:
            if my <= -threshold:
                parts.append("偏上")
            elif my >= threshold:
                parts.append("偏下")
        return "、".join(parts) if parts else "居中"


@dataclass
class EnRuleStats:
    auto_commit: int = 0
    undo_autocorrect: int = 0
    join_guard_revert: int = 0
    pick_raw_lock: int = 0
    pick_correction: int = 0
    pick_completion: int = 0
    pick_next_word: int = 0
    other_actions: int = 0


@dataclass
class AppStats:
    keys: int = 0
    deletes: int = 0
    zh_picks: int = 0
    zh_first_picks: int = 0
    zh_corr_accepted: int = 0
    zh_corr_rejected: int = 0
    zh_corr_retype: int = 0
    en_auto_commit: int = 0
    en_undo: int = 0
    en_raw_lock: int = 0
    session_ends: int = 0


@dataclass
class PinyinWrongStats:
    total: int = 0
    revision_retype: int = 0
    rejected_keep_raw: int = 0
    accepted: int = 0
    right_examples: Counter[str] = field(default_factory=Counter)


class StreamingAnalyzer:
    """流式聚合器：单遍扫描全部 JSONL 行，绝不缓存原始事件。"""

    def __init__(self, top_n: int = 30) -> None:
        self.top_n = top_n
        self.files_scanned: list[tuple[str, int]] = []
        self.total_lines: int = 0
        self.blank_lines: int = 0
        self.valid_events: int = 0
        self.corrupt_lines: int = 0
        self.event_type_counts: Counter[str] = Counter()
        self.mode_counts: Counter[str] = Counter()
        self.orient_counts: Counter[str] = Counter()
        self.schema_counts: Counter[str] = Counter()

        self.min_ts: Optional[int] = None
        self.max_ts: Optional[int] = None
        self.last_sid: Optional[int] = None
        self.sid_switches: int = 0

        # 布局元数据摘要
        self.layout_snapshots: int = 0
        self.latest_layouts: dict[str, dict[str, Any]] = {}

        # 按 26 字母统计
        self.letters: dict[str, LetterStats] = {ch: LetterStats() for ch in ALPHABET}

        # 按字母按键对统计
        self.bigram_gaps: dict[str, GapHistogram] = {}
        self.hand_pattern_gaps: dict[str, GapHistogram] = {
            "双手交替": GapHistogram(),
            "同手连击": GapHistogram(),
            "同键双击": GapHistogram(),
        }
        self.ptr_pattern_gaps: dict[str, GapHistogram] = {
            "不同指针交替": GapHistogram(),
            "同指针连续": GapHistogram(),
            "同键连按": GapHistogram(),
        }

        # 上一按键跟踪（同会话内使用，防止跨会话误配对）
        self._prev_letter: Optional[str] = None
        self._prev_letter_sid: Optional[int] = None
        self._prev_letter_orient: str = ""
        self._prev_letter_up: Optional[int] = None
        self._prev_letter_ptr: Optional[int] = None
        self._pending_letter_for_bs: Optional[str] = None
        self._pending_letter_sid: Optional[int] = None

        # 退格事件辅助计数
        self.delete_events: int = 0
        self.delete_reasons: Counter[str] = Counter()
        self.delete_key_only_fallback: int = 0
        self.last_delete_was_key_ev_sid: Optional[int] = None
        self.last_delete_key_up: Optional[int] = None
        self.zh_delete_removed_counter: Counter[str] = Counter()
        self.en_undo_delete_events: int = 0

        # 中文选词统计
        self.zh_picks_total: int = 0
        self.zh_idx_buckets: Counter[str] = Counter()  # 1, 2, 3, 4+
        self.zh_page_picks: int = 0
        self.zh_pick_sources: Counter[str] = Counter()
        self.zh_pick_corr_count: int = 0

        # 中文纠错统计
        self.zh_corr_actions: Counter[str] = Counter()
        self.zh_wrong_pinyin: dict[str, PinyinWrongStats] = {}

        # 英文纠错统计
        self.en_rules: dict[str, EnRuleStats] = {r: EnRuleStats() for r in KNOWN_EN_RULES}
        self.en_actions: Counter[str] = Counter()
        self.en_outcomes: Counter[str] = Counter()
        self.en_seps: Counter[str] = Counter()
        self.en_wait_ms: GapHistogram = GapHistogram()
        self.en_undone_words: Counter[tuple[str, str, str]] = Counter()
        self.en_raw_lock_words: Counter[str] = Counter()

        # 分应用统计
        self.apps: dict[str, AppStats] = defaultdict(AppStats)

        # 上屏与会话摘要
        self.commit_origins: Counter[str] = Counter()
        self.double_space_count: int = 0
        self.double_space_gaps: GapHistogram = GapHistogram()
        self.double_space_results: Counter[str] = Counter()
        self.session_end_count: int = 0
        self.session_duration_sum_ms: float = 0.0
        self.session_duration_n: int = 0
        self.session_keys_sum: int = 0

        # 外部元信息（如 zip 内 meta.json）
        self.meta_json: Optional[dict[str, Any]] = None

    def _reset_prev_letter_context(self) -> None:
        self._prev_letter = None
        self._prev_letter_sid = None
        self._prev_letter_orient = ""
        self._prev_letter_up = None
        self._prev_letter_ptr = None
        self._pending_letter_for_bs = None
        self._pending_letter_sid = None

    def _record_delete_attribution(self, sid: Optional[int], pkg: str, reason: str, is_key_ev: bool, up: Optional[int]) -> None:
        """统一处理退格对前一字母和应用的归因，避免 key(delete) 与 delete 事件双重计数。"""
        if is_key_ev:
            # 记录最近一次退格键事件，若紧接着出现 e=="delete" 则不重复计入退格总数
            self.last_delete_was_key_ev_sid = sid
            self.last_delete_key_up = up
            if self._pending_letter_for_bs is not None and sid == self._pending_letter_sid:
                self.letters[self._pending_letter_for_bs].next_delete += 1
                self._pending_letter_for_bs = None
            return

        # 处理 e=="delete" 事件
        self.delete_events += 1
        self.delete_reasons[reason or "edit"] += 1
        self.apps[pkg].deletes += 1

        if self._pending_letter_for_bs is not None and sid == self._pending_letter_sid:
            # 如果前面没有紧贴着一个 key(delete) 把它消费掉，就这里计入
            self.letters[self._pending_letter_for_bs].next_delete += 1
            self._pending_letter_for_bs = None

    def process_line(self, raw_line: str) -> None:
        self.total_lines += 1
        line = raw_line.strip()
        if not line:
            self.blank_lines += 1
            return

        try:
            ev = json.loads(line)
        except json.JSONDecodeError:
            self.corrupt_lines += 1
            return

        if not isinstance(ev, dict):
            self.corrupt_lines += 1
            return

        self.valid_events += 1

        # 公共头解析
        ev_type = _to_str(ev.get("e"), 48) or "(unknown)"
        self.event_type_counts[ev_type] += 1

        ts = _to_int(ev.get("ts"))
        if ts is not None and ts > 0:
            if self.min_ts is None or ts < self.min_ts:
                self.min_ts = ts
            if self.max_ts is None or ts > self.max_ts:
                self.max_ts = ts

        up = _to_int(ev.get("up"))
        sid = _to_int(ev.get("sid"))
        if sid is not None and sid != self.last_sid:
            self.last_sid = sid
            self.sid_switches += 1
            self._reset_prev_letter_context()

        pkg = _to_str(ev.get("pkg"), 96)
        mode = _to_str(ev.get("mode"), 24)
        orient = _to_str(ev.get("orient"), 24)
        schema = _to_str(ev.get("schema"), 48)

        if mode:
            self.mode_counts[mode] += 1
        if orient:
            self.orient_counts[orient] += 1
        if schema:
            self.schema_counts[schema] += 1

        # 分发具体事件处理
        if ev_type == "layout":
            self._handle_layout(ev, orient)
        elif ev_type == "key":
            self._handle_key(ev, sid, up, pkg, orient)
        elif ev_type == "delete":
            self._handle_delete(ev, sid, up, pkg, mode)
        elif ev_type == "zh_pick":
            self._handle_zh_pick(ev, pkg)
        elif ev_type == "zh_correct":
            self._handle_zh_correct(ev, pkg)
        elif ev_type == "en_event":
            self._handle_en_event(ev, pkg)
        elif ev_type == "commit":
            self._handle_commit(ev)
        elif ev_type == "session_end":
            self._handle_session_end(ev, pkg)

        # 周期性防护：避免极端 10GB 场景字典无限膨胀
        if self.valid_events % 250_000 == 0:
            _trim_counter(self.zh_delete_removed_counter)
            _trim_counter(self.en_undone_words)
            _trim_counter(self.en_raw_lock_words)
            if len(self.zh_wrong_pinyin) > MAX_COUNTER_KEYS:
                keep_items = sorted(
                    self.zh_wrong_pinyin.items(),
                    key=lambda kv: kv[1].total,
                    reverse=True,
                )[:TRIM_COUNTER_KEEP]
                self.zh_wrong_pinyin = dict(keep_items)

    def _handle_layout(self, ev: dict[str, Any], orient: str) -> None:
        self.layout_snapshots += 1
        key = orient or _to_str(ev.get("orient"), 24) or "default"
        self.latest_layouts[key] = {
            "layoutId": _to_str(ev.get("layoutId"), 48),
            "widthPx": _to_int(ev.get("widthPx")),
            "heightPx": _to_int(ev.get("heightPx")),
            "pitchX": _to_float(ev.get("pitchX")),
            "pitchY": _to_float(ev.get("pitchY")),
            "densityDpi": _to_int(ev.get("densityDpi")),
        }

    def _handle_key(self, ev: dict[str, Any], sid: Optional[int], up: Optional[int], pkg: str, orient: str) -> None:
        k_raw = _to_str(ev.get("k"), 32)
        k_lower = k_raw.lower()
        self.apps[pkg].keys += 1

        if k_lower in ("delete", "backspace", "del"):
            self._record_delete_attribution(sid, pkg, "edit", is_key_ev=True, up=up)
            # 按下退格后打断按键对连续性
            self._prev_letter = None
            self._prev_letter_up = None
            return

        if len(k_lower) == 1 and k_lower in ALPHABET_SET:
            st = self.letters[k_lower]
            st.hits += 1
            dx = _to_float(ev.get("dx"))
            dy = _to_float(ev.get("dy"))
            # 过滤掉极端脏坐标（如物理按键或越界异常）
            if dx is not None and abs(dx) <= 5.0:
                st.dx.add(dx)
            if dy is not None and abs(dy) <= 5.0:
                st.dy.add(dy)

            # 字母按键对时间间隔
            ptr = _to_int(ev.get("ptr"))
            gap_ms = _to_float(ev.get("gapMs"))
            if (gap_ms is None or gap_ms <= 0.0) and (
                up is not None and self._prev_letter_up is not None and up > self._prev_letter_up
            ):
                gap_ms = float(up - self._prev_letter_up)

            if (
                self._prev_letter is not None
                and sid == self._prev_letter_sid
                and (not orient or not self._prev_letter_orient or orient == self._prev_letter_orient)
                and gap_ms is not None
                and MIN_GAP_MS <= gap_ms <= MAX_GAP_MS
            ):
                pair = self._prev_letter + k_lower
                hist = self.bigram_gaps.get(pair)
                if hist is None:
                    hist = GapHistogram()
                    self.bigram_gaps[pair] = hist
                hist.add(gap_ms)

                # 基于左右手键盘分区
                if self._prev_letter == k_lower:
                    self.hand_pattern_gaps["同键双击"].add(gap_ms)
                elif (
                    (self._prev_letter in LEFT_HAND_KEYS and k_lower in RIGHT_HAND_KEYS)
                    or (self._prev_letter in RIGHT_HAND_KEYS and k_lower in LEFT_HAND_KEYS)
                ):
                    self.hand_pattern_gaps["双手交替"].add(gap_ms)
                else:
                    self.hand_pattern_gaps["同手连击"].add(gap_ms)

                # 基于物理触控指针 id
                if ptr is not None and self._prev_letter_ptr is not None:
                    if self._prev_letter == k_lower:
                        self.ptr_pattern_gaps["同键连按"].add(gap_ms)
                    elif ptr != self._prev_letter_ptr:
                        self.ptr_pattern_gaps["不同指针交替"].add(gap_ms)
                    else:
                        self.ptr_pattern_gaps["同指针连续"].add(gap_ms)

            self._prev_letter = k_lower
            self._prev_letter_sid = sid
            self._prev_letter_orient = orient
            self._prev_letter_up = up
            self._prev_letter_ptr = ptr
            self._pending_letter_for_bs = k_lower
            self._pending_letter_sid = sid
        else:
            # 非字母按键（space/enter/标点等）打断字母对连续性和紧跟退格归因
            self._prev_letter = None
            self._prev_letter_up = None
            self._prev_letter_ptr = None
            self._pending_letter_for_bs = None

    def _handle_delete(self, ev: dict[str, Any], sid: Optional[int], up: Optional[int], pkg: str, mode: str) -> None:
        reason = _to_str(ev.get("reason"), 48) or "edit"
        self._record_delete_attribution(sid, pkg, reason, is_key_ev=False, up=up)
        if reason == "undo_en_autocorrect":
            self.en_undo_delete_events += 1
        removed = _to_str(ev.get("removed"), 48).lower()
        if mode == "zh" and removed and PINYIN_LIKE_PATTERN.match(removed):
            self.zh_delete_removed_counter[removed] += 1
        # 删除中断字母连续配对
        self._prev_letter = None
        self._prev_letter_up = None

    def _handle_zh_pick(self, ev: dict[str, Any], pkg: str) -> None:
        self.zh_picks_total += 1
        app = self.apps[pkg]
        app.zh_picks += 1

        idx = _to_int(ev.get("pickedIdx"))
        if idx is None or idx < 0:
            self.zh_idx_buckets["未知"] += 1
        elif idx == 0:
            self.zh_idx_buckets["第 1 格"] += 1
            app.zh_first_picks += 1
        elif idx == 1:
            self.zh_idx_buckets["第 2 格"] += 1
        elif idx == 2:
            self.zh_idx_buckets["第 3 格"] += 1
        else:
            self.zh_idx_buckets["第 4+ 格"] += 1

        source = _to_str(ev.get("source"), 32) or "unknown"
        self.zh_pick_sources[source] += 1

        has_prev_page = bool(ev.get("hasPrevPage"))
        page_idx = _to_int(ev.get("pageIdx")) or 0
        if has_prev_page or page_idx > 0 or source == "expanded_page":
            self.zh_page_picks += 1

        if bool(ev.get("isCorrection")):
            self.zh_pick_corr_count += 1

    def _handle_zh_correct(self, ev: dict[str, Any], pkg: str) -> None:
        action = _to_str(ev.get("action"), 48) or "unknown"
        self.zh_corr_actions[action] += 1
        app = self.apps[pkg]

        if action in ("accepted_primary", "accepted_secondary"):
            app.zh_corr_accepted += 1
        elif action == "rejected_keep_raw":
            app.zh_corr_rejected += 1
        elif action == "revision_retype":
            app.zh_corr_retype += 1

        wrong_code = _to_str(ev.get("wrongCode"), 48).lower()
        if wrong_code:
            ws = self.zh_wrong_pinyin.get(wrong_code)
            if ws is None:
                ws = PinyinWrongStats()
                self.zh_wrong_pinyin[wrong_code] = ws
            ws.total += 1
            if action == "revision_retype":
                ws.revision_retype += 1
            elif action == "rejected_keep_raw":
                ws.rejected_keep_raw += 1
            elif action in ("accepted_primary", "accepted_secondary"):
                ws.accepted += 1
            right_text = _to_str(ev.get("rightText"), 32)
            if right_text and len(ws.right_examples) < 8:
                ws.right_examples[right_text] += 1

    def _handle_en_event(self, ev: dict[str, Any], pkg: str) -> None:
        action = _to_str(ev.get("action"), 48) or "unknown"
        rule = _to_str(ev.get("rule"), 48).upper() or "(未标注规则)"
        self.en_actions[action] += 1

        rs = self.en_rules.get(rule)
        if rs is None:
            rs = EnRuleStats()
            self.en_rules[rule] = rs

        app = self.apps[pkg]
        if action == "auto_commit":
            rs.auto_commit += 1
            app.en_auto_commit += 1
        elif action == "undo_autocorrect":
            rs.undo_autocorrect += 1
            app.en_undo += 1
            raw = _to_str(ev.get("raw"), 48)
            target = _to_str(ev.get("target"), 48)
            if raw or target:
                self.en_undone_words[(raw, target, rule)] += 1
        elif action == "join_guard_revert":
            rs.join_guard_revert += 1
        elif action == "pick_raw_lock":
            rs.pick_raw_lock += 1
            app.en_raw_lock += 1
            raw = _to_str(ev.get("raw"), 48)
            if raw:
                self.en_raw_lock_words[raw] += 1
        elif action == "pick_correction":
            rs.pick_correction += 1
        elif action == "pick_completion":
            rs.pick_completion += 1
        elif action == "pick_next_word":
            rs.pick_next_word += 1
        else:
            rs.other_actions += 1

        outcome = _to_str(ev.get("outcome"), 24)
        if outcome:
            self.en_outcomes[outcome] += 1

        sep = ev.get("sep")
        if sep is not None and isinstance(sep, str):
            sep_label = "空格" if sep == " " else repr(sep) if sep in ("\n", "\t") else sep
            if len(sep_label) <= 12:
                self.en_seps[sep_label] += 1

        wait_ms = _to_float(ev.get("waitMs"))
        if wait_ms is not None and 0.0 < wait_ms <= MAX_GAP_MS:
            self.en_wait_ms.add(wait_ms)

    def _handle_commit(self, ev: dict[str, Any]) -> None:
        origin = _to_str(ev.get("origin"), 32) or "unknown"
        self.commit_origins[origin] += 1
        ds = ev.get("doubleSpace")
        if ds or origin == "double_space":
            self.double_space_count += 1
            if isinstance(ds, dict):
                gap = _to_float(ds.get("gapMs") if "gapMs" in ds else ds.get("gap"))
                if gap is not None and gap > 0:
                    self.double_space_gaps.add(gap)
                res = _to_str(ds.get("result") if "result" in ds else ds.get("text"), 8)
                if res:
                    self.double_space_results[res] += 1

    def _handle_session_end(self, ev: dict[str, Any], pkg: str) -> None:
        self.session_end_count += 1
        self.apps[pkg].session_ends += 1
        dur = _to_float(ev.get("durationMs") if "durationMs" in ev else ev.get("duration"))
        if dur is not None and dur >= 0:
            self.session_duration_sum_ms += dur
            self.session_duration_n += 1
        keys = _to_int(ev.get("keys") if "keys" in ev else ev.get("keyCount"))
        if keys is not None and keys >= 0:
            self.session_keys_sum += keys


def _iter_source_streams(input_path: Path) -> Iterator[tuple[str, int, TextIO, Optional[dict[str, Any]]]]:
    """逐个产出来自 zip / 目录 / 单文件的文本流（绝不一次性读入内存）。"""
    if input_path.is_file() and input_path.suffix.lower() == ".zip":
        with zipfile.ZipFile(input_path, "r") as zf:
            meta: Optional[dict[str, Any]] = None
            names = sorted(zf.namelist())
            for name in names:
                norm = name.replace("\\", "/")
                if norm.lower() == "meta.json" or norm.lower().endswith("/meta.json"):
                    try:
                        with zf.open(name, "r") as mf:
                            parsed = json.loads(mf.read().decode("utf-8-sig", errors="replace"))
                            if isinstance(parsed, dict):
                                meta = parsed
                    except (OSError, json.JSONDecodeError, KeyError):
                        pass
                    break

            event_infos = [
                info
                for info in zf.infolist()
                if not info.is_dir() and EVENTS_FILE_PATTERN.search(info.filename.replace("\\", "/"))
            ]
            event_infos.sort(key=lambda i: i.filename)

            for info in event_infos:
                with zf.open(info, "r") as raw_fp:
                    with io.TextIOWrapper(raw_fp, encoding="utf-8-sig", errors="replace", newline="") as text_fp:
                        yield info.filename.replace("\\", "/"), info.file_size, text_fp, meta
        return

    if input_path.is_dir():
        meta: Optional[dict[str, Any]] = None
        meta_path = input_path / "meta.json"
        if meta_path.is_file():
            try:
                parsed = json.loads(meta_path.read_text(encoding="utf-8-sig", errors="replace"))
                if isinstance(parsed, dict):
                    meta = parsed
            except (OSError, json.JSONDecodeError):
                pass

        events_dir = input_path / "events"
        candidates: list[Path] = []
        if events_dir.is_dir():
            candidates = sorted(p for p in events_dir.iterdir() if p.is_file() and p.name.lower().startswith("events_") and p.suffix.lower() == ".jsonl")
        if not candidates:
            candidates = sorted(p for p in input_path.rglob("events_*.jsonl") if p.is_file())
        if not candidates:
            # 兜底：若用户传入了普通 jsonl 目录，扫描其直接子文件
            candidates = sorted(p for p in input_path.glob("*.jsonl") if p.is_file())

        for p in candidates:
            size = p.stat().st_size
            with p.open("r", encoding="utf-8-sig", errors="replace", newline="") as text_fp:
                yield str(p.relative_to(input_path)).replace("\\", "/"), size, text_fp, meta
        return

    if input_path.is_file():
        size = input_path.stat().st_size
        with input_path.open("r", encoding="utf-8-sig", errors="replace", newline="") as text_fp:
            yield input_path.name, size, text_fp, None
        return

    raise FileNotFoundError(f"输入路径不存在或不可读：{input_path}")


def _build_recommendations(a: StreamingAnalyzer) -> list[str]:
    """根据真实统计结果生成可执行的调参方向建议。"""
    tips: list[str] = []

    # 1. 按排按键 Y 偏移检测
    for row_name, letters in ROW_GROUPS:
        sum_y = 0.0
        n_y = 0
        sum_x = 0.0
        n_x = 0
        for ch in letters:
            st = a.letters[ch]
            if st.dy.n > 0:
                sum_y += st.dy.mean * st.dy.n
                n_y += st.dy.n
            if st.dx.n > 0:
                sum_x += st.dx.mean * st.dx.n
                n_x += st.dx.n
        if n_y >= 20:
            avg_y = sum_y / n_y
            if avg_y > ROW_Y_ADVICE_THRESHOLD:
                tips.append(
                    f"**键排纵向偏移（{row_name}）**：平均 `meanDy = {avg_y:+.4f}`（偏下超过 `+{ROW_Y_ADVICE_THRESHOLD:.2f}` 键高，样本 {n_y}），"
                    "建议考虑微调该排或全局的 Y 轴中心偏移（向下微移命中区 / 调整键高间距），以减少上排误触。"
                )
            elif avg_y < -ROW_Y_ADVICE_THRESHOLD:
                tips.append(
                    f"**键排纵向偏移（{row_name}）**：平均 `meanDy = {avg_y:+.4f}`（偏上超过 `-{ROW_Y_ADVICE_THRESHOLD:.2f}` 键高，样本 {n_y}），"
                    "建议考虑适当上移该排命中区中心或微调行距。"
                )
        if n_x >= 20:
            avg_x = sum_x / n_x
            if abs(avg_x) > ROW_Y_ADVICE_THRESHOLD:
                dir_txt = "偏右" if avg_x > 0 else "偏左"
                tips.append(
                    f"**键排横向偏移（{row_name}）**：平均 `meanDx = {avg_x:+.4f}`（整体{dir_txt}，样本 {n_x}），"
                    "可能与单手握持或拇指弧度有关，可配合个人偏移表检查是否需要轻微水平补偿。"
                )

    # 2. 单键显著偏移与高退格率
    shifted_keys: list[str] = []
    noisy_keys: list[str] = []
    bs_hot_keys: list[str] = []
    for ch in ALPHABET:
        st = a.letters[ch]
        mx = st.dx.get_mean()
        my = st.dy.get_mean()
        sx = st.dx.get_std()
        sy = st.dy.get_std()
        if (st.dx.n >= 20 and mx is not None and abs(mx) >= KEY_ADVICE_THRESHOLD) or (
            st.dy.n >= 20 and my is not None and abs(my) >= KEY_ADVICE_THRESHOLD
        ):
            shifted_keys.append(
                f"`{ch}`(dx={_fmt_num(mx, 3)}, dy={_fmt_num(my, 3)})"
            )
        if (sx is not None and sx >= KEY_STD_ADVICE_THRESHOLD and st.dx.n >= 20) or (
            sy is not None and sy >= KEY_STD_ADVICE_THRESHOLD and st.dy.n >= 20
        ):
            noisy_keys.append(
                f"`{ch}`(stdDx={_fmt_num(sx, 3)}, stdDy={_fmt_num(sy, 3)})"
            )
        if st.hits >= 20 and (st.next_delete / st.hits) >= KEY_BS_RATE_ADVICE:
            bs_hot_keys.append(f"`{ch}`({_pct(st.next_delete, st.hits)})")

    if shifted_keys:
        tips.append(
            f"**显著偏移单键（|偏移| ≥ {KEY_ADVICE_THRESHOLD:.2f}，样本 ≥ 20）**：{', '.join(shifted_keys[:10])}。"
            "建议重点核对 `PersonalOffsets` 中这些键的中心补偿值。"
        )
    if noisy_keys:
        tips.append(
            f"**落点离散度偏大单键（标准差 ≥ {KEY_STD_ADVICE_THRESHOLD:.2f}）**：{', '.join(noisy_keys[:10])}。"
            "落点分散时不宜大幅平移中心，更建议依靠邻键语言模型先验与动态容错半径吸收误差。"
        )
    if bs_hot_keys:
        tips.append(
            f"**高频紧跟退格按键（退格率 ≥ {KEY_BS_RATE_ADVICE * 100:.0f}%）**：{', '.join(bs_hot_keys[:10])}。"
            "这些键最容易触发误按，建议对照其相邻按键的命中边界与偏置方向。"
        )

    # 3. 英文纠错规则撤回率检测
    for rule_name in list(a.en_rules.keys()):
        rs = a.en_rules[rule_name]
        if rs.auto_commit <= 0:
            continue
        undo_rate = rs.undo_autocorrect / rs.auto_commit
        if undo_rate > EN_RULE_UNDO_ADVICE:
            if rs.auto_commit >= 5:
                tips.append(
                    f"**英文纠错规则 `{rule_name}` 撤回率偏高**：`{rs.undo_autocorrect}/{rs.auto_commit}`（{_pct(rs.undo_autocorrect, rs.auto_commit)} > `15%`），"
                    "建议收紧该规则的触发阈值、提高词频/置信度门槛，或检查高频被撤回词是否应加入保留名单。"
                )
            else:
                tips.append(
                    f"**英文纠错规则 `{rule_name}` 需继续观察**：当前撤回率为 {_pct(rs.undo_autocorrect, rs.auto_commit)}（`{rs.undo_autocorrect}/{rs.auto_commit}`），"
                    "但样本量不足 5 次，暂不建议激进收紧，积累更多样本后再评估。"
                )
        if rs.pick_raw_lock >= 5 and rs.pick_raw_lock >= rs.auto_commit * 0.3:
            tips.append(
                f"**英文原词锁定偏多（`{rule_name}`）**：点原词锁定 `{rs.pick_raw_lock}` 次（对比自动纠错 `{rs.auto_commit}` 次），"
                "提示可能有常用专有名词/缩写被频繁误纠，建议关注 Top 原词锁定列表。"
            )

    # 4. 中文选词与纠错建议
    if a.zh_picks_total >= 30:
        first_rate = a.zh_idx_buckets.get("第 1 格", 0) / a.zh_picks_total
        page_rate = a.zh_page_picks / a.zh_picks_total
        if first_rate < ZH_FIRST_CAND_LOW:
            tips.append(
                f"**中文首选率偏低**：第 1 格占比 {_pct(a.zh_idx_buckets.get('第 1 格', 0), a.zh_picks_total)}（低于 `{ZH_FIRST_CAND_LOW * 100:.0f}%`），"
                "建议检查常用词的个人词频/n-gram 权重以及是否常因简拼/误触导致目标词排在靠后位置。"
            )
        if page_rate > ZH_PAGE_RATE_HIGH:
            tips.append(
                f"**中文翻页选词偏高**：翻页占比 {_pct(a.zh_page_picks, a.zh_picks_total)}（高于 `{ZH_PAGE_RATE_HIGH * 100:.0f}%`），"
                "建议梳理高频长词与自造词，评估候选排序权重或提升词库覆盖。"
            )

    zh_acc = a.zh_corr_actions.get("accepted_primary", 0) + a.zh_corr_actions.get("accepted_secondary", 0)
    zh_rej = a.zh_corr_actions.get("rejected_keep_raw", 0)
    if zh_acc + zh_rej >= 10 and (zh_rej / (zh_acc + zh_rej)) > ZH_CORR_REJECT_ADVICE:
        tips.append(
            f"**中文纠错拒绝率偏高**：`{zh_rej}/{zh_acc + zh_rej}`（{_pct(zh_rej, zh_acc + zh_rej)} > `{ZH_CORR_REJECT_ADVICE * 100:.0f}%`），"
            "建议适度下调中文纠错的候选提升权重，避免把你原本想打的正确拼音误改。"
        )
    zh_retype = a.zh_corr_actions.get("revision_retype", 0)
    if zh_retype >= 5 and a.zh_wrong_pinyin:
        top_retype = sorted(a.zh_wrong_pinyin.items(), key=lambda kv: kv[1].revision_retype, reverse=True)
        hot = [f"`{code}`({st.revision_retype}次)" for code, st in top_retype[:5] if st.revision_retype > 0]
        if hot:
            tips.append(
                f"**高频回删重打拼音**：{', '.join(hot)}。"
                "建议检查是否由相邻字母误触或固定按键习惯引起，可考虑纳入个人纠错先验。"
            )

    # 5. 按键节奏对比
    alt_p50 = a.hand_pattern_gaps["双手交替"].percentile(0.50)
    same_p50 = a.hand_pattern_gaps["同手连击"].percentile(0.50)
    if (
        a.hand_pattern_gaps["双手交替"].count >= 20
        and a.hand_pattern_gaps["同手连击"].count >= 20
        and alt_p50 is not None
        and same_p50 is not None
        and same_p50 > alt_p50 * 1.35
    ):
        tips.append(
            f"**按键节奏差异**：同手连击 `p50 = {same_p50:.1f} ms` 明显慢于双手交替 `p50 = {alt_p50:.1f} ms`（超过 35%），"
            "说明高速输入主要受益于双指交替，可重点优化高频同手慢组合的防误触与双击阈值。"
        )

    # 6. 分应用差异
    total_keys = sum(st.keys for st in a.apps.values())
    total_bs = sum(st.deletes for st in a.apps.values())
    if total_keys >= 100:
        global_bs_rate = total_bs / total_keys
        high_err_apps: list[str] = []
        for pkg, st in sorted(a.apps.items(), key=lambda kv: kv[1].keys, reverse=True):
            if st.keys >= 50:
                rate = st.deletes / st.keys
                if rate >= global_bs_rate + 0.05:
                    high_err_apps.append(f"{_app_label(pkg)}（退格率 {_pct(st.deletes, st.keys)}）")
        if high_err_apps:
            tips.append(
                f"**分应用误触差异**：以下应用退格率明显高于全局均值（{_pct(total_bs, total_keys)}）："
                f"{'、'.join(high_err_apps[:5])}。如为 AI 对话或浏览器，可重点检查英文技术词与混合输入的纠错策略。"
            )

    if not tips:
        tips.append(
            "当前样本未触发明显异常调参阈值（键排 Y 偏移 ≤ `0.06`、英文规则撤回率 ≤ `15%`、中文选词与拒绝率在合理范围内）。"
            "建议继续累积真实使用数据后再做精细微调。"
        )

    return tips


def render_markdown_report(a: StreamingAnalyzer, input_path: Path, elapsed_sec: float) -> str:
    """生成可直接粘贴给 AI 的简体中文 Markdown 分析报告。"""
    lines: list[str] = []
    now_str = datetime.now().strftime("%Y-%m-%d %H:%M:%S")
    total_bytes = sum(sz for _, sz in a.files_scanned)

    lines.append("# 个人打字习惯离线分析报告")
    lines.append("")
    lines.append(f"- **生成时间**：{now_str}")
    lines.append(f"- **分析输入**：`{input_path}`")
    lines.append(f"- **扫描文件数**：{len(a.files_scanned)} 个（原始体积约 {_format_bytes(total_bytes)}）")
    lines.append(f"- **解析耗时**：{elapsed_sec:.2f} 秒")
    lines.append(f"- **总行数 / 有效事件 / 空行 / 跳过损坏行**：`{a.total_lines:,}` / `{a.valid_events:,}` / `{a.blank_lines:,}` / `{a.corrupt_lines:,}`")
    lines.append(f"- **事件时间范围**：{_format_ts(a.min_ts)} ～ {_format_ts(a.max_ts)}")
    if a.sid_switches > 0:
        lines.append(f"- **会话切换次数（`sid` 变化）**：{a.sid_switches:,} 次（`session_end` 记录 {a.session_end_count:,} 次）")
    if a.mode_counts:
        mode_summary = "、".join(f"`{k}`: {v:,}" for k, v in a.mode_counts.most_common())
        lines.append(f"- **输入模式分布**：{mode_summary}")
    if a.orient_counts:
        orient_summary = "、".join(f"`{k}`: {v:,}" for k, v in a.orient_counts.most_common())
        lines.append(f"- **屏幕方向分布**：{orient_summary}")
    if a.schema_counts:
        schema_summary = "、".join(f"`{k}`: {v:,}" for k, v in a.schema_counts.most_common(5))
        lines.append(f"- **Rime 方案分布**：{schema_summary}")
    lines.append("")

    # meta.json 摘要（如果来自导出的 zip 分析包）
    if a.meta_json:
        lines.append("## 0. 导出包元信息（`meta.json`）")
        lines.append("")
        meta_items = [
            ("设备型号", a.meta_json.get("deviceModel") or a.meta_json.get("device")),
            ("Android API", a.meta_json.get("androidApi") or a.meta_json.get("sdkInt")),
            ("键盘版本", a.meta_json.get("appVersion") or a.meta_json.get("versionName")),
            ("导出时间", a.meta_json.get("exportedAt") or a.meta_json.get("exportTime")),
            ("导出范围", a.meta_json.get("range") or a.meta_json.get("scope")),
            ("队列丢弃计数 (`droppedEvents`)", a.meta_json.get("droppedEvents")),
        ]
        shown = False
        for label, val in meta_items:
            if val is not None and val != "":
                lines.append(f"- **{label}**：`{val}`")
                shown = True
        if not shown:
            lines.append("- 已读取 `meta.json`（无额外标准摘要字段）。")
        lines.append("")

    # 事件类型分布
    lines.append("## 1. 事件类型概览")
    lines.append("")
    if a.event_type_counts:
        lines.append("| 事件类型 (`e`) | 数量 | 占比 |")
        lines.append("| :--- | ---: | ---: |")
        for ev_type, cnt in a.event_type_counts.most_common():
            lines.append(f"| `{_escape_md(ev_type)}` | {cnt:,} | {_pct(cnt, a.valid_events)} |")
    else:
        lines.append("未解析到有效事件。")
    lines.append("")

    if a.latest_layouts:
        lines.append("### 键盘布局快照摘要")
        lines.append("")
        lines.append("| 方向 | 布局 ID | 尺寸 (px) | 键距 pitchX × pitchY | DPI |")
        lines.append("| :--- | :--- | :--- | :--- | ---: |")
        for orient_k, info in sorted(a.latest_layouts.items()):
            w = info.get("widthPx")
            h = info.get("heightPx")
            dim = f"{w}×{h}" if (w and h) else "-"
            px = info.get("pitchX")
            py = info.get("pitchY")
            pitch = f"{px:.1f}×{py:.1f}" if (px is not None and py is not None) else "-"
            dpi = str(info.get("densityDpi")) if info.get("densityDpi") else "-"
            lines.append(f"| `{_escape_md(orient_k)}` | `{_escape_md(info.get('layoutId') or '-')}` | {dim} | {pitch} | {dpi} |")
        lines.append("")

    # 2. 按 26 字母统计
    lines.append("## 2. 26 个字母击键与落点偏移统计")
    lines.append("")
    lines.append("> 坐标归一化说明：`dx < 0` 偏左、`dx > 0` 偏右；`dy < 0` 偏上、`dy > 0` 偏下（单位：相对键宽 / 键高比例）。方向提示阈值：`±0.04`。")
    lines.append("")

    # 按排汇总
    lines.append("### 2.1 键排总体偏移汇总")
    lines.append("")
    lines.append("| 键排 | 总击键数 | 坐标样本数 | 平均 `meanDx` | 平均 `meanDy` | 紧跟退格数 | 紧跟退格率 |")
    lines.append("| :--- | ---: | ---: | ---: | ---: | ---: | ---: |")
    for row_name, letters in ROW_GROUPS:
        row_hits = sum(a.letters[c].hits for c in letters)
        row_bs = sum(a.letters[c].next_delete for c in letters)
        n_x = sum(a.letters[c].dx.n for c in letters)
        n_y = sum(a.letters[c].dy.n for c in letters)
        mx = (sum(a.letters[c].dx.mean * a.letters[c].dx.n for c in letters) / n_x) if n_x > 0 else None
        my = (sum(a.letters[c].dy.mean * a.letters[c].dy.n for c in letters) / n_y) if n_y > 0 else None
        lines.append(
            f"| {row_name} | {row_hits:,} | {max(n_x, n_y):,} | {_fmt_num(mx, 4)} | {_fmt_num(my, 4)} | {row_bs:,} | {_pct(row_bs, row_hits)} |"
        )
    lines.append("")

    # 26 字母明细
    lines.append("### 2.2 各字母详细统计")
    lines.append("")
    lines.append("| 字母 | 键排 | 击键次数 | `meanDx` | `stdDx` | `meanDy` | `stdDy` | 紧跟退格率 | 偏移方向提示 |")
    lines.append("| :---: | :--- | ---: | ---: | ---: | ---: | ---: | ---: | :--- |")
    for ch in ALPHABET:
        st = a.letters[ch]
        row_short = LETTER_TO_ROW[ch].split(" ")[0]
        lines.append(
            f"| `{ch}` | {row_short} | {st.hits:,} | {_fmt_num(st.dx.get_mean(), 4)} | {_fmt_num(st.dx.get_std(), 4)} | "
            f"{_fmt_num(st.dy.get_mean(), 4)} | {_fmt_num(st.dy.get_std(), 4)} | {_pct(st.next_delete, st.hits)} | {st.direction_hint()} |"
        )
    lines.append("")

    # 3. 字母按键对间隔
    lines.append("## 3. 双指交替 / 连续字母按键对间隔统计")
    lines.append("")
    lines.append(f"> 统计口径：仅纳入同一会话 `sid`、同一屏幕方向且间隔在 `{int(MIN_GAP_MS)}–{int(MAX_GAP_MS)} ms` 内的连续字母键对；`p50 / p95` 采用分段固定桶直方图估算，10GB 级数据内存严格有界。")
    lines.append("")

    lines.append("### 3.1 按左右手分区对比")
    lines.append("")
    lines.append("| 组合类型 | 样本数 | 均值 (ms) | `p50` (ms) | `p95` (ms) |")
    lines.append("| :--- | ---: | ---: | ---: | ---: |")
    for label in ("双手交替", "同手连击", "同键双击"):
        h = a.hand_pattern_gaps[label]
        lines.append(f"| {label} | {h.count:,} | {_fmt_ms(h.mean())} | {_fmt_ms(h.percentile(0.50))} | {_fmt_ms(h.percentile(0.95))} |")
    lines.append("")

    if any(h.count > 0 for h in a.ptr_pattern_gaps.values()):
        lines.append("### 3.2 按触控指针 ID (`ptr`) 对比")
        lines.append("")
        lines.append("| 组合类型 | 样本数 | 均值 (ms) | `p50` (ms) | `p95` (ms) |")
        lines.append("| :--- | ---: | ---: | ---: | ---: |")
        for label in ("不同指针交替", "同指针连续", "同键连按"):
            h = a.ptr_pattern_gaps[label]
            lines.append(f"| {label} | {h.count:,} | {_fmt_ms(h.mean())} | {_fmt_ms(h.percentile(0.50))} | {_fmt_ms(h.percentile(0.95))} |")
        lines.append("")

    lines.append("### 3.3 高频字母按键对 Top 25")
    lines.append("")
    if a.bigram_gaps:
        lines.append("| 按键对 | 分区类型 | 次数 | 均值 (ms) | `p50` (ms) | `p95` (ms) |")
        lines.append("| :---: | :--- | ---: | ---: | ---: | ---: |")
        top_pairs = sorted(a.bigram_gaps.items(), key=lambda kv: kv[1].count, reverse=True)[:25]
        for pair, h in top_pairs:
            p1, p2 = pair[0], pair[1]
            if p1 == p2:
                ptype = "同键双击"
            elif (p1 in LEFT_HAND_KEYS and p2 in RIGHT_HAND_KEYS) or (p1 in RIGHT_HAND_KEYS and p2 in LEFT_HAND_KEYS):
                ptype = "双手交替"
            else:
                ptype = "同手连击"
            lines.append(f"| `{pair}` | {ptype} | {h.count:,} | {_fmt_ms(h.mean())} | {_fmt_ms(h.percentile(0.50))} | {_fmt_ms(h.percentile(0.95))} |")
    else:
        lines.append("暂无符合条件的连续字母按键对样本。")
    lines.append("")

    slow_pairs = [
        (pair, h, h.percentile(0.95) or 0.0)
        for pair, h in a.bigram_gaps.items()
        if h.count >= 5
    ]
    if slow_pairs:
        slow_pairs.sort(key=lambda x: x[2], reverse=True)
        lines.append("### 3.4 最慢高频字母按键对 Top 15（次数 ≥ 5，按 `p95` 降序）")
        lines.append("")
        lines.append("| 按键对 | 次数 | `p50` (ms) | `p95` (ms) |")
        lines.append("| :---: | ---: | ---: | ---: |")
        for pair, h, _ in slow_pairs[:15]:
            lines.append(f"| `{pair}` | {h.count:,} | {_fmt_ms(h.percentile(0.50))} | {_fmt_ms(h.percentile(0.95))} |")
        lines.append("")

    # 4. 中文选词与纠错分布
    lines.append("## 4. 中文选词与纠错分布")
    lines.append("")
    lines.append(f"- **中文选词总次数 (`zh_pick`)**：{a.zh_picks_total:,} 次（其中纠错提升命中 {a.zh_pick_corr_count:,} 次，占比 {_pct(a.zh_pick_corr_count, a.zh_picks_total)}）")
    lines.append(f"- **翻页选词次数**：{a.zh_page_picks:,} 次（翻页占比 {_pct(a.zh_page_picks, a.zh_picks_total)}）")
    lines.append("")

    if a.zh_picks_total > 0:
        lines.append("### 4.1 选词格位分布（全局 `pickedIdx`）")
        lines.append("")
        lines.append("| 格位 | 次数 | 占比 |")
        lines.append("| :--- | ---: | ---: |")
        for bucket in ("第 1 格", "第 2 格", "第 3 格", "第 4+ 格", "未知"):
            cnt = a.zh_idx_buckets.get(bucket, 0)
            if cnt > 0 or bucket != "未知":
                lines.append(f"| {bucket} | {cnt:,} | {_pct(cnt, a.zh_picks_total)} |")
        lines.append(f"| *翻页选词（独立叠加指标）* | {a.zh_page_picks:,} | {_pct(a.zh_page_picks, a.zh_picks_total)} |")
        lines.append("")

        if a.zh_pick_sources:
            lines.append("### 4.2 选词触发方式 (`source`)")
            lines.append("")
            lines.append("| 触发方式 | 次数 | 占比 |")
            lines.append("| :--- | ---: | ---: |")
            for src, cnt in a.zh_pick_sources.most_common():
                lines.append(f"| `{_escape_md(src)}` | {cnt:,} | {_pct(cnt, a.zh_picks_total)} |")
            lines.append("")

    lines.append("### 4.3 中文纠错采纳率 / 拒绝率 (`zh_correct`)")
    lines.append("")
    zh_acc_p = a.zh_corr_actions.get("accepted_primary", 0)
    zh_acc_s = a.zh_corr_actions.get("accepted_secondary", 0)
    zh_acc = zh_acc_p + zh_acc_s
    zh_rej = a.zh_corr_actions.get("rejected_keep_raw", 0)
    zh_rev = a.zh_corr_actions.get("revision_retype", 0)
    zh_decided = zh_acc + zh_rej
    zh_corr_total = sum(a.zh_corr_actions.values())
    if zh_corr_total > 0:
        lines.append(f"- **中文纠错事件总数**：{zh_corr_total:,} 次")
        lines.append(f"- **采纳率**（`accepted_primary + accepted_secondary` / 明确决断次数）：{_pct(zh_acc, zh_decided)}（{zh_acc:,} / {zh_decided:,}）")
        lines.append(f"- **拒绝率**（`rejected_keep_raw` / 明确决断次数）：{_pct(zh_rej, zh_decided)}（{zh_rej:,} / {zh_decided:,}）")
        lines.append(f"- **回删重打次数 (`revision_retype`)**：{zh_rev:,} 次")
        lines.append("")
        lines.append("| 动作 (`action`) | 次数 | 占比 |")
        lines.append("| :--- | ---: | ---: |")
        for act, cnt in a.zh_corr_actions.most_common():
            lines.append(f"| `{_escape_md(act)}` | {cnt:,} | {_pct(cnt, zh_corr_total)} |")
    else:
        lines.append("暂无 `zh_correct` 事件记录。")
    lines.append("")

    lines.append(f"### 4.4 最常出错又回删的拼音 Top {a.top_n}")
    lines.append("")
    if a.zh_wrong_pinyin:
        # 优先按 revision_retype 排序，再按总出错次数排序
        ranked_py = sorted(
            a.zh_wrong_pinyin.items(),
            key=lambda kv: (kv[1].revision_retype, kv[1].total),
            reverse=True,
        )[: a.top_n]
        lines.append("| 排名 | 错误拼音 (`wrongCode`) | 回删重打 | 拒绝保留原串 | 纠错采纳 | 总计 | 常见正确词示例 |")
        lines.append("| ---: | :--- | ---: | ---: | ---: | ---: | :--- |")
        for idx, (code, ws) in enumerate(ranked_py, 1):
            examples = "、".join(_escape_md(t) for t, _ in ws.right_examples.most_common(3)) or "-"
            lines.append(
                f"| {idx} | `{_escape_md(code)}` | {ws.revision_retype:,} | {ws.rejected_keep_raw:,} | {ws.accepted:,} | {ws.total:,} | {examples} |"
            )
    else:
        lines.append("暂无 `zh_correct` 错误拼音记录。")
    lines.append("")

    if a.zh_delete_removed_counter:
        lines.append(f"#### 补充：中文退格直接删除的拼音片段 Top {min(15, a.top_n)}（来自 `delete.removed`）")
        lines.append("")
        lines.append("| 片段 | 次数 |")
        lines.append("| :--- | ---: |")
        for frag, cnt in a.zh_delete_removed_counter.most_common(min(15, a.top_n)):
            lines.append(f"| `{_escape_md(frag)}` | {cnt:,} |")
        lines.append("")

    # 5. 英文纠错分布
    lines.append("## 5. 英文纠错分布与撤回分析")
    lines.append("")
    en_total = sum(a.en_actions.values())
    if en_total > 0:
        lines.append(f"- **英文事件总数 (`en_event`)**：{en_total:,} 次")
        if a.en_wait_ms.count > 0:
            lines.append(
                f"- **边界等待耗时 (`waitMs`)**：`p50 = {_fmt_ms(a.en_wait_ms.percentile(0.50))} ms`，"
                f"`p95 = {_fmt_ms(a.en_wait_ms.percentile(0.95))} ms`（样本 {a.en_wait_ms.count:,}）"
            )
        if a.en_outcomes:
            out_txt = "、".join(f"`{k}`: {v:,}" for k, v in a.en_outcomes.most_common())
            lines.append(f"- **输出状态 (`outcome`)**：{out_txt}")
        if a.en_seps:
            sep_txt = "、".join(f"`{k}`: {v:,}" for k, v in a.en_seps.most_common(8))
            lines.append(f"- **常见触发边界 (`sep`)**：{sep_txt}")
        if a.en_undo_delete_events > 0:
            lines.append(f"- **交叉核对**：`delete` 事件中 `reason=undo_en_autocorrect` 出现 {a.en_undo_delete_events:,} 次")
        lines.append("")

        lines.append("### 5.1 按纠错规则分项统计")
        lines.append("")
        lines.append("| 规则 (`rule`) | 自动纠错 | 退格撤回 | 退格撤回率 | 点原词锁定 | 手选纠错 | 补全 / 下一词 | 连写保护撤回 |")
        lines.append("| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |")
        # 先列已知规则，再列出现过的其他规则
        rule_order = list(KNOWN_EN_RULES) + [r for r in sorted(a.en_rules.keys()) if r not in KNOWN_EN_RULES]
        for rule in rule_order:
            rs = a.en_rules[rule]
            lines.append(
                f"| `{_escape_md(rule)}` | {rs.auto_commit:,} | {rs.undo_autocorrect:,} | {_pct(rs.undo_autocorrect, rs.auto_commit)} | "
                f"{rs.pick_raw_lock:,} | {rs.pick_correction:,} | {rs.pick_completion + rs.pick_next_word:,} | {rs.join_guard_revert:,} |"
            )
        lines.append("")
    else:
        lines.append("暂无 `en_event` 英文纠错事件记录。")
        lines.append("")

    lines.append(f"### 5.2 最常被撤回的英文词 Top {a.top_n}")
    lines.append("")
    if a.en_undone_words:
        lines.append("| 排名 | 原输入 (`raw`) | 被撤回纠错词 (`target`) | 规则 (`rule`) | 撤回次数 |")
        lines.append("| ---: | :--- | :--- | :--- | ---: |")
        for idx, ((raw, target, rule), cnt) in enumerate(a.en_undone_words.most_common(a.top_n), 1):
            lines.append(f"| {idx} | `{_escape_md(raw or '-')}` | `{_escape_md(target or '-')}` | `{_escape_md(rule)}` | {cnt:,} |")
    else:
        lines.append("暂无英文撤回记录。")
    lines.append("")

    if a.en_raw_lock_words:
        lines.append(f"### 5.3 最常点原词锁定的英文词 Top {min(15, a.top_n)}")
        lines.append("")
        lines.append("| 原输入 (`raw`) | 锁定次数 |")
        lines.append("| :--- | ---: |")
        for raw, cnt in a.en_raw_lock_words.most_common(min(15, a.top_n)):
            lines.append(f"| `{_escape_md(raw)}` | {cnt:,} |")
        lines.append("")

    # 6. 分应用对比
    lines.append("## 6. 分应用打字表现对比")
    lines.append("")
    if a.apps:
        lines.append("> 纠错率 = `(中文纠错采纳 + 中文回删重打 + 英文自动纠错) / 击键数`；退格率 = `退格事件数 / 击键数`。")
        lines.append("")
        lines.append("| 应用 | 击键数 | 退格数 | 退格率 | 纠错次数 | 纠错率 | 英文撤回 / 撤回率 | 中文首选率 | 会话结束数 |")
        lines.append("| :--- | ---: | ---: | ---: | ---: | ---: | :--- | ---: | ---: |")
        for pkg, st in sorted(a.apps.items(), key=lambda kv: kv[1].keys, reverse=True)[:30]:
            corr_cnt = st.zh_corr_accepted + st.zh_corr_retype + st.en_auto_commit
            en_undo_txt = f"{st.en_undo:,} ({_pct(st.en_undo, st.en_auto_commit)})" if st.en_auto_commit > 0 else f"{st.en_undo:,} (-)"
            lines.append(
                f"| {_app_label(pkg)} | {st.keys:,} | {st.deletes:,} | {_pct(st.deletes, st.keys)} | "
                f"{corr_cnt:,} | {_pct(corr_cnt, st.keys)} | {en_undo_txt} | {_pct(st.zh_first_picks, st.zh_picks)} | {st.session_ends:,} |"
            )
    else:
        lines.append("暂无分应用数据。")
    lines.append("")

    # 7. 其他行为概览（简表）
    if a.commit_origins or a.session_end_count > 0:
        lines.append("## 7. 其他行为与会话摘要")
        lines.append("")
        if a.commit_origins:
            origin_txt = "、".join(f"`{k}`: {v:,}" for k, v in a.commit_origins.most_common(12))
            lines.append(f"- **上屏来源 (`commit.origin`)**：{origin_txt}")
        if a.double_space_count > 0:
            ds_gap_p50 = a.double_space_gaps.percentile(0.50)
            ds_gap_txt = f"，`p50 = {ds_gap_p50:.1f} ms`" if ds_gap_p50 is not None else ""
            ds_res_txt = "、".join(f"`{k}`: {v:,}" for k, v in a.double_space_results.most_common(5))
            extra = f"（结果：{ds_res_txt}）" if ds_res_txt else ""
            lines.append(f"- **双空格转标点**：{a.double_space_count:,} 次{ds_gap_txt}{extra}")
        if a.session_end_count > 0:
            avg_dur = (a.session_duration_sum_ms / a.session_duration_n / 1000.0) if a.session_duration_n > 0 else None
            avg_keys = (a.session_keys_sum / a.session_end_count) if a.session_keys_sum > 0 else None
            parts: list[str] = [f"共 {a.session_end_count:,} 个结束会话"]
            if avg_dur is not None:
                parts.append(f"平均时长 {avg_dur:.1f} 秒")
            if avg_keys is not None:
                parts.append(f"平均击键 {avg_keys:.1f} 次")
            lines.append(f"- **会话摘要 (`session_end`)**：{'，'.join(parts)}")
        if a.delete_reasons:
            dr_txt = "、".join(f"`{k}`: {v:,}" for k, v in a.delete_reasons.most_common())
            lines.append(f"- **退格原因 (`delete.reason`)**：{dr_txt}")
        lines.append("")

    # 8. 推荐调参方向建议
    lines.append("## 8. 推荐调参方向建议")
    lines.append("")
    for idx, tip in enumerate(_build_recommendations(a), 1):
        lines.append(f"{idx}. {tip}")
    lines.append("")

    # 文件清单（最多列前 20 个，避免 365 天报告过长）
    lines.append("---")
    lines.append("")
    lines.append("### 附：已扫描文件清单")
    lines.append("")
    for fname, fsize in a.files_scanned[:20]:
        lines.append(f"- `{_escape_md(fname)}`（{_format_bytes(fsize)}）")
    if len(a.files_scanned) > 20:
        lines.append(f"- …… 以及其余 {len(a.files_scanned) - 20} 个文件")
    lines.append("")

    return "\r\n".join(lines)


def parse_args(argv: Optional[list[str]] = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="离线流式分析打字习惯导出包（.zip 或 events_*.jsonl 目录），输出简体中文 Markdown 报告。"
    )
    parser.add_argument(
        "input",
        help="输入路径：导出的 .zip 分析包、解开后的目录（含 events/events_*.jsonl）或单个 .jsonl 文件",
    )
    parser.add_argument(
        "--out",
        "-o",
        required=True,
        help="输出 Markdown 报告文件路径（例如 report.md）",
    )
    parser.add_argument(
        "--top",
        type=int,
        default=30,
        help="Top 榜展示条数（默认：30）",
    )
    parser.add_argument(
        "--progress-every",
        type=int,
        default=0,
        help="每处理多少行向 stderr 打印一次进度（0 表示静默，适合 10GB 大包时设为 500000）",
    )
    return parser.parse_args(argv)


def main(argv: Optional[list[str]] = None) -> int:
    args = parse_args(argv)
    input_path = Path(args.input).expanduser().resolve()
    out_path = Path(args.out).expanduser().resolve()
    top_n = max(1, min(args.top, 200))

    start_ts = datetime.now().timestamp()
    analyzer = StreamingAnalyzer(top_n=top_n)

    found_any = False
    try:
        for fname, fsize, stream, meta in _iter_source_streams(input_path):
            found_any = True
            if meta is not None and analyzer.meta_json is None:
                analyzer.meta_json = meta
            analyzer.files_scanned.append((fname, fsize))
            for line in stream:
                analyzer.process_line(line)
                if args.progress_every > 0 and analyzer.total_lines % args.progress_every == 0:
                    print(
                        f"[进度] 已扫描 {analyzer.total_lines:,} 行，有效事件 {analyzer.valid_events:,}，损坏跳过 {analyzer.corrupt_lines:,}",
                        file=sys.stderr,
                    )
    except FileNotFoundError as exc:
        print(f"错误：{exc}", file=sys.stderr)
        return 2
    except zipfile.BadZipFile as exc:
        print(f"错误：ZIP 文件损坏或格式无效：{exc}", file=sys.stderr)
        return 2

    if not found_any:
        print(f"错误：在 {input_path} 中未找到任何 events_*.jsonl 文件。", file=sys.stderr)
        return 2

    elapsed = datetime.now().timestamp() - start_ts
    report_md = render_markdown_report(analyzer, input_path, elapsed)

    out_path.parent.mkdir(parents=True, exist_ok=True)
    # 统一使用 UTF-8 + CRLF 行尾写出
    with out_path.open("w", encoding="utf-8", newline="") as fp:
        fp.write(report_md)

    print(
        f"分析完成：扫描 {len(analyzer.files_scanned)} 个文件，"
        f"有效事件 {analyzer.valid_events:,} 条，跳过损坏行 {analyzer.corrupt_lines:,} 行，"
        f"耗时 {elapsed:.2f} 秒。\n报告已写入：{out_path}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
