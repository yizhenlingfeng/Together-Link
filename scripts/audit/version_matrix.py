"""Check whether the members we inject exist in every supported BBS source tree.

Run after changing the BBS version:

    python scripts/audit/version_matrix.py

Writes build/audit/version_matrix.txt and prints the matrix. MISSING cells are
printed but do not fail the run: a member may legitimately exist only in some
version lines (see the `only` column in CHECKS).
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
LIBROOT = ROOT / "lib"
VERSIONS = ["bbs-fs-2.6-1.20.1", "bbs-fs-2.7-1.20.1", "bbs-fs-1.21.11"]
OUT = ROOT / "build" / "audit" / "version_matrix.txt"

# (class, [methods], only=[versions where the member is expected])
CHECKS = [
    ("KeyframeChannel", ["putLoop", "removeLoop", "copyKeyframes", "dropRepeats", "fromData"], None),
    ("Keyframe", ["setMotionShift", "setTick", "setDuration", "copyOverExtra", "setStyle"], None),
    ("MorphRenderer", ["renderPlayer"], ["bbs-fs-2.6-1.20.1", "bbs-fs-2.7-1.20.1"]),
    ("MorphRenderer", ["collectPlayer"], ["bbs-fs-1.21.11"]),
    ("UIKeyframeDopeSheet", ["renderSheetKeyframeShapes"], None),
    ("UIFilmPanel", ["fill", "fillData", "dupeData", "applyRecordedKeyframes"], None),
    ("UIClips", ["addClip", "pasteClips", "cut", "removeSelected", "shiftToCursor", "handleRightClick"], None),
    ("UIReplayList", ["pasteReplay", "fromModelBlock", "addReplay", "fromCamera", "dupeReplay",
                      "applyReplayCategory"], None),
    ("ServerNetwork", ["handleManagerDataPacket", "handleModelBlockFormPacket", "handleSyncData"], None),
    ("FilmRepository", ["load"], None),
    ("ModelManager", ["saveModel"], None),
    ("ValueChangeUndo", ["resolveValue", "undo", "redo"], None),
    ("PermissionUtils", ["arePanelsAllowed"], None),
    ("FormStableIds", ["rewriteTrackKey"], None),
    ("PacketCrusher", ["receive"], None),
    ("ModelBlockEntity", ["toUpdatePacket", "updateForm"], None),
]


def read(path):
    return path.read_text(encoding="utf-8", errors="replace")


def locate(version, cls):
    base = LIBROOT / version / "src"
    return sorted(base.rglob(f"{cls}.java")) if base.is_dir() else []


def main():
    versions = [v for v in VERSIONS if (LIBROOT / v / "src").is_dir()]
    if not versions:
        sys.exit(f"no BBS source trees under {LIBROOT}")
    missing = []
    rows = []
    for cls, methods, only in CHECKS:
        expected = only or versions
        for method in methods:
            row = [f"{cls}.{method}"]
            for version in versions:
                if version not in expected:
                    row.append("n/a")
                    continue
                hits = locate(version, cls)
                if not hits:
                    row.append("no-class")
                else:
                    text = "\n".join(read(p) for p in hits)
                    row.append("yes" if re.search(rf"\b{re.escape(method)}\s*\(", text) else "MISSING")
            for version, cell in zip(versions, row[1:]):
                if cell == "MISSING":
                    missing.append(f"{row[0]} @ {version}")
            rows.append(row)
    OUT.parent.mkdir(parents=True, exist_ok=True)
    width = max(len(r[0]) for r in rows) + 2
    lines = [f"{'member':<{width}}" + " ".join(f"{v:<16}" for v in versions)]
    for row in rows:
        lines.append(f"{row[0]:<{width}}" + " ".join(f"{cell:<16}" for cell in row[1:]))
    OUT.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print("\n".join(lines))
    print(f"\nreport: {OUT.relative_to(ROOT)}")
    if missing:
        print("\nMISSING (unexpected) members:")
        for item in missing:
            print(f"  {item}")
    sys.exit(1 if missing else 0)


if __name__ == "__main__":
    main()
