"""Verify APK contents; linker/public ABI is verified while building the bridge."""
import sys
import zipfile
with zipfile.ZipFile(sys.argv[1]) as apk:
    names=apk.namelist()
    libs=[n for n in names if n.endswith("/libstudiosubtitle_classic_ct2.so")]
    assert libs==["lib/arm64-v8a/libstudiosubtitle_classic_ct2.so"], libs
    assert not any(n.rsplit("/",1)[-1] in {"model.bin","vocabulary.txt","tokenizer.json","silero_vad_v6.onnx","silero.onnx","stable-silero.onnx","stable-silero.jit","silero_vad.onnx","silero_vad.jit"} for n in names), "Classic preview model files must not be bundled"
    data=apk.read(libs[0])
    assert data[:6]==b"\x7fELF\x02\x01" and int.from_bytes(data[18:20],"little")==183, "Expected AArch64 ELF"
print("Classic CT2 APK: exactly one ARM64 bridge; no CT2 or Silero weights")
