"""Six neutral transport fixtures; valid per-byte times, no word-only packets, no expected results in JNI."""
from pathlib import Path
import struct
import sys

LONG = "港、港、港、駅"
SHORT = "港、駅"
DIALOGUE = "すみません、佐藤さん"
LABELS = [LONG, LONG, LONG, SHORT, SHORT, DIALOGUE]
STARTS = [900, 2000, 3100, 4200, 5300, 6400]

def tokens(label):
    # Each of the alphabet's individual UTF-8 bytes is representable by byte-level BPE.
    # Hold partial characters at their onset until the last byte completes the character.
    for i, ch in enumerate(label):
        body = ch.encode()
        a = 5 + 55 * i // len(label)
        b = 5 + 55 * (i + 1) // len(label)
        for j, byte in enumerate(body):
            yield a, (b if j + 1 == len(body) else a), bytes([byte])

def record(a, b, raw):
    return struct.pack("<qqi", a, b, len(raw)) + raw

if __name__ == "__main__":
    headers = []
    for i, label in enumerate(LABELS, 1):
        rows = list(tokens(label))
        assert b"".join(raw for _, _, raw in rows) == label.encode()
        packet = (struct.pack("<i", 1) + record(0, 68, label.encode()) + struct.pack("<i", len(rows))
                  + b"".join(record(a, b, t) for a, b, t in rows))
        headers.append(f"static const unsigned char packet{i}[]={{" + ",".join(map(str,packet)) + "};")
    Path(sys.argv[1]).write_text("\n".join(headers) + "\n")
