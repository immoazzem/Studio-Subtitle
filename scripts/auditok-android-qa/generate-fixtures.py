"""Produce the SHA-pinned PCM fixtures from the neutral CC BY 4.0 FLEURS clip."""
from array import array
from hashlib import sha256
import math
from pathlib import Path
import struct
import sys
import wave

root = Path(__file__).resolve().parent
source = (root / "neutral-ja.f32").read_bytes()
assert sha256(source).hexdigest() == "826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd"
def f32(value):
    return struct.unpack("<f", struct.pack("<f", value))[0]
def as_pcm(samples):
    pcm = array("h", (int(f32(x * 32767)) for x in samples))
    if sys.byteorder != "little":
        pcm.byteswap()
    return pcm.tobytes()
def write(name, pcm):
    with wave.open(str(root / name), "wb") as w:
        w.setparams((1, 2, 16000, 0, "NONE", "not compressed"))
        w.writeframes(pcm)
clip = as_pcm(x for x, in struct.iter_unpack("<f", source))
write("chapters.wav", clip * 2 + bytes(12 * 16000 * 2) + clip * 2)
tone = as_pcm(f32(.20 * math.sin(i * .03)) for i in range(14 * 16000))
write("fine-synthetic.wav", (tone + bytes(20000 * 2)) * 3 + tone)
