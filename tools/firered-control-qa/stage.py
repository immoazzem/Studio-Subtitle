"""Observe the real pinned FireRed detector; never manufacture its status, output, or checkpoints."""
import hashlib, os, re, wave
from pathlib import Path

assert os.environ.get("GITHUB_ACTIONS") == "true" and os.environ.get("GITHUB_REF") == "refs/heads/qa/firered-native-job-control"
out = Path(os.environ["RUNNER_TEMP"])
unused = b"CI only: recognizer must not load for synthetic silence.\n"
(out / "unused-recognizer").write_bytes(unused)
with wave.open(str(out / "quiet.wav"),"wb") as w:
    w.setparams((1,2,16000,0,"NONE","not compressed"))
    w.writeframes(bytes(9*16000*2))
pin = '"https://fixture.invalid/unused-firered-recognizer", %d, "%s"' % (len(unused),hashlib.sha256(unused).hexdigest())
def edit(path,old,new):
    s=path.read_text()
    assert s.count(old)==1, (path,old,s.count(old))
    path.write_text(s.replace(old,new))
kt=Path("app/src/main/java/com/studiosubtitle")
for path, name in [(kt/"StudioJobs.kt","whisper-turbo-q8.bin"),(kt/"StudioPresets.kt","ggml-anime-whisper-q5_0.bin")]:
    s=path.read_text()
    pat=r'("'+re.escape(name)+r'",\s*)"https://huggingface.co/[^"]+",\s*\d+, "[a-f0-9]{64}"'
    s,n=re.subn(pat,lambda m:m[1]+pin,s)
    assert n==1, (path,n)
    path.write_text(s)
dep=Path("third_party/crispasr/src/firered_vad.cpp")
jni=Path("app/src/main/cpp/native_asr.cpp")
for p in (dep,jni):
    p.write_text('#include "'+str(Path("tools/firered-control-qa/witness.h").resolve())+'"\n'+p.read_text())
s='    firered_vad_bench_stage _bs_total("detect_total");'
edit(dep,s,s+'\n    const int qa_call = fireqa_begin(frame_probabilities != nullptr);')
s='    cpu_fsmn(p.data(), mem.data(), m.fsmn1_lb.data(), m.fsmn1_la.data(), T, hp.P, hp.N1, hp.S1, hp.N2, hp.S2);'
edit(dep,s,s+'\n    fireqa_layer(qa_call,1);')
s='            mem[j] = tmp_mem[j] + mem[j];'
edit(dep,s,s+'\n        if (i == 0) fireqa_layer(qa_call,2);')
s='    // Debug: show probability stats.'
edit(dep,s,'    fireqa_output(qa_call,probs.data(),T);\n'+s)
s='        std::unique_ptr<firered_vad_segment, decltype(&std::free)> owner(spans, std::free);'
edit(jni,s,s+'\n        fireqa_write("n",fireqa_current(),n); fireqa_write("owns",fireqa_current(),spans != nullptr); fireqa_write("status",fireqa_current(),status);')
s='        std::unique_ptr<float, decltype(&std::free)> owner(frames, std::free);'
edit(jni,s,s+'\n        fireqa_write("n",fireqa_current(),n); fireqa_write("owns",fireqa_current(),frames != nullptr); fireqa_write("status",fireqa_current(),result);')
s='    if (handle) firered_vad_free(from_handle<firered_vad_context>(handle));'
edit(jni,s,s+'\n    if (handle) fireqa_write("freed",fireqa_current(),1);')
print("9 s generated silence, real pinned FireRed. Layer witnesses observe two real joined native stages. ASR not exercised.")
