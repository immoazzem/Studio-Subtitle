"""Cross-check the final unsigned release DEX against final ARM64 .so files.
Uses the pinned Android build-tools disassembler; does not execute the APK or inspect keys.
"""
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import zipfile

apk, dexdump = sys.argv[1:]
owner = "Lcom/studiosubtitle/"
ctrl = owner+"NativeDecodeControl;"
asr = owner+"NativeAsr;"
ort = "Lai/onnxruntime/OrtSession"
native = {}
seen_methods = set()
invokes = set()
exports = set()

controlled = {
    (asr,"detectWithSettings","(J[FFFF"+ctrl+")[F"):"libstudiosubtitle_jni.so",
    (asr,"chronosVadProbabilities","(J[F"+ctrl+")[F"):"libstudiosubtitle_jni.so",
    (owner+"StudioTextTranslator;","nativeOpenVerified","(Ljava/lang/String;II"+ctrl+")J"):"libstudiosubtitle_translate.so",
    (owner+"StudioTextTranslator;","nativeTranslate","(J[B"+ctrl+")[B"):"libstudiosubtitle_translate.so",
}
controlled_calls = set()
controlled_elf = {}

def jni_name(s):
    return "".join({"_":"_1", ";":"_2", "[":"_3", "/":"_"}.get(c,c if c.isascii() and c.isalnum() else "_0%04x"%ord(c)) for c in s)

with zipfile.ZipFile(apk) as z, tempfile.TemporaryDirectory() as tmp:
    for n in z.namelist():
        p=Path(tmp)/Path(n).name
        if n.startswith("lib/") and n.endswith(".so"):
            p.write_bytes(z.read(n))
            syms=subprocess.check_output(["nm","-D","--defined-only",p],text=True)
            assert not re.search(r"\bssqa_\w+",syms), n
            names = {x.split()[-1].split("@")[0] for x in syms.splitlines() if x.split()}
            exports.update(names)
            if p.name in controlled.values():
                controlled_elf[p.name] = names
                binary = p.read_bytes()
                assert b"update\0" in binary and b"(I)Z\0" in binary, (n,"callback lookup strings")
                assert b"/cache/hymt-load-control/" not in binary and b"/cache/firered-control/" not in binary,n
                assert not re.search(r"\bfireqa_\w+|\bhyqa\w+",syms),n
            continue
        if not re.fullmatch(r"classes\d*\.dex",n):
            continue
        data=z.read(n);p.write_bytes(data)
        assert all(s not in data for s in (b"Lcom/studiosubtitle/WhisperSegRunWitness;",b"fixture.invalid/bounded-detector",b"fixture.invalid/empty-whisper",b"fixture.invalid/neutral-hunyuan",b"Lcom/studiosubtitle/HyMtLoadControlJourneyTest;",b"Lcom/studiosubtitle/FireRedNativeControlJourneyTest;"))
        c=name=t=""
        with subprocess.Popen([dexdump,"-d",str(p)],stdout=subprocess.PIPE,text=True,errors="replace") as proc:
            for line in proc.stdout:
                if "Class descriptor" in line:
                    c = line.split("'")[1]
                    name=t=""
                elif c.startswith(owner):
                    if m:=re.match(r"\s*name\s*:\s*'([^']+)'",line):
                        name=m[1];t=""
                    elif m:=re.match(r"\s*type\s*:\s*'([^']+)'",line):
                        t=m[1]
                    elif t.startswith("(") and re.match(r"\s*access\s*:",line):
                        seen_methods.add((c,name,t))
                        if "NATIVE" in line:
                            native[c,name,t]="Java_"+jni_name(c[1:-1])+"_"+jni_name(name)
                        name=t=""
                    if "invoke-" in line and (c.startswith(asr[:-1]) or c.startswith(owner+"StudioTextTranslator")):
                        for cls, method, desc in controlled:
                            if re.search(re.escape(cls[:-1])+r";?\."+re.escape(method+":"+desc),line):
                                controlled_calls.add((cls,method,desc))
                    if c.startswith(owner+"WhisperSegRuntime") and "invoke-" in line:
                        if re.search(r"OrtSession\$RunOptions;?\.setTerminate:\(Z\)V",line):
                            invokes.add("RunOptions.setTerminate(boolean)")
                        if re.search(r"OrtSession;?\.run:\(Ljava/util/Map;Ljava/util/Set;Lai/onnxruntime/OrtSession\$RunOptions;\)",line):
                            invokes.add("OrtSession.run(Map,Set,RunOptions)")
            assert proc.wait()==0,(n,proc.returncode)

assert (asr,"decode","(J[F"+ctrl+")[B") in native,(asr,"decode",[(k) for k in native if k[1]=="decode"])
assert (ctrl,"update","(I)Z") in seen_methods, ctrl
assert all(symbol in exports or (symbol+"__"+jni_name(k[2].split(")")[0][1:])) in exports for k,symbol in native.items()), [(k,v) for k,v in native.items() if v not in exports]
assert len(native)>=30,len(native)
assert invokes=={"RunOptions.setTerminate(boolean)","OrtSession.run(Map,Set,RunOptions)"},invokes
assert any(s.startswith("Java_ai_onnxruntime_OrtSession_00024RunOptions_setTerminate") for s in exports)
print("DEX native declarations mapped to actual ARM64 ELF:",len(native))
print("Shipping NativeAsr.decode (J[F"+ctrl+")[B and callback update(I)Z present.")
print("Shipping WhisperSeg DEX instructions:",sorted(invokes),"; RunOptions termination JNI exported; no QA probes, fixture URLs or witness class.")

assert set(controlled) <= set(native),("Missing or stale native DEX declaration",set(controlled)-set(native))
assert controlled_calls == set(controlled),("Missing shipping DEX invocation",set(controlled)-controlled_calls)
for key,soname in controlled.items():
    assert native[key] in controlled_elf[soname], (key,soname,"exact short export not present in intended library")
    print("CONTROL-ABI final DEX declaration+call and intended ARM64 ELF:",key,soname)
