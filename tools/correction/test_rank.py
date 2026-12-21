"""在仓库根目录使用配置好 PATH 的 C++17 编译器运行。"""
import os
from pathlib import Path
import shutil
import subprocess
import uuid

from guard_cases import cases


here = Path(__file__).resolve().parent
root = here.parents[1]
jni = root / "app/src/main/jni"
src = jni / "librime-correction/src"
octagram = jni / "librime-octagram/src"


def section(path, start, end):
    text = path.read_text(encoding="utf-8")
    begin = text.index(start)
    return text[begin:text.index(end, begin)]


# Windows 受限令牌可能无法重新打开 Python 3.13+ 创建的 0700 临时目录。
out = here / f"rank-{uuid.uuid4().hex}"
out.mkdir()
try:
    source = src / "correction_translator.cc"
    config = section(src / "correction_translator.h", "struct TapInfo {", "class CorrectionPriors {")
    (out / "config.inc").write_text(config, encoding="utf-8")
    helpers = section(source, "bool IceMixed(", "// ── 完整码词典查询")
    (out / "user.inc").write_text(helpers, encoding="utf-8")
    query = section(source, "an<Translation> CorrectionTranslator::Query(", "  priors.LoadModels();")
    (out / "query.inc").write_text(query + "  return nullptr;\n}\n", encoding="utf-8")

    # 只替换文件映射、配置和日志，编码、Darts 查询、上下文回退均用随库实现。
    encoding = section(octagram / "gram_encoding.cc", "namespace grammar {", "}  // namespace rime")
    lookup = section(octagram / "gram_db.cc", "int GramDb::Lookup(", "}  // namespace rime")
    score = section(octagram / "octagram.cc", "inline static double scale_value", "OctagramComponent::OctagramComponent")
    (out / "gram.inc").write_text(encoding + lookup + score, encoding="utf-8")

    exe = out / ("test.exe" if os.name == "nt" else "test")
    files = [here / "sentence_rank_test.cc", src / "correction_geometry.cc"]
    includes = [out, src, jni / "librime/include"]
    if shutil.which("cl"):
        command = ["cl", "/nologo", "/utf-8", "/EHsc", "/O2", "/std:c++17",
                   *(f"/I{d}" for d in includes), f"/Fe:{exe}"]
    else:
        command = ["c++", "-std=c++17", "-O2", *(f"-I{d}" for d in includes), "-o", exe]
    env = dict(os.environ, TMP=str(out), TEMP=str(out))
    subprocess.run(command + files, check=True, cwd=out, env=env)
    data = "".join(f"{group}\t{code}\n" for group, code in cases(root))
    subprocess.run([exe], check=True, cwd=root, input=data, encoding="utf-8")
finally:
    shutil.rmtree(out)
