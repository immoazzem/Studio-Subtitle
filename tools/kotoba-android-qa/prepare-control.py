"""Disposable, synthetic test input only. No external model/audio/oracle downloads."""
from pathlib import Path
import hashlib, os, struct, wave
assert os.environ.get("GITHUB_ACTIONS") == "true" and os.environ.get("GITHUB_REF") == "refs/heads/qa/kotoba-android-offline"
out=Path(os.environ["RUNNER_TEMP"])
kt=Path("app/src/main/java/com/studiosubtitle")
def update(path, old, new):
    text=path.read_text()
    assert text.count(old)==1, str(path)
    path.write_text(text.replace(old,new))
# Generated locally. Multiple 128 KiB copy buffers exercise intermediate percentages;
# the header and padding are explicitly not a trained model.
sp=b"QA control Kotoba bytes" + bytes(64*1024*1024)
det=b"QA control FireRed VAD"
(out/"kotoba-control.bin").write_bytes(sp)
(out/"vad-control.gguf").write_bytes(det)
def pin(body):
    return str(len(body))+', "'+hashlib.sha256(body).hexdigest()+'"'
update(kt/"StudioPresets.kt",'537819875, "4a3b92192b5d3578ff854a5876213e2e27af0c2d357492c2d14271e82c303658"',pin(sp))
update(kt/"StudioPresets.kt",'name, "https://huggingface.co/kotoba-tech/kotoba-whisper-v2.0-ggml/resolve/e3a0cf6a62b95911703cfb97d819292e058f12c3/" + name, bytes, sha',
       'name, if (name.endsWith("-q5_0.bin")) "https://fixture.invalid/kotoba" else "https://fixture.invalid/unused", bytes, sha')
import re
v=kt/"StudioJobs.kt"
text=v.read_text()
expr=r'(val vad = Model\("firered-vad.gguf",\s*)"https://huggingface\.co/[^"]+",\s*2357952, "72d37db1a5d2a9db386d1452b3f54d13f97bea79710105fc65acd050ea7db600"\)'
text,n=re.subn(expr,lambda m: m[1]+'"https://fixture.invalid/vad", '+pin(det)+')',text)
assert n==1
v.write_text(text)
with wave.open(str(out/'control.wav'),'wb') as w:
    w.setparams((1,2,16000,0,"NONE","not compressed")); w.writeframes(bytes(2*144000))
# Reuse the existing explicitly controlled test JNI but make the gate visible even
# when the production worker opens a temporary verified-descriptor symlink directory.
old=Path("tools/pipeline-live-qa/staged_recognizer.c").read_text()
assert old.count('8 * 16000')==1
old=old.replace('8 * 16000','9 * 16000').replace('eight-second','nine-second')
a=old.index('    char gate[PATH_MAX + 16];')
b=old.index('    // The x86_64 QA ABI',a)
old=old[:a]+'''    const char *gate="/data/user/0/com.studiosubtitle/cache/kotoba-control-release";
    FILE *ready=fopen("/data/user/0/com.studiosubtitle/cache/kotoba-control-ready","w");
    if (!ready) { fail(env,"Missing QA cache"); return NULL; } fputs("ready",ready); fclose(ready);
    for (int ticks=0;access(gate,F_OK)!=0;++ticks) {
        if(errno!=ENOENT || ticks>2000) { fail(env,"Controlled decoder was not released"); return NULL; }
        usleep(20000);
    }
'''+old[b:]
(out/"controlled.c").write_text(old)
print("Staged locally generated 64 MiB + 23 speech-fixture bytes and 22 detector-fixture bytes, silent audio, explicit controlled JNI. This is not ASR inference.")
