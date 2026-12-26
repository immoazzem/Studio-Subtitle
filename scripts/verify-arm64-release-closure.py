"""Inspect the actual unsigned APK, not intermediate ELF files."""
import re, sys, subprocess, tempfile, zipfile
from pathlib import Path

def run(*args):
    return subprocess.check_output(args, text=True)

with zipfile.ZipFile(sys.argv[1]) as z, tempfile.TemporaryDirectory() as tmp:
    entries = [n for n in z.namelist() if n.startswith("lib/") and n.endswith(".so")]
    libs = {n.split("/")[-1] for n in entries}
    assert entries and len(entries) == len(libs)
    assert all(n.startswith("lib/arm64-v8a/") for n in entries)
    need = {"libstudiosubtitle_jni.so", "libstudiosubtitle_translate.so", "libstudiosubtitle_classic_ct2.so", "libstudiosubtitle_firered_fbank.so", "libonnxruntime.so", "libonnxruntime4j_jni.so", "libc++_shared.so"}
    assert need <= libs, need - libs
    # NDK API-28 platform stubs, not arbitrary exemptions for missing dependencies.
    syslibs = {p.name for p in Path(sys.argv[2]).glob("*.so")}
    assert "liblog.so" in syslibs
    exports = set()
    for name in entries:
        path = Path(tmp) / Path(name).name
        path.write_bytes(z.read(name))
        assert "AArch64" in run("readelf", "-h", path)
        loads = [int(l.split()[-1],16) for l in run("readelf","-lW",path).splitlines() if l.strip().startswith("LOAD ")]
        assert loads and min(loads) >= 16384, (name,loads)
        deps = set(re.findall(r"\(NEEDED\).*?\[(.*?)\]", run("readelf","-dW",path)))
        assert deps <= libs | syslibs, (name,deps-libs-syslibs)
        exports.update(re.findall(r"\bJava_com_studiosubtitle_\w+",run("nm","-D","--defined-only",path)))
        print(name, min(loads), sorted(deps))
    # Compare against compiled bridge entry points declared in the project.
    symbols = set()
    for src in Path("app/src/main/cpp").rglob("*.cpp"):
        symbols.update(re.findall(r"\bJava_com_studiosubtitle_\w+",src.read_text()))
    assert len(symbols) >= 36 and symbols <= exports, (len(symbols),symbols-exports)
    assert not any(n.endswith((".gguf",".onnx",".safetensors",".pt",".ort",".keystore",".jks")) for n in z.namelist())
    print(f"{len(entries)} ARM64 libraries; {len(symbols)} project JNI exports verified")
