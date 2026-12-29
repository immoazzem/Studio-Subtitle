"""Disposable debug/test compilation overlay; normal builds never compile this spike."""
import os
from pathlib import Path
assert os.getenv("GITHUB_ACTIONS")=="true" and os.getenv("GITHUB_REF")=="refs/heads/qa/model-sqlite-chunk-checkpoint"
src=Path("tools/model-sqlite-checkpoint-qa")
main=Path("app/src/main/java/com/studiosubtitle")
debug=Path("app/src/debug/java/com/studiosubtitle");debug.mkdir(parents=True,exist_ok=True)
tests=Path("app/src/androidTest/java/com/studiosubtitle")
def put(path,text):
    with path.open("x") as f:f.write(text)
def once(text,old,new):
    assert text.count(old)==1,old
    return text.replace(old,new)
# Do not change the marker, admission mutex, per-generation writer lease, or normal Pipeline.
# Only how the previously closed candidate is verified before the existing unlink is changed.
slot=main/"ExclusiveTransferSlot.java";s=slot.read_text()
s=once(s,"job.terminal();requireExact(generation,model);Files.delete(marker);",
       "SqlChunks.verifyForRelease(job,generation,model);requireExact(generation,model);Files.delete(marker);")
slot.write_text(s)
put(debug/"SqlChunks.java",(src/"SqlChunks.java").read_text())
# Reuse the previously tested strict 206 decoder and single-header checks unchanged.
g=Path("tools/model-resume-gate-qa/CheckpointGate.java").read_text()
g=once(g,"private static String single(","static String single(")
g=once(g,"private static void checkHeaders(","static void checkHeaders(")
put(tests/"CheckpointGate.java","package com.studiosubtitle;\n"+g)
for name in ["SqlWire.java","SqlJourney.java"]:put(tests/name,(src/name).read_text())
