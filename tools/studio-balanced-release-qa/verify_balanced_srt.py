"""Check an Android-exported SRT against independently timed fixture anchors."""
import argparse
import json
import re
import sys
from pathlib import Path

STAMP = r"([0-9]{2,}):([0-5][0-9]):([0-5][0-9]),([0-9]{3})"
RANGE = re.compile(rf"{STAMP}[ \t]+-->[ \t]+{STAMP}")

def millis(parts):
    h, m, s, ms = map(int, parts)
    return ((h * 60 + m) * 60 + s) * 1000 + ms

def read_cues(path, duration):
    data = path.read_text(encoding="utf-8-sig").strip()
    if not data:
        raise ValueError("no cues in export")
    cues = []
    for i, block in enumerate(re.split(r"\n[ \t]*\n+", data), start=1):
        lines = block.splitlines()
        if len(lines) < 3 or not re.fullmatch(r"[0-9]+", lines[0].strip()):
            raise ValueError(f"invalid cue {i}")
        if lines[0].strip() != str(i):
            raise ValueError(f"cue {i} has invalid sequence number")
        timing = RANGE.fullmatch(lines[1].strip())
        if not timing or not any(line.strip() for line in lines[2:]):
            raise ValueError(f"invalid cue {i} timing or empty text")
        start = millis(timing.groups()[:4])
        end = millis(timing.groups()[4:])
        if not start < end <= duration:
            raise ValueError(f"cue {i} outside media duration or nonpositive")
        if cues and start < cues[-1][0]:
            raise ValueError(f"cue {i} starts before the preceding cue")
        cues.append((start, end))
    return cues

def validate(srt, reference):
    fixture = json.loads(reference.read_text(encoding="utf-8"))
    if not isinstance(fixture, dict):
        raise ValueError("invalid fixture object")
    duration = fixture.get("duration_ms")
    tolerance = fixture.get("tolerance_ms")
    anchors = fixture.get("anchors")
    if (type(duration) is not int or duration <= 0 or type(tolerance) is not int
            or not 0 <= tolerance < duration or not isinstance(anchors, list) or not anchors):
        raise ValueError("invalid fixture duration, tolerance or anchors")
    cues = read_cues(srt, duration)
    cursor = 0
    prior = -1
    for i, anchor in enumerate(anchors, start=1):
        if not isinstance(anchor, dict):
            raise ValueError(f"invalid fixture anchor {i}")
        start = anchor.get("start_ms")
        end = anchor.get("end_ms")
        if (type(start) is not int or type(end) is not int
                or not 0 <= start < end <= duration or start < prior):
            raise ValueError(f"invalid fixture anchor {i}")
        prior = start
        while cursor < len(cues):
            a, b = cues[cursor]
            cursor += 1
            if a > start + tolerance:
                raise ValueError(f"anchor {i} missing at {start}–{end} ms")
            if abs(a - start) <= tolerance and abs(b - end) <= tolerance:
                break
        else:
            raise ValueError(f"anchor {i} missing at {start}–{end} ms")
    return len(cues), len(anchors)

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("export", type=Path)
    parser.add_argument("fixture", type=Path)
    args = parser.parse_args()
    try:
        cues, anchors = validate(args.export, args.fixture)
    except OSError:
        print("FAIL could not read export or fixture", file=sys.stderr)
        return 1
    except (UnicodeError, json.JSONDecodeError):
        print("FAIL invalid export or fixture encoding/format", file=sys.stderr)
        return 1
    except ValueError as exc:
        print(f"FAIL {exc}", file=sys.stderr)
        return 1
    print(f"PASS cues={cues} anchors={anchors}")
    return 0

if __name__ == "__main__":
    sys.exit(main())
