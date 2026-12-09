#!/usr/bin/env python3
"""Print the screen centre "x y" of the first UI node whose text or
content-desc matches a pattern, from a `uiautomator dump` XML file.

    tools/android/ui_find.py UI_XML PATTERN

PATTERN is a case-insensitive regular expression. Prints nothing and exits 1
when no node matches. Used by emulator_smoke.sh to drive the file picker.
"""
import re
import sys
import xml.etree.ElementTree as ET


def main() -> int:
    if len(sys.argv) != 3:
        print(__doc__, file=sys.stderr)
        return 2
    try:
        root = ET.parse(sys.argv[1]).getroot()
    except (OSError, ET.ParseError):
        return 1
    pattern = re.compile(sys.argv[2], re.IGNORECASE)
    for node in root.iter("node"):
        label = node.get("text", "") or node.get("content-desc", "")
        if not label or not pattern.search(label):
            continue
        bounds = re.findall(r"\d+", node.get("bounds", ""))
        if len(bounds) != 4:
            continue
        x1, y1, x2, y2 = map(int, bounds)
        print((x1 + x2) // 2, (y1 + y2) // 2)
        return 0
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
