"""Verify every addon mixin target and injected member against the BBS source tree.

Run after changing the BBS version or adding a mixin:

    python scripts/audit/mixin_vs_bbs.py

Version-overlay mixins (`src/*/java-1.21.11/...`) are checked against the
1.21.11 BBS tree, everything else against `lib/bbs-fs-2.7-1.20.1`. Writes
build/audit/mixin_vs_bbs.txt and exits non-zero when a target class or injected
member cannot be resolved.
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
LIB_ROOTS = {
    "1.20": ROOT / "lib" / "bbs-fs-2.7-1.20.1" / "src",
    "1.21.11": ROOT / "lib" / "bbs-fs-1.21.11" / "src",
}
SRC = ROOT / "src"
OUT = ROOT / "build" / "audit" / "mixin_vs_bbs.txt"

VANILLA = {
    "ClientPlayerInteractionManager", "MinecraftClient", "ClientPlayerEntity",
    "Keyboard", "ModelPart", "Screen", "InGameHud",
}
SPECIAL_MEMBERS = {"<init>", "<clinit>"}


def read(path):
    return path.read_text(encoding="utf-8", errors="replace")


def index_lib(lib):
    index = {}
    for path in lib.rglob("*.java"):
        index.setdefault(path.stem, []).append(path)
    return index


def lib_files_for(index, target):
    if target in index:
        return index[target]
    return index.get(target.split("$")[0], [])


def members_of(paths):
    text = "\n".join(read(p) for p in paths)
    names = set(re.findall(r"\b(\w+)\s*\(", text))
    fields = set(re.findall(r"\b(\w+)\s*[;=]", text))
    return names, fields


def collect():
    indices = {key: index_lib(lib) for key, lib in LIB_ROOTS.items() if lib.is_dir()}
    missing_trees = [key for key, lib in LIB_ROOTS.items() if not lib.is_dir()]
    rows = []
    for path in sorted(SRC.rglob("*.java")):
        rel = path.relative_to(ROOT).as_posix()
        if "/mixin/" not in rel:
            continue
        tree = "1.21.11" if "/java-1.21.11/" in rel else "1.20"
        index = indices.get(tree)
        raw = read(path)
        match = re.search(r"@Mixin\s*\(\s*(?:value\s*=\s*)?\{?\s*([\w.$]+)", raw)
        target = match.group(1).replace(".class", "").split(".")[-1] if match else "?"
        base = target.split("$")[0]
        if base in VANILLA:
            rows.append((rel, target, "VANILLA", [], []))
            continue
        if index is None:
            rows.append((rel, target, "NO-LIB-TREE", [], []))
            continue
        paths = lib_files_for(index, target)
        if not paths:
            rows.append((rel, target, "TARGET-NOT-FOUND-IN-BBS", [], []))
            continue
        names, fields = members_of(paths)
        injections = re.findall(
            r"@(Inject|Redirect|ModifyVariable|WrapOperation|ModifyArg|"
            r"ModifyExpressionValue|Overwrite)\s*\(([^;]{0,400}?)\)",
            raw,
        )
        missing = []
        for kind, args in injections:
            method = re.search(r'method\s*=\s*"([^"]*)"', args)
            if not method:
                continue
            name = method.group(1).split("(")[0].strip()
            if name in SPECIAL_MEMBERS or name in names:
                continue
            missing.append(f"{kind}:{name}")
        shadows = re.findall(r"@(?:Shadow|Final)\s*\n\s*[^\n]*?(\w+)\s*[;(]", raw)
        unresolved = [s for s in shadows if s not in fields and s not in names]
        status = "OK" if not missing and not unresolved else "CHECK"
        rows.append((rel, target, status, missing, unresolved))
    return rows, missing_trees


def main():
    rows, missing_trees = collect()
    counts = {}
    for row in rows:
        counts[row[2]] = counts.get(row[2], 0) + 1
    header = f"mixins={len(rows)}  " + "  ".join(f"{k}={v}" for k, v in sorted(counts.items()))
    OUT.parent.mkdir(parents=True, exist_ok=True)
    lines = [header, ""]
    for rel, target, status, missing, unresolved in sorted(rows, key=lambda r: (r[2], r[0])):
        if status == "OK":
            continue
        lines.append(f"{status:<14} {rel.replace('src/', '', 1):<52} {target:<34}")
        if missing:
            lines.append(f"     missing members: {', '.join(missing)}")
        if unresolved:
            lines.append(f"     unresolved @Shadow: {', '.join(unresolved)}")
    OUT.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(header)
    for key in missing_trees:
        print(f"warning: no BBS tree for {key} ({LIB_ROOTS[key]})")
    print(f"report: {OUT.relative_to(ROOT)}")
    problems = sum(counts.get(k, 0) for k in ("CHECK", "TARGET-NOT-FOUND-IN-BBS", "NO-LIB-TREE"))
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
