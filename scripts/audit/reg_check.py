"""Check that mixin configs and mixin sources agree.

Run after adding, renaming, or deleting a mixin:

    python scripts/audit/reg_check.py

Reports mixin classes missing from the four mixins.json files, and registered
names that have no source file. Exits non-zero on any mismatch.
"""
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "src"
CONFIGS = [
    "src/main/resources/bbs-together.mixins.json",
    "src/client/resources/bbs-together.client.mixins.json",
    "src/main/resources-1.21.11/bbs-together.mixins.json",
    "src/client/resources-1.21.11/bbs-together.client.mixins.json",
]


def main():
    sources = {}
    for path in SRC.rglob("*.java"):
        sources[path.stem] = path.relative_to(ROOT).as_posix()

    registered = set()
    for rel in CONFIGS:
        path = ROOT / rel
        if not path.is_file():
            print(f"missing config: {rel}")
            continue
        data = json.loads(path.read_text(encoding="utf-8"))
        names = list(data.get("mixins", [])) + list(data.get("client", [])) + list(data.get("server", []))
        registered.update(names)
        print(f"{rel}: {len(names)} entries")
        for name in names:
            if name not in sources:
                print(f"  registered but no source file: {name}")

    on_disk = {name for name, rel in sources.items() if "/mixin/" in rel}
    unregistered = sorted(on_disk - registered)
    ghosts = sorted(registered - set(sources))
    print(f"\nmixin classes on disk: {len(on_disk)}, registered: {len(registered)}")
    print(f"on disk but never registered: {len(unregistered)}")
    for name in unregistered:
        print(f"  {sources[name]}")
    print(f"registered but no source file: {len(ghosts)}")
    for name in ghosts:
        print(f"  {name}")
    sys.exit(1 if unregistered or ghosts else 0)


if __name__ == "__main__":
    main()
