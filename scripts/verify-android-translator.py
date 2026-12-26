"""Verify both native engines coexist in the production ARM64 APK."""
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

with zipfile.ZipFile(sys.argv[1]) as archive:
    libs = set(archive.namelist())
    asr = "lib/arm64-v8a/libstudiosubtitle_jni.so"
    translation = "lib/arm64-v8a/libstudiosubtitle_translate.so"
    assert asr in libs and translation in libs, "APK is missing one of the native engines"
    assert not any(name.lower().endswith(".gguf") for name in libs), "Model weights should be separate"
    assert "lib/arm64-v8a/libc++_shared.so" in libs, "C++ runtime not packaged"
    with tempfile.TemporaryDirectory() as work:
        library = Path(work) / "translate.so"
        library.write_bytes(archive.read(translation))
        p = subprocess.run(["nm", "-D", "--defined-only", str(library)], capture_output=True, text=True, check=True)
        symbols = {line.split()[-1].split("@", 1)[0] for line in p.stdout.splitlines() if line.split()}
        prefix = "Java_com_studiosubtitle_StudioTextTranslator_"
        expected = {prefix + entry for entry in ("nativeOpenVerified", "nativeTranslate", "nativeClose")}
        assert symbols == expected or symbols == expected | {"STUDIO_TRANSLATE_1"}, symbols
        elf = subprocess.run(["readelf", "-lW", str(library)], capture_output=True, text=True, check=True)
        loads = [line.split()[-1] for line in elf.stdout.splitlines() if line.lstrip().startswith("LOAD ")]
        assert loads and all(int(n, 16) >= 16384 for n in loads), loads
print("Native translator is in the APK, 16 KiB page compatible, with isolated JNI symbols")
