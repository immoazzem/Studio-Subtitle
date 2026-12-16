"""Check inference runtime packaging without model weights or Android telemetry."""
import os
import pathlib
import subprocess
import sys
import tempfile
import zipfile

apk = pathlib.Path(sys.argv[1])
with zipfile.ZipFile(apk) as z, tempfile.TemporaryDirectory() as tmp:
    libs = set(z.namelist())
    for name in ("libonnxruntime.so", "libonnxruntime4j_jni.so"):
        path = pathlib.Path(tmp) / name
        path.write_bytes(z.read("lib/arm64-v8a/" + name))
        elf = subprocess.check_output(["readelf", "-lW", path], text=True)
        align = [int(row.split()[-1], 16) for row in elf.splitlines() if row.lstrip().startswith("LOAD ")]
        assert align and min(align) >= 16384, f"{name} is not 16 KiB aligned"
    assert not any(p.endswith(".onnx") for p in libs), "Model weights must remain a separate download"
    assert "assets/notices/ONNXRUNTIME-LICENSE" in libs
    assert "assets/notices/ONNXRUNTIME-THIRD-PARTY-NOTICES.txt" in libs
sdk = pathlib.Path(os.environ["ANDROID_HOME"])
aapt = sdk / "build-tools/35.0.0/aapt"
manifest = subprocess.check_output([aapt, "dump", "xmltree", apk, "AndroidManifest.xml"], text=True)
assert "ai.onnxruntime.TelemetryInitializer" not in manifest, "Do not include automatic telemetry"
print("Verified ARM64 WhisperSeg loader, 16 KiB alignment, no bundled weights or telemetry initializer")
