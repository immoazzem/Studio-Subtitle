#!/usr/bin/env bash
# Shared x86 developer/ARM CI check; reports architecture; only the ARM CI job is ARM evidence.
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)";work="$(cd "$1" && pwd)"
src="$root/app/src/main/java/com/studiosubtitle";dbg="$root/app/src/debug/java/com/studiosubtitle"
compiler="$work/compiler";cp="$work/ort-1.32.0.jar:$compiler/kotlin-stdlib-2.0.21.jar:$compiler/junit-4.13.2.jar:$compiler/hamcrest-core-1.3.jar"
files=(StudioClassicFidelityPlan StudioSemanticScenes StudioSemanticFeatures StudioSemanticWard StudioSemanticSilence WardTileCache StudioFidelityOpenAiMel)
paths=();for f in "${files[@]}"; do paths+=("$src/$f.kt"); done
java -cp "$compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 -classpath "$cp"  "${paths[@]}" "$dbg/StudioFidelityGroupTimeline.kt" "$dbg/StudioFidelityPreparedTimeline.kt" "$root/app/src/testDebug/java/com/studiosubtitle/StudioFidelityGroupTimelineTest.kt" "$root/app/src/testDebug/java/com/studiosubtitle/StudioFidelityPreparedTimelineTest.kt" "$root/tools/classic-fidelity-decoder-qa/FidelityGroupTimelineCli.kt" "$dbg/StudioFidelityMultiWindow.kt" "$root/app/src/testDebug/java/com/studiosubtitle/StudioFidelityMultiWindowTest.kt" "$root/tools/classic-fidelity-decoder-qa/FidelityMultiWindowCli.kt" "$dbg/StudioFidelityWordPost.kt" "$root/app/src/testDebug/java/com/studiosubtitle/StudioFidelityWordPostTest.kt" "$root/tools/classic-fidelity-decoder-qa/FidelityWordPostCli.kt" "$dbg/StudioFidelityTinyDecoder.kt" "$dbg/StudioFidelityTinyPolicy.kt" "$dbg/StudioFidelityTinyBeam2.kt" "$dbg/StudioFidelityTinyAlignment.kt" "$dbg/StudioFidelityTinyAligner.kt" "$root/app/src/testDebug/java/com/studiosubtitle/StudioFidelityTinyAlignmentTest.kt" "$root/tools/classic-fidelity-decoder-qa/FidelityTinyAlignmentCli.kt"  "$root/app/src/testDebug/java/com/studiosubtitle/StudioFidelityTinyPolicyTest.kt" "$root/app/src/testDebug/java/com/studiosubtitle/StudioFidelityTinyBeam2Test.kt" "$root/tools/classic-fidelity-decoder-qa/FidelityTinyBeamCli.kt" "$root/tools/classic-fidelity-decoder-qa/FidelityTinyActualCli.kt" -d "$work/decoder-host.jar"
echo "Actual Java CPU runtime architecture: $(uname -m)"
java -cp "$work/decoder-host.jar:$cp" org.junit.runner.JUnitCore com.studiosubtitle.StudioFidelityGroupTimelineTest com.studiosubtitle.StudioFidelityPreparedTimelineTest com.studiosubtitle.StudioFidelityMultiWindowTest com.studiosubtitle.StudioFidelityWordPostTest com.studiosubtitle.StudioFidelityTinyPolicyTest com.studiosubtitle.StudioFidelityTinyBeam2Test com.studiosubtitle.StudioFidelityTinyAlignmentTest
timeout 420s java -Xmx1536m -Djava.library.path="$work/native-logmel" -cp "$work/decoder-host.jar:$cp" com.studiosubtitle.FidelityTinyActualCli "$work/gold"
timeout 600s java -Xmx1536m -Djava.library.path="$work/native-logmel" -cp "$work/decoder-host.jar:$cp" com.studiosubtitle.FidelityTinyBeamCli "$work/gold"
timeout 600s java -Xmx1536m -Djava.library.path="$work/native-logmel" -cp "$work/decoder-host.jar:$cp" com.studiosubtitle.FidelityTinyAlignmentCli "$work/gold"

java -cp "$work/decoder-host.jar:$cp" com.studiosubtitle.FidelityWordPostCli "$work/gold"

timeout 960s java -Xmx2048m -Djava.library.path="$work/native-logmel" -cp "$work/decoder-host.jar:$cp" com.studiosubtitle.FidelityMultiWindowCli "$work/gold"
