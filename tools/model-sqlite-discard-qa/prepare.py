"""Throwaway CI overlay; the tracked app and shipping sources remain unmodified."""
import hashlib
import os
from pathlib import Path
import subprocess
import sys

def require(condition, message):
    if not condition:
        raise SystemExit("discard overlay refused: "+message)

require(sys.flags.optimize == 0, "optimized interpreter")
require(os.getenv("GITHUB_ACTIONS") == "true" and
        os.getenv("GITHUB_REF") == "refs/heads/qa/model-sqlite-retry-discard", "not the exact Actions ref")

tools = Path("tools/model-sqlite-discard-qa")
java = Path("app/src/androidTest/java/com/studiosubtitle")
debug_java = Path("app/src/debug/java/com/studiosubtitle")
slot = Path("app/src/main/java/com/studiosubtitle/ExclusiveTransferSlot.java")
interrupt = Path("tools/model-sqlite-interrupt-qa")
marker = b"    /** No caller-supplied verifier"
pre_image = slot.read_bytes()
blob = hashlib.sha1(b"blob "+str(len(pre_image)).encode("ascii")+b"\0"+pre_image).hexdigest()
# Git blob ID of the exact immutable baseline de52f85e83936d7fe59c53e06f87fb0d250b58d5.
require(blob == "6f49d759a95cfe9f7789641731594fe59dc3ddb9", "slot pre-image changed")
require(pre_image.count(marker) == 1, "slot insertion point not unique")
method = (tools/"slot-method.java.txt").read_bytes()
require(bool(method.strip()) and method.endswith(b"\n") and marker not in method,
        "invalid slot method payload")

old_outputs = [java/name for name in (
    "ScaleChunks.java","CheckpointGate.java","ResourceMeter.java","ScaleSeed.java","ScaleFile.java","ScaleJourney.java")]
old_outputs.extend((Path("app/src/debug/AndroidManifest.xml"), Path("app/src/debug/res/xml/qa_scale_loopback.xml")))
copies = [(interrupt/"InterruptedJourney.java", java/"InterruptedJourney.java"),
          (interrupt/"RetryFile.java", java/"RetryFile.java"),
          (tools/"DiscardJourney.java", java/"DiscardJourney.java"),
          (tools/"QaDiscard.java", debug_java/"QaDiscard.java"),
          (tools/"DiscardPlatform.java", debug_java/"DiscardPlatform.java")]
payloads = [(dest, src.read_bytes()) for src,dest in copies]
targets=old_outputs + [dest for dest,_ in payloads] + [debug_java/"ScaleChunks.java"]
for target in targets:
    require(not target.exists() and not target.is_symlink(), "existing output "+str(target))

# Mechanical inherited transformation; no changes to its generation / hash / closed inventory rules.
subprocess.run([sys.executable,"-B","tools/model-sqlite-scale-qa/prepare.py"],check=True)
debug_java.mkdir(parents=True, exist_ok=True)
(java/"ScaleChunks.java").rename(debug_java/"ScaleChunks.java")
for target, body in payloads:
    with target.open("xb") as out:
        out.write(body)
require(slot.read_bytes() == pre_image, "slot changed concurrently")
slot.write_bytes(pre_image.replace(marker, method+marker, 1))
