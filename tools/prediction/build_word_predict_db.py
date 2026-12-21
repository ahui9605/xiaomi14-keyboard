#!/usr/bin/env python3
"""构建内置词级联想库（WordPredict DB）。

为什么不用 librime-predict 的 PredictDb
---------------------------------------
PredictDb 的候选文本存在 marisa-trie 的 value table 里，候选的 str_id 由
marisa 构建时的 LOUDS 节点序决定，不是字典序。要让 id 对得上，构建端必须
和 Android 里的 libmarisa 0.3.x 完全同源同版本；离线（Windows + Python 轮子）
拿不到同一份二进制，一旦错位就静默读错词。这里改成：

- 键索引：直接用 librime 自带的 darts-clone 0.32 双数组（与 .gram 同一实现，
  librime-predict 的 PredictDb 本身也用 Darts::DoubleArray 做 exactMatchSearch）；
- 候选表：定长 Entry 数组 + 内联 UTF-8 文本池，偏移/长度自描述，零外部依赖。

读取端见 app/src/main/jni/librime_jni/prediction_jni.cc。

文件格式（小端，全部偏移均为文件绝对偏移）
------------------------------------------
  @0    32B   magic  "Rime::WordPredict/1.0\0"
  @32   u32   key_trie_offset      darts 双数组镜像起点
  @36   u32   key_trie_units      单元个数（镜像字节数 = units * 4）
  @40   u32   entry_pool_offset    候选表起点
  @44   u32   entry_count          候选条目总数（自检用）
  @48   u32   text_pool_offset     UTF-8 文本池起点
  @52   u32   text_pool_size       文本池字节数
  @56   1024B 保留区（与 GramDb 一致：darts 遍历不做边界检查）
  之后  [候选表][文本池][darts 镜像]

  candidates 块 = u32 size + size * Entry
  Entry（8B）   = u32 text_offset | u16 text_len | int16 prior_x1000
                  prior_x1000 = round(ln(weight) * 1000)，只用于排序
  键值 = 该键候选块相对文件起点的偏移。

用法
----
  python tools/prediction/build_word_predict_db.py \
      --dict app/src/main/assets/rime/cn_dicts/base.dict.yaml \
      --out app/src/main/assets/predict/xime_words.db --verify
"""
from __future__ import annotations

import argparse
import math
import struct
import sys
from collections import defaultdict
from pathlib import Path

MAGIC = b"Rime::WordPredict/1.0"
RESERVED = 1024
HEADER_SIZE = 56
DATA_START = HEADER_SIZE + RESERVED

sys.path.insert(0, str(Path(__file__).resolve().parent))
from build_gram_darts import DoubleArray  # noqa: E402


def parse_dict(path: Path, min_len: int, max_len: int, min_weight: float):
    """读 rime 词库（词<TAB>编码<TAB>权重），只保留纯汉字词。"""
    started = False
    words: dict[str, float] = {}
    for raw in path.read_text(encoding="utf-8", errors="replace").splitlines():
        if not started:
            if raw.startswith("..."):
                started = True
            continue
        if not raw or raw.startswith("#"):
            continue
        parts = raw.split("\t")
        if len(parts) < 2:
            continue
        word = parts[0].strip()
        if not (min_len <= len(word) <= max_len):
            continue
        if not all("\u3400" <= ch <= "\u9fff" for ch in word):
            continue
        try:
            weight = float(parts[-1])
        except ValueError:
            continue
        if weight < min_weight:
            continue
        if word not in words or weight > words[word]:
            words[word] = weight
    return words


def build_records(words, max_context: int, max_candidates: int):
    """context -> [(candidate, weight)]。

    context 取词的前 1..max_context 个字，与 librime-predict 的
    make_predict_data 前缀切分口径一致：用户刚上屏「今天」时，
    「今天天气」贡献候选「天气」。
    """
    data: dict[str, dict[str, float]] = defaultdict(dict)
    for word, weight in words.items():
        for i in range(1, min(len(word) - 1, max_context) + 1):
            ctx, tail = word[:i], word[i:]
            if weight > data[ctx].get(tail, 0.0):
                data[ctx][tail] = weight
    out = {}
    for ctx, cands in data.items():
        ranked = sorted(cands.items(), key=lambda kv: (-kv[1], kv[0]))[:max_candidates]
        if ranked:
            out[ctx] = ranked
    return out


def build_db(records, out_path: Path) -> tuple[int, int]:
    data = bytearray()
    text_pool = bytearray()
    text_offsets: dict[str, int] = {}
    key_values: dict[str, int] = {}

    for ctx in sorted(records):
        cands = records[ctx]
        key_values[ctx] = DATA_START + len(data)
        data += struct.pack("<I", len(cands))
        for text, weight in cands:
            raw = text.encode("utf-8")
            off = text_offsets.get(text)
            if off is None:
                off = len(text_pool)
                text_offsets[text] = off
                text_pool += raw
            prior = int(round(math.log(max(weight, 1e-6)) * 1000))
            data += struct.pack("<IHh", off, len(raw), max(-32768, min(32767, prior)))

    text_pool_offset = DATA_START + len(data)
    key_trie_offset = text_pool_offset + len(text_pool)

    pairs = sorted((ctx.encode("utf-8"), key_values[ctx]) for ctx in records)
    da = DoubleArray().build(pairs)
    trie = da.array_bytes()

    header = struct.pack(
        "<32sIIIIII",
        MAGIC.ljust(32, b"\x00"),
        key_trie_offset,
        da.num_units(),
        DATA_START,
        sum(len(v) for v in records.values()),
        text_pool_offset,
        len(text_pool),
    )
    assert len(header) == HEADER_SIZE, len(header)

    out_path.parent.mkdir(parents=True, exist_ok=True)
    with open(out_path, "wb") as f:
        f.write(header)
        f.write(b"\x00" * RESERVED)
        f.write(data)
        f.write(text_pool)
        f.write(trie)
    return key_trie_offset + len(trie), da.num_units()


class Reader:
    """独立读取器：与 prediction_jni.cc 的字段解析逐项对应，用于自检。"""

    def __init__(self, path: Path):
        self.buf = path.read_bytes()
        (magic, self.key_trie_offset, self.key_trie_units, self.entry_pool_offset,
         self.entry_count, self.text_pool_offset, self.text_pool_size) = struct.unpack_from(
            "<32sIIIIII", self.buf, 0)
        assert magic.rstrip(b"\x00") == MAGIC, magic
        assert self.key_trie_offset + self.key_trie_units * 4 <= len(self.buf)

    def _unit(self, idx: int) -> int:
        return struct.unpack_from("<I", self.buf, self.key_trie_offset + idx * 4)[0]

    @staticmethod
    def _offset_of(u: int) -> int:
        return (u >> 10) << (8 if (u >> 9) & 1 else 0)

    def lookup(self, key: str):
        node, u = 0, self._unit(0)
        for b in key.encode("utf-8"):
            node ^= self._offset_of(u) ^ b
            u = self._unit(node)
            if (u & 0xFF) != b:
                return []
        if not ((u >> 8) & 1):
            return []
        pos = self._unit(node ^ self._offset_of(u)) & 0x7FFFFFFF
        size = struct.unpack_from("<I", self.buf, pos)[0]
        out = []
        for i in range(size):
            off, length, prior = struct.unpack_from("<IHh", self.buf, pos + 4 + i * 8)
            text = self.buf[self.text_pool_offset + off:self.text_pool_offset + off + length]
            out.append((text.decode("utf-8"), prior / 1000.0))
        return out


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--dict", required=True, help="rime 词库 yaml（词<TAB>编码<TAB>权重）")
    ap.add_argument("--out", required=True)
    ap.add_argument("--min-len", type=int, default=2)
    ap.add_argument("--max-len", type=int, default=4)
    ap.add_argument("--min-weight", type=float, default=1.0)
    ap.add_argument("--max-context", type=int, default=3)
    ap.add_argument("--max-candidates", type=int, default=12)
    ap.add_argument("--verify", action="store_true")
    ap.add_argument("--emit-b64", help="同时输出 gzip+base64 文本（随包资产用，避免二进制入库）")
    args = ap.parse_args()

    words = parse_dict(Path(args.dict), args.min_len, args.max_len, args.min_weight)
    records = build_records(words, args.max_context, args.max_candidates)
    size, units = build_db(records, Path(args.out))
    print(f"words={len(words)} keys={len(records)} "
          f"candidates={sum(len(v) for v in records.values())} "
          f"trie_units={units} bytes={size}")

    if args.emit_b64:
        import base64
        import gzip
        raw = Path(args.out).read_bytes()
        # mtime=0：固定 gzip 头里的时间戳，保证同一份输入每次生成的资产逐字节一致
        # （否则每次构建都会改 hash，CI 无法比对，用户的已解压副本也会白白重建）。
        gz = gzip.compress(raw, 9, mtime=0)
        payload = base64.b64encode(gz)
        out = Path(args.emit_b64)
        out.parent.mkdir(parents=True, exist_ok=True)
        # 每行 120 字符：既能被 tools.write 安全写入，也方便审阅 diff
        with open(out, "w", encoding="ascii", newline="\n") as f:
            for i in range(0, len(payload), 120):
                f.write(payload[i:i + 120].decode("ascii") + "\n")
        print(f"b64 asset: {out} bytes={out.stat().st_size} (gzip {len(gz)})")

    if args.verify:
        r = Reader(Path(args.out))
        bad = 0
        import random
        sample = random.Random(20261206).sample(sorted(records), min(3000, len(records)))
        for ctx in sample:
            got = [t for t, _ in r.lookup(ctx)]
            want = [t for t, _ in records[ctx]]
            if got != want:
                bad += 1
                if bad <= 5:
                    print(f"MISMATCH {ctx}: want {want} got {got}", file=sys.stderr)
        miss = sum(1 for ctx in records if not r.lookup(ctx))
        print(f"verify: {len(sample)} sampled, {bad} mismatches, {miss} empty lookups")
        return 0 if bad == 0 and miss == 0 else 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
