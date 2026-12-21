"""用原 score.py 重算归档输出，或分句首、句中校验首版质量回放。"""

import argparse
import csv
import hashlib
import os
import runpy
import subprocess
import unicodedata
from pathlib import Path

SHOTS = os.environ.get("IME_SHOTS")
SCORE_HASH = "6c2444e36e6f065c7b5c6f14cca99b2cb1a171ce9a895a683c525a446369feee"

ARCHIVE_HASH = "b3a379e517a384cf15cb0e33a246dbc6c198a4a6b8aa4e8fb3121f08c41245f2"
# 与归档 make_tables.py 的两组编号一致，仅用于打分。
PUNCT_IDS = {1, 7, 13, 19, 26, 32, 38, 44, 51, 59, 67, 76, 84, 92, 101, 109, 117, 126, 134, 142}
HARD_IDS = set(range(152, 158)) | set(range(185, 190))
PREFIXES = {"句首": "", "句中": "I think "}
ENDINGS = {"空格": " ", "逗号": ",", "句号": "."}


def normalize(text):
    return unicodedata.normalize("NFC", text).replace("’", "'")


def replay(rows, score, column, veto=False, *, position=None, boundary=None):
    data = []
    blocked = []
    spaces = []
    for row in rows:
        typed, expected, actual = map(normalize, (row["打错的"], row["应该改成"], row[column]))
        if veto and typed != actual and typed.lower() == actual.lower():
            blocked.append(f"#{row['编号']} {typed}→{actual}")
            actual = typed
        if any(c.isspace() for c in actual):
            spaces.append(row["编号"])
        data.append({"编号": row["编号"], "类型": row["类型"], "打错的": typed,
                     "应该改成": expected, "实际读出来的": actual})

    per, wrong_keep, _, fix_count, keep_count = score["score"](data)
    totals = {key: sum(group[key] for group in per.values()) for key in ("改对", "改错", "没改")}
    print(f"{column}{' + 大小写否决' if veto else ''}  改对 {totals['改对']}/{fix_count}"
          f"  错改 {totals['改错']}  漏改 {totals['没改']}  误改 {len(wrong_keep)}/{keep_count}"
          f"  含空白 {len(spaces)}")
    hard_changed = []
    case_changed = []
    name_changed = []
    punct = behavior = 0
    for row in data:
        number = int(row["编号"])
        typed, actual = row["打错的"], row["实际读出来的"]
        if typed != actual:
            if number in HARD_IDS:
                hard_changed.append(number)
            if typed.lower() == actual.lower():
                case_changed.append(number)
            if position == "句中" and typed.istitle():
                name_changed.append(number)
        if number in PUNCT_IDS:
            target = row["应该改成"]
            punct += actual == target
            # §5 的唯一行为例外，只影响逗号组，绝不改原题总分。
            behavior += actual == (typed if position == "句中" and number == 1 else target)
    print(f"  指定保护词被改 {hard_changed}  只差大小写 {case_changed}")
    if name_changed:
        print(f"  句中首大写被改 {name_changed}")
    if boundary in ("逗号", "混合"):
        print(f"  逗号原题 {punct}/20  行为 {behavior}/20")
    elif boundary is None:
        print(f"  逗号组对应词命中 {punct}/20  行为 {behavior}/20（归档推算）")
    if blocked:
        print("否决", ", ".join(blocked))
    for row in data:
        result = score["judge"](row["打错的"], row["应该改成"], row["类型"], row["实际读出来的"])
        if result in ("改错", "没改", "误改"):
            print(f"  #{row['编号']} {result} {row['打错的']} → {row['实际读出来的']}"
                  f"（预期 {row['应该改成']}）")

    return (fix_count == 150 and keep_count == 50 and totals["改对"] >= 137
            and totals["改错"] <= 10 and not wrong_keep and not spaces
            and not hard_changed and not case_changed and not name_changed
            and (boundary in ("空格", "句号") or behavior == 20))


def rule_replay(rows, score, stdlib):
    """只把归档的查词数据送入 JVM，先取规则决定，之后才对照题目。"""
    root = Path(__file__).resolve().parents[2]
    classes = root / "app/build/tmp/kotlin-classes"
    cp = os.pathsep.join(map(str, (classes / "debug", classes / "debugUnitTest",
                                    root / "app/src/test/resources", stdlib)))
    java = str(Path(os.environ["JAVA_HOME"]) / "bin/java") if "JAVA_HOME" in os.environ else "java"
    inputs = "".join(f"{r['打错的']}\t{r['归一分']}\t{r['前5建议']}\n" for r in rows)
    result = subprocess.run(
        [java, "-cp", cp, "com.kingzcheung.xime.correction.english.ArchiveReplay"],
        input=inputs, stdout=subprocess.PIPE, encoding="utf-8", check=True,
    )
    samples = []
    for row, line in zip(rows, result.stdout.splitlines(), strict=True):
        raw, start, middle = line.split("\t")
        if raw != row["打错的"] or not start or not middle:
            raise ValueError(f"规则回放输出异常 #{row['编号']}")
        samples.append({**row, "规则句首": start, "规则句中": middle})
    print("JVM 规则回放，复用句首前五项，#53、#102 换首项后使用夹具模拟分。未查真库或按键。")
    for row in samples:
        raw, old = normalize(row["打错的"]), normalize(row["输出_关拆词"])
        baseline = raw if raw.lower() == old.lower() else old
        if normalize(row["规则句首"]) != baseline or normalize(row["规则句中"]) != baseline:
            print(f"  #{row['编号']} {raw}  关拆词加大小写否决 {baseline}"
                  f"  规则句首 {row['规则句首']}  模拟句中 {row['规则句中']}")
    start_ok = replay(samples, score, "规则句首", position="句首")
    middle_ok = replay(samples, score, "规则句中", position="句中")
    return start_ok and middle_ok


def quality(rows, score, records):
    """每次独立读回须包含完整前缀、词和用户按下的唯一分隔符。"""
    cases = {row["编号"]: row for row in rows}
    # 首版每个位置只跑一遍，固定 20 条用逗号。也接受已有的按边界分组的完整读回。
    mixed = len(records) == len(cases) * len(PREFIXES)
    groups = {(pos, key): {} for pos in PREFIXES for key in (["混合"] if mixed else ENDINGS)}
    seen = {pos: set() for pos in PREFIXES}
    for record in records:
        pos, key, number = record["位置"], record["边界"], record["编号"]
        group = groups[pos, "混合" if mixed else key]
        case = cases[number]
        label = f"{pos}{key} #{number}"
        if number in group or record["打错的"] != case["打错的"]:
            raise ValueError(f"{label} 重复或输入不符")
        prefix, end = PREFIXES[pos], ENDINGS[key]
        if mixed and int(number) in PUNCT_IDS and key != "逗号":
            raise ValueError(f"{label} 固定逗号组边界不符")
        seen[pos].add(key)
        full = record["原始读出"]
        if not (full and full.startswith(prefix) and full.endswith(end)
                and int(record["光标"]) == len(full.encode("utf-16-le")) // 2):
            raise ValueError(f"{label} 前缀、分隔符或光标异常")
        word = full[len(prefix):-1]
        if not word or any(ch.isspace() or ch in ",." for ch in word):
            raise ValueError(f"{label} 空输出或夹带空白、标点")
        group[number] = word

    passed = True
    for (pos, key), results in groups.items():
        if seen[pos] != ENDINGS.keys():
            raise ValueError(f"{pos} 未测完空格、逗号、句号")
        if results.keys() != cases.keys():
            raise ValueError(f"{pos}{key} 缺少 {len(cases) - len(results)} 条读回")
        col = pos + key
        samples = [{**case, col: results[number]} for number, case in cases.items()]
        # 成品不做事后否决，真实误改须原样计入。
        passed &= replay(samples, score, col, position=pos, boundary=key)
    return passed


def behavior(path, stage=None):
    """逐步比较真实全文，不去掉空白或分隔符。"""
    fixture = Path(__file__).resolve().parents[2] / "app/src/test/resources/english/behavior.tsv"
    with fixture.open(encoding="utf-8", newline="") as stream:
        expected = {row["编号"]: row for row in csv.DictReader(stream, delimiter="\t")
                    if stage is None or row["适用阶段"] == stage}
    if not expected:
        raise ValueError("所选阶段没有行为夹具")
    failed = []
    with path.open(encoding="utf-8", newline="") as stream:
        for row in csv.DictReader(stream, delimiter="\t"):
            name = row["编号"]
            case = expected.pop(name)
            if (row["原始读出"] != case["预期全文"].replace("␠", " ")
                    or row["拒绝新增"] != case["拒绝新增"]):
                failed.append(name)
    print(f"固定行为不符 {failed}  缺测 {list(expected)}")
    return not failed and not expected


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("raw", nargs="?", type=Path, default=Path(SHOTS) / "heliboard_c/result_raw.tsv" if SHOTS else None)
    parser.add_argument("--score", type=Path)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--rules", type=Path, metavar="KOTLIN_STDLIB", help="用编译后的 JVM 规则回放，传入 Kotlin 标准库 jar")
    mode.add_argument("--quality", type=Path, help="首版两组实际按键读回 TSV")
    mode.add_argument("--behavior", type=Path, help="固定行为逐步读回 TSV")
    parser.add_argument("--stage", choices=("12", "4"), help="仅核对指定阶段的行为，默认核对全部")
    args = parser.parse_args()
    if args.stage and not args.behavior:
        parser.error("--stage 仅用于 --behavior")
    if args.behavior:
        try:
            return 0 if behavior(args.behavior, args.stage) else 1
        except KeyError as exc:
            parser.error(f"固定行为缺列、重复或编号不在验收范围内 {exc}")
        except ValueError as exc:
            parser.error(str(exc))
    if args.raw is None:
        parser.error("请指定 result_raw.tsv 或设置 IME_SHOTS")
    if args.score is None:
        args.score = args.raw.resolve().parent.parent / "heliboard/score.py"
    if hashlib.sha256(args.score.read_bytes()).hexdigest() != SCORE_HASH:
        parser.error("原 score.py 的 SHA-256 与冻结版本不一致")
    score = runpy.run_path(str(args.score))
    rows = score["load"](args.raw)
    if len(rows) != 200 or {int(r["编号"]) for r in rows} != set(range(1, 201)):
        parser.error("需要完整、无重复编号的 200 条实验输出")
    digest = hashlib.sha256(args.raw.read_bytes()).hexdigest()
    print("原始输出 SHA-256", digest)
    if (args.rules or args.quality) and digest != ARCHIVE_HASH:
        parser.error("回放须使用冻结归档中的 200 条题目")
    if args.rules:
        return 0 if rule_replay(rows, score, args.rules) else 1
    if args.quality:
        try:
            passed = quality(rows, score, score["load"](args.quality))
        except (KeyError, ValueError, TypeError) as exc:
            parser.error(f"读回数据不完整或写入异常，验收失败 {exc}")
        print("质量回放通过" if passed else "质量回放未通过")
        return 0 if passed else 1
    replay(rows, score, "输出_原样", False)
    replay(rows, score, "输出_关拆词", False)
    replay(rows, score, "输出_关拆词", True)


if __name__ == "__main__":
    raise SystemExit(main())
