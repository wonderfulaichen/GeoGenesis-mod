"""文档库轻量守卫：黑户/死链/编号重复/用户口径入口检查。

用法：python -I tools/doc-guard.py （仓库根目录）
也可：gradlew runDocGuard
"""
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
INDEX = ROOT / "docs" / "INDEX.md"
SUB_INDEXES = [
    ROOT / "docs" / "architecture" / "INDEX.md",
    ROOT / "docs" / "decisions" / "INDEX.md",
    ROOT / "docs" / "guides" / "INDEX.md",
    ROOT / "docs" / "reference" / "INDEX.md",
    ROOT / "docs" / "requirements" / "INDEX.md",
]
CHECK_LINKS = [
    ROOT / "AGENTS.md",
    ROOT / "docs" / "README.md",
    ROOT / "docs" / "INDEX.md",
    ROOT / "docs" / "C001-用户需求与设计口径总表.md",
    ROOT / "docs" / "C001-APPENDIX-用户原话全录.md",
    ROOT / "docs" / "guides" / "DOC-MAINTENANCE.md",
    ROOT / "docs" / "guides" / "INDEX.md",
    ROOT / "docs" / "requirements" / "INDEX.md",
]


def links_of(path: Path):
    """返回 (目标绝对路径, 行号, 原始链接)；跳过代码块与模板示例。"""
    out = []
    fence = False
    for idx, line in enumerate(path.read_text(encoding="utf-8", errors="replace").splitlines(), 1):
        if line.strip().startswith("```"):
            fence = not fence
            continue
        if fence or line.lstrip().startswith("> ⚠") or "出处上下文：" in line:
            continue
        for m in re.finditer(r"\[[^\]]+\]\(([^)]+)\)", line):
            raw = m.group(1).split("#")[0].strip()
            if not raw or raw.startswith(("http://", "https://", "mailto:")):
                continue
            target = (path.parent / raw).resolve()
            out.append((target, idx, raw))
    return out


def main() -> int:
    errors = []
    tracked = subprocess.check_output(
        ["git", "ls-files", "-z", "docs"], cwd=ROOT
    ).decode("utf-8").split("\0")
    docs_md = sorted(
        ROOT / rel for rel in tracked
        if rel.endswith(".md") and not rel.startswith("docs/_local-legacy/")
    )
    registered = set()
    for idx in [INDEX] + SUB_INDEXES:
        if idx.exists():
            for target, _, _ in links_of(idx):
                registered.add(target)

    for p in docs_md:
        if p.resolve() not in registered:
            errors.append(f"黑户：{p.relative_to(ROOT)} 未在 docs/INDEX.md 或子 INDEX 登记")

    dead = []
    for p in CHECK_LINKS:
        if not p.exists():
            errors.append(f"缺失入口文档：{p.relative_to(ROOT)}")
            continue
        for target, line_no, raw in links_of(p):
            if not target.exists():
                dead.append(f"{p.relative_to(ROOT)}:{line_no} -> {raw}")
    errors.extend("死链：" + d for d in dead)

    ids = re.findall(r"^\|\s*(D\d+)\s*\|", INDEX.read_text(encoding="utf-8"), re.M)
    dups = sorted({i for i in ids if ids.count(i) > 1})
    if dups:
        errors.append("重复编号：" + ", ".join(dups))

    c001 = ROOT / "docs" / "C001-用户需求与设计口径总表.md"
    appendix = ROOT / "docs" / "C001-APPENDIX-用户原话全录.md"
    if not c001.exists() or "## 零、" not in c001.read_text(encoding="utf-8"):
        errors.append("C001 缺少 §零反复重申速查")
    if not appendix.exists() or len(appendix.read_text(encoding="utf-8").splitlines()) < 100:
        errors.append("C001-APPENDIX 用户原话全录缺失或内容异常")

    old_gap = ROOT / "audit" / "reference" / "GeoGenesis-参考项目缺口清单-20261210.md"
    if old_gap.exists():
        txt = old_gap.read_text(encoding="utf-8")
        if "作废" not in txt or "A 批" not in txt:
            errors.append("旧缺口清单 A 批未标注作废")

    if errors:
        print("DOC GUARD FAIL")
        for e in errors:
            print("  -", e)
        return 1
    print(f"DOC GUARD PASS: tracked_docs={len(docs_md)} ids={len(ids)} dead_links=0")
    return 0


if __name__ == "__main__":
    sys.exit(main())
