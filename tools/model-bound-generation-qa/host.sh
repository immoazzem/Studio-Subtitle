#!/usr/bin/env bash
set -euo pipefail
# Out-of-tree disposable output path, never a shipping source set.
t="$1";mkdir -p "$t"/{red/state,new/src,classes,state,slot-state,prior}
j=(javac --release 17);if ! command -v javac >/dev/null;then j=(java -m jdk.compiler/com.sun.tools.javac.Main);fi
base=7e356c7d29afa09b1be9af86c3e10d104c5792ff
git show "$base:app/src/main/java/com/studiosubtitle/ExclusiveTransferSlot.java" > "$t/red/ExclusiveTransferSlot.java"
"${j[@]}" -d "$t/red" "$t/red/ExclusiveTransferSlot.java" tools/model-bound-generation-qa/LegacyUnsupported.java
if java -cp "$t/red" com.studiosubtitle.LegacyUnsupported "$t/red/state" >"$t/red/log" 2>&1;then echo "baseline unexpectedly passed";exit 1;fi
grep -F 'unrelated pinned file released current generation without any transfer' "$t/red/log"
for src in tools/model-resume-gate-qa/CheckpointGate.java tools/model-pause-receipt-qa/PrivateCheckpoint.java tools/model-pause-android-qa/LiveCapture.java;do
  dst="$t/new/src/$(basename "$src")"; { echo 'package com.studiosubtitle;';cat "$src"; } >"$dst"
done
"${j[@]}" -d "$t/classes" app/src/main/java/com/studiosubtitle/{ExclusiveTransferSlot,BoundModelJob}.java "$t/new/src/"*.java tools/model-bound-generation-qa/{BoundStream,BoundJobTest,HostProbe}.java tools/model-exclusive-admission-qa/SlotTest.java
java -cp "$t/classes" com.studiosubtitle.SlotTest "$t/slot-state"
java -cp "$t/classes" com.studiosubtitle.BoundJobTest "$t/state"
export STUDIO_BOUND_CLASSES="$t/classes" STUDIO_PAUSE_CLASSES="$t/prior"
python3 -B tools/model-bound-generation-qa/host_test.py
"${j[@]}" -d "$t/prior" tools/model-resume-gate-qa/*.java tools/model-pause-receipt-qa/{PrivateCheckpoint,PauseProbe}.java tools/model-pause-android-qa/LiveCapture.java
java -cp "$t/prior" CheckpointGateTest
python3 -B tools/model-pause-receipt-qa/test_pause.py
