"""Disposable, weight-free Chronos detector control; never stage into a published APK."""
from pathlib import Path
import hashlib
import os
import re
import wave
from onnx import TensorProto as T, checker, helper as h

assert os.environ.get("GITHUB_ACTIONS") == "true"
assert os.environ.get("GITHUB_REF") in ("refs/heads/qa/whisperseg-onnx-stop","refs/heads/qa/cumulative-project-release-gate")
out = Path(os.environ["RUNNER_TEMP"]) / "whisperseg-qa"
out.mkdir()
vi = h.make_tensor_value_info
def scalar(name, kind, value):
    return h.make_tensor(name, kind, [], [value])

# Finite and data-dependent, with a real Loop subgraph on the default CPU provider.
# Its small additive constant cannot raise the finite, negative starting logits above threshold.
body = h.make_graph([
    h.make_node("Identity", ["cond_in"], ["cond_out"]),
    h.make_node("Add", ["state_in", "delta"], ["state_out"]),
], "bounded-body", [vi("iteration", T.INT64, []), vi("cond_in", T.BOOL, []),
                     vi("state_in", T.FLOAT, [1,1500])],
                     [vi("cond_out", T.BOOL, []), vi("state_out", T.FLOAT, [1,1500])])
graph = h.make_graph([
    h.make_node("ReduceMean", ["mel"], ["mean"], keepdims=0),
    h.make_node("Sub", ["mean","bias"], ["seed"]),
    h.make_node("Expand", ["seed","dims"], ["initial"]),
    h.make_node("Loop", ["trips","yes","initial"], ["logits"], body=body),
], "bounded-detector-control", [vi("mel", T.FLOAT, [1,80,3000])],
    [vi("logits", T.FLOAT, [1,1500])],
    [scalar("trips", T.INT64, 2000000), scalar("yes", T.BOOL, True),
     scalar("bias", T.FLOAT, 40.0), scalar("delta", T.FLOAT, 0.0000001),
     h.make_tensor("dims", T.INT64, [2], [1,1500])])
model = h.make_model(graph, producer_name="studio-control-test", ir_version=9,
                     opset_imports=[h.make_opsetid("", 13)])
checker.check_model(model, full_check=True)
detector = model.SerializeToString()
assert len(detector) < 4096
(out/"detector.onnx").write_bytes(detector)
speech = b"Unused generator sentinel. The no-speech control never enters the generator."
(out/"unused-generator").write_bytes(speech)
with wave.open(str(out/"silence.wav"), "wb") as wav:
    wav.setparams((1,2,16000,0,"NONE","not compressed")); wav.writeframes(bytes(32000))

root = Path("app/src/main/java/com/studiosubtitle")
def pin(path, pattern, data, label, ending):
    s = path.read_text()
    new = '"https://fixture.invalid/'+label+'", '+str(len(data))+', "'+hashlib.sha256(data).hexdigest()+'"'+ending
    s, n = re.subn(pattern, lambda m:m[1]+new, s)
    assert n==1, (path,n)
    path.write_text(s)
pin(root/"StudioJobs.kt", r'(val whisperSeg = Model\("whisperseg-ja-asmr\.onnx",\s*)"https://[^"]+",\s*\d+, "[a-f0-9]{64}"\)', detector, "bounded-detector", ")")
pin(root/"StudioPresets.kt", r'(private fun animeModel\(\) = StudioModels\.Model\(\s*"ggml-anime-whisper-q5_0\.bin",\s*)"https://[^"]+",\s*\d+, "[a-f0-9]{64}"\s*\)', speech, "unused-generator", ")")

# Capture the ACTUAL OrtSession.run return/exception. No delay, gate, result replacement,
# exception translation or RunOptions changes. Keep observations in this disposable build only.
path = root/"WhisperSegRuntime.kt"
src = path.read_text()
src,n = re.subn(r'(session\.run\(mapOf\(inputName to tensor\), setOf\(outputName\)(?:, [A-Za-z]+)?\))',
                r'WhisperSegRunWitness.observe { \1 }',src)
assert n==1, n
path.write_text(src)
(root/"WhisperSegRunWitness.kt").write_text("""package com.studiosubtitle

import ai.onnxruntime.OrtException
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

internal object WhisperSegRunWitness {
    private val sequence = AtomicInteger()
    private val dir = File("/data/user/0/com.studiosubtitle/cache/whisperseg-stop-qa")
    private fun mark(name:String, value:String) {
        val temp = File(dir, name+".tmp")
        temp.writeText(value)
        check(temp.renameTo(File(dir,name)))
    }
    fun <T> observe(run:()->T):T {
        val id=sequence.incrementAndGet()
        mark("entered-"+id,Thread.currentThread().id.toString())
        try {
            val result=run()
            mark("exit-"+id,"RETURNED")
            return result
        } catch(e:OrtException) {
            mark("exit-"+id,"ORT:"+e.message)
            throw e
        }
    }
}
""")
print("QA ONNX model:", len(detector), "bytes;", hashlib.sha256(detector).hexdigest(), "; no trained weights or recognizer substitution")
