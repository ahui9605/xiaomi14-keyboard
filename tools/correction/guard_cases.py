"""从本工作区的雾凇源词典生成可复现的键中心回归集。"""
import random
import re


def entries(path):
    with path.open(encoding="utf-8") as f:
        for line in f:
            fields = line.rstrip("\r\n").split("\t")
            if not line.startswith("#") and len(fields) >= 2:
                yield fields[1], fields[2:]


def spellings(assets):
    # 仅供电脑测试，生产直接查部署后的 prism。按方案顺序处理当前三类运算。
    keys = set()
    for name in ("8105", "41448", "base", "ext", "others"):
        for code, _ in entries(assets / f"cn_dicts/{name}.dict.yaml"):
            keys.update(code.split())
    schema = (assets.parents[1] / "assets-upstream/rime/rime_ice.schema.yaml").read_text(encoding="utf-8")
    algebra = schema.split("\nspeller:", 1)[1].split("\n  algebra:", 1)[1]
    for line in algebra.splitlines():
        if line and line[0] != " " and not line.startswith("#"):
            break
        if not line.startswith("    - "):
            continue
        op, pattern, replacement, *_ = line[6:].split("/", 3)
        regex = re.compile(pattern)
        if op == "erase":
            keys = {k for k in keys if not regex.search(k)}
        else:
            assert op in ("derive", "abbrev"), op
            keys.update({regex.sub(replacement.replace("$", "\\"), k) for k in keys})
    assert {"n", "zh", "qv", "zih"} <= keys
    return sorted(keys)


def cases(root):
    assets = root / "app/src/main/assets/rime"
    en = assets / "en_dicts"
    for key in spellings(assets):
        yield "spelling", key
    for name in ("en", "en_ext"):
        for code, _ in entries(en / f"{name}.dict.yaml"):
            if re.fullmatch("[a-z]+", code):
                yield "english", code
    words = sorted({code for code, _ in entries(en / "en.dict.yaml")
                    if re.fullmatch("[a-z]{6,}", code)})
    for code in random.Random(0).sample(words, 3000):
        yield "en", code
    short = sorted({code for code, _ in entries(en / "en.dict.yaml")
                    if re.fullmatch("[a-z]{3,7}", code)})
    for code in random.Random(532).sample(short, 2000):
        yield "short_en", code
    # 保留大小写、短码和同码异词，逐条回放。
    for code, _ in entries(en / "cn_en.txt"):
        yield "cn_en", code

    # 限制至整句入口长度，按频次取去重后的前 2000 个编码。
    groups = {"initials": {}, "mixed": {}}
    for name in ("base", "ext"):
        for spelling, weights in entries(assets / f"cn_dicts/{name}.dict.yaml"):
            parts = spelling.split()
            if not weights or len(parts) < 4:
                continue
            freq = int(weights[0])
            initials = [s[:2] if s.startswith(("zh", "ch", "sh")) else s[0]
                        for s in parts]
            for group, code in (("initials", "".join(initials)),
                                ("mixed", "".join(parts[:2] + initials[2:]))):
                if group == "mixed" and len(parts) != 4:
                    continue
                if freq > 0 and re.fullmatch("[a-z]{8,48}", code):
                    pool = groups[group]
                    pool[code] = max(pool.get(code, 0), freq)
    for group, pool in groups.items():
        assert len(pool) >= 2000
        for code in sorted(pool, key=lambda s: (-pool[s], s))[:2000]:
            yield group, code
