"""Input-only, neutral, valid byte-token replies for ordinary saved-project instrumentation."""
from pathlib import Path
import struct
import sys
from repetition_fixture import STARTS, record, tokens

MIXED = ["切。", "切、切、切、", "切符。", "はいはい。", "はい、佐藤さん", "すみません、佐藤さん"]
ONLY = ["切。", "切、切、切、", "ふっ。", "切。", "切、切、切、", "ふっ。"]

def emit(labels, prefix):
    lines = []
    for i, label in enumerate(labels, 1):
        rows = list(tokens(label))
        assert b"".join(raw for _, _, raw in rows) == label.encode()
        assert all(0 <= a <= b <= 68 for a, b, _ in rows)
        packet = (struct.pack("<i", 1) + record(0, 68, label.encode()) + struct.pack("<i", len(rows))
                  + b"".join(record(a, b, raw) for a, b, raw in rows))
        lines.append(f"static const unsigned char {prefix}{i}[]={{" + ",".join(map(str,packet)) + "};")
    return lines

if __name__ == "__main__":
    Path(sys.argv[1]).write_text("\n".join(emit(MIXED, "packet") + emit(ONLY, "only")) + "\n")
