"""Darts-clone 0.32 兼容的双数组构建器。

从 modelTrainning/scripts/build_gram.py 原样抽出，供 .gram 与内置词级联想库
（WordPredict DB）共用同一份实现——两处都必须与 librime 里的 darts.h 逐字节一致。
"""

import struct

VALUE_SCALE = 10000.0
MAX_OFFSET_SMALL = 1 << 21
MASK_UPPER_OK = 1 << 21  # offset 字段的两种合法形态：小 offset 或 256 倍数大 offset


def encode(text: str) -> bytes:
    """逐字节移植 gram_encoding.cc 的 encode()。"""
    out = bytearray()
    for ch in text:
        u = ord(ch)
        if u < 0x80:
            if u == 0:
                out.append(0xE0)
            else:
                out.append(u)
        elif 0x4000 <= u < 0xA000:
            if (u & 0xFF) == 0:
                out.append(0xE1)
                out.append((u >> 8) + 0x40)
            else:
                out.append((u >> 8) + 0x40)
                out.append(u & 0xFF)
        else:
            bits = 32
            while bits > 0 and (u & 0xFE000000) == 0:
                bits -= 7
                u <<= 7
            bytes_to_encode = (bits + 6) // 7
            out.append(0xE0 | bytes_to_encode)
            while bytes_to_encode > 0:
                bytes_to_encode -= 1
                out.append(((u >> 25) & 0x7F) | 0x80)
    return bytes(out)


def encode_value(value: float) -> int:
    """GramDb::Build 的值编码：max(0, int(ln(value) * 10000))。"""
    if value <= 0:
        return 0
    return max(0, int(math.log(value) * VALUE_SCALE))


class DoubleArray:
    """Darts-clone 0.32 兼容的非最小化 trie 双数组。"""

    def __init__(self):
        self.units = bytearray(256 * 4)  # 以256单元为块增长
        self.used = bytearray(256)
        self.used[0] = 1  # 根单元
        self.n_units = 1

    def _ensure(self, idx: int):
        while idx >= self.used.__len__():
            grow = len(self.used)
            self.used.extend(bytes(grow))
            self.units.extend(bytes(grow * 4))

    @staticmethod
    def _set_node(buf: bytearray, off: int, label: int, offset_field: int, has_leaf: bool):
        unit = label & 0xFF
        if has_leaf:
            unit |= 1 << 8
        if offset_field < MAX_OFFSET_SMALL:
            unit |= offset_field << 10
        else:
            unit |= (offset_field << 2) | (1 << 9)
        struct.pack_into("<I", buf, off, unit)

    @staticmethod
    def _set_value(buf: bytearray, off: int, value: int):
        struct.pack_into("<I", buf, off, value | (1 << 31))

    def _find_base(self, node_idx: int, labels: list[int]) -> int:
        """找最小 base B：所有 B^label 槽位空闲，且 offset 字段（node^B）合法。

        槽位一经占用永不释放，失败过的 base 永远失败，因此扫描起点可以
        单调递增（hint），整体摊还接近线性。
        """
        b = getattr(self, "_hint", 1)
        while True:
            field = node_idx ^ b
            if field < MAX_OFFSET_SMALL or (field & 0xFF) == 0:
                ok = True
                for l in labels:
                    slot = b ^ l
                    self._ensure(slot)
                    if self.used[slot]:
                        ok = False
                        break
                if ok:
                    self._hint = b + 1
                    return b
            b += 1

    def build(self, pairs: list[tuple[bytes, int]]):
        # pairs 已按编码后的键排序、去重（首者生效，与 darts build() 一致）
        def insert(node_idx: int, start: int, end: int, depth: int):
            # 收集本节点的子标签（子键在 [start,end) 中，depth 为已消费前缀长度）
            children: dict[int, tuple[int, int]] = {}
            terminal = False
            value = 0
            i = start
            while i < end:
                key, val = pairs[i]
                if len(key) == depth:
                    terminal = True
                    value = val
                    i += 1
                    continue
                label = key[depth]
                j = i
                while j < end and len(pairs[j][0]) > depth and pairs[j][0][depth] == label:
                    j += 1
                children[label] = (i, j)
                i = j

            labels = sorted(children.keys())
            if terminal:
                labels_with_zero = labels + [0]
            else:
                labels_with_zero = labels
            base = self._find_base(node_idx, labels_with_zero)

            offset_field = node_idx ^ base
            self._set_node(self.units, node_idx * 4, 0 if node_idx == 0 else self._label_of(node_idx),
                           offset_field, terminal)
            if terminal:
                slot = base ^ 0
                self._ensure(slot)
                self.used[slot] = 1
                self._set_value(self.units, slot * 4, value)
                if slot >= self.n_units:
                    self.n_units = slot + 1

            # 先占全部兄弟槽位再递归：否则子树深处的分配会吞掉未标记的兄弟槽
            child_slots = []
            for label in labels:
                slot = base ^ label
                self._ensure(slot)
                self.used[slot] = 1
                if slot >= self.n_units:
                    self.n_units = slot + 1
                self._labels[slot] = label
                child_slots.append((label, slot))
            for label, slot in child_slots:
                s, e = children[label]
                insert(slot, s, e, depth + 1)

        self._labels = {0: 0}
        self._label_of = lambda idx: self._labels[idx]
        if pairs:
            insert(0, 0, len(pairs), 0)
        return self

    def array_bytes(self) -> bytes:
        return bytes(self.units[: self.n_units * 4])

    def num_units(self) -> int:
        return self.n_units
