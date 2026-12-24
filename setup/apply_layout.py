"""Apply an exported face layout to the Open source tree before a build."""
import argparse
import json
import math
import re
from pathlib import Path

SOURCE = Path(__file__).resolve().parents[1] / "app/src/main/java/ai/nolee/notetaker/ui/scribble/ScribbleFace.kt"


def apply_layout(text, data):
    for mode, width, height in (("portrait", 408, 502), ("landscape", 502, 408)):
        start = text.index("private val " + mode.title() + " = Layout(")
        stop = text.index("\n)", start)
        block = text[start:stop]
        positions = data[mode]
        expected = set(re.findall(r"(\w+) = Pose\(", block)) - {"steps"}
        if set(positions) != expected:
            raise ValueError("Unexpected elements in " + mode)
        for key in expected:
            x, y, angle = positions[key]
            if not all(type(n) in (float, int) and math.isfinite(n) for n in (x, y, angle)):
                raise ValueError("Invalid coordinates for " + key)
            if not (0 <= x <= width and 0 <= y <= height and -180 <= angle <= 180):
                raise ValueError("Out of bounds: " + key)
            args = ", ".join(f"{v:g}f" for v in (x, y, angle))
            block = re.sub(r"\b" + key + r" = Pose\([^)]+\)", key + " = Pose(" + args + ")", block)
        text = text[:start] + block + text[stop:]
    return text


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("layout", type=Path)
    parser.add_argument("--check", action="store_true", help="Validate without changing the source")
    args = parser.parse_args()
    updated = apply_layout(SOURCE.read_text(encoding="utf8"), json.loads(args.layout.read_text(encoding="utf8")))
    if not args.check:
        SOURCE.write_bytes(updated.encode("utf8"))
    print("Validated both layouts." if args.check else "Updated both layouts. Rebuild the app to install them.")
