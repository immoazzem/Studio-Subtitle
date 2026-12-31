"""Fail closed on missing/wrong native bridge, incompatible ELF or packaged weights."""
import struct
import sys
import zipfile

abi = sys.argv[2] if len(sys.argv) > 2 else "arm64-v8a"
machine = {"arm64-v8a": 183, "x86_64": 62}[abi]
with zipfile.ZipFile(sys.argv[1]) as apk:
    names = apk.namelist()
    libs = [n for n in names if n.endswith("/libstudiosubtitle_tinyasr.so")]
    assert libs == [f"lib/{abi}/libstudiosubtitle_tinyasr.so"], libs
    assert not any(n.endswith((".tzf", ".tzf.gz", "/silero_vad.onnx", "/silero_vad.onnx.gz")) for n in names), "TinyASR weights must be downloaded separately"
    elf = apk.read(libs[0])
    assert elf[:6] == b"\x7fELF\x02\x01" and struct.unpack_from("<H", elf, 18)[0] == machine, "Wrong ELF ABI"
    phoff = struct.unpack_from("<Q", elf, 32)[0]
    phentsize, phnum = struct.unpack_from("<HH", elf, 54)
    assert phentsize == 56 and 0 < phnum < 1024 and phoff + phentsize * phnum <= len(elf)
    load = [struct.unpack_from("<IIQQQQQQ", elf, phoff+i*phentsize) for i in range(phnum)]
    load = [p for p in load if p[0] == 1]  # PT_LOAD
    assert load and all(p[-1] == 16384 and p[2] % p[-1] == p[3] % p[-1] for p in load), "TinyASR ELF must support 16 KiB page alignment"
print(f"TinyASR APK: {abi} bridge with 16 KiB alignment, no TinyASR weights")
