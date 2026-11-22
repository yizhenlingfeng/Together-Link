"""Check the language key sets used by TogetherLink.

Run after touching lang files, assets/strings, or any `bbs_together.*` literal:

    python scripts/audit/i18n_scan.py

Checks en/zh parity for both tables, java literals missing from both tables,
and keys that no static literal references (dynamic keys are expected).
"""
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
RES = ROOT / "src" / "main" / "resources" / "assets" / "bbs_together"
KEY_PATTERN = re.compile(r'"((?:bbs_together\.)[A-Za-z0-9_.]+)"')


def load(path):
    return json.loads(path.read_text(encoding="utf-8"))


def main():
    strings_en = load(RES / "assets" / "strings" / "en_us.json")
    strings_zh = load(RES / "assets" / "strings" / "zh_cn.json")
    lang_en = load(RES / "lang" / "en_us.json")
    lang_zh = load(RES / "lang" / "zh_cn.json")
    print(f"strings en/zh: {len(strings_en)}/{len(strings_zh)}   lang en/zh: {len(lang_en)}/{len(lang_zh)}")
    print(f"strings key diff en-zh: {sorted(set(strings_en) - set(strings_zh))}")
    print(f"strings key diff zh-en: {sorted(set(strings_zh) - set(strings_en))}")
    print(f"lang key diff en-zh: {sorted(set(lang_en) - set(lang_zh))}")
    print(f"lang key diff zh-en: {sorted(set(lang_zh) - set(lang_en))}")

    used = set()
    for path in (ROOT / "src").rglob("*.java"):
        used |= set(KEY_PATTERN.findall(path.read_text(encoding="utf-8", errors="replace")))
    print(f"\nstatic key literals found in java: {len(used)}")

    all_keys = set(strings_en) | set(lang_en)
    for label, table in (("strings", strings_en), ("lang", lang_en)):
        unused = sorted(k for k in table if k not in used)
        print(f"\n{label} keys never referenced (may be dynamic): {len(unused)}")
        for key in unused:
            print(f"  {key}")

    # Concat prefixes ("bbs_together.bbsop.level." + value) and UI-state keys
    # (splitter sizes) are built at runtime, so only report them.
    missing = sorted(k for k in used if k not in all_keys)
    print(f"\njava keys missing from both tables (may be dynamic/UI state): {len(missing)}")
    for key in missing:
        print(f"  {key}")

    broken = (
        set(strings_en) != set(strings_zh)
        or set(lang_en) != set(lang_zh)
    )
    sys.exit(1 if broken else 0)


if __name__ == "__main__":
    main()
