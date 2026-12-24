#!/usr/bin/env bash
# Builds pure Kotlin application source + actual Java ORT binding, independent of any ASR checkpoint.
set -euo pipefail
source="$(cd "$1" && pwd)"
work="$(cd "$2" && pwd)"
cd "$work"
mkdir -p compiler
fetch() { curl -fLsS --retry 3 --connect-timeout 15 --max-time 180 "$1" -o "$2"; }
while read -r sha group artifact version; do
    name="$artifact-$version.jar"
    test -f "compiler/$name" || fetch "https://repo.maven.apache.org/maven2/${group//.//}/$artifact/$version/$name" "compiler/$name"
    echo "$sha  compiler/$name" | sha256sum -c -
done <<'DEPS'
9fa8cdd1de0dccffe154c997d423ec6b5f53cd6d9177e3a77a9b0de03fb1bc81 org.jetbrains.kotlin kotlin-compiler-embeddable 2.0.21
f31cc53f105a7e48c093683bbd5437561d1233920513774b470805641bedbc09 org.jetbrains.kotlin kotlin-stdlib 2.0.21
9c111f8d08ade455566272d561921adc2b2cb6b7a4ccee38d9829c5e3a1ca6a3 org.jetbrains.kotlin kotlin-script-runtime 2.0.21
3277ac102ae17aad10a55abec75ff5696c8d109790396434b496e75087854203 org.jetbrains.kotlin kotlin-reflect 1.6.10
b1a0a73c5022f8dd05a638c6b76b2bd7361818a1f3860ff2644133b1dd2bdb03 org.jetbrains.kotlin kotlin-daemon-embeddable 2.0.21
c5fd725bffab51846bf3c77db1383c60aaaebfe1b7fe2f00d23fe1b7df0a439d org.jetbrains.intellij.deps trove4j 1.0.20200330
c24c8bb27bb320c4a93871501a7e5e0c61607638907b197aef675513d4c820be org.jetbrains.kotlinx kotlinx-coroutines-core-jvm 1.6.4
ace2a10dc8e2d5fd34925ecac03e4988b2c0f851650c94b8cef49ba1bd111478 org.jetbrains annotations 13.0
8e495b634469d64fb8acfa3495a065cbacc8a0fff55ce1e31007be4c16dc57d3 junit junit 4.13.2
66fdef91e9739348df7a096aa384a5685f4e875584cce89386a7a47251c4d8e9 org.hamcrest hamcrest-core 1.3
DEPS
ort="$work/ort-1.32.0.jar"
test -f "$ort" || fetch "https://repo.maven.apache.org/maven2/com/microsoft/onnxruntime/onnxruntime/1.32.0/onnxruntime-1.32.0.jar" "$ort"
echo "5f14563a52ac9dd5166c18b18ce837fd7589d4834e76e4e552c7b053d4b0538c  $ort" | sha256sum -c -
ks="$source/app/src/main/java/com/studiosubtitle"
tests="$source/app/src/test/java/com/studiosubtitle"
qa="$source/tools/classic-faster-qa"
files=(Subtitle.kt StudioClassicSpeechMap.kt StudioClassicSeek.kt StudioClassicLongTrial.kt
       StudioClassicBalancedAlignment.kt StudioClassicCommittedAlignment.kt StudioClassicBundleContract.kt
       StudioClassicBalancedWords.kt StudioClassicBalancedDuration.kt StudioClassicBalancedPunctuation.kt
       StudioClassicBalancedAllocation.kt StudioClassicBalancedSmoothing.kt StudioClassicFasterWordTiming.kt
       StudioClassicFasterStableTimeline.kt StudioStableSileroOrt.kt StudioClassicFasterRegroup.kt
       StudioClassicCacheLease.kt StudioClassicCt2.kt StudioClassicFasterPacket.kt StudioClassicFasterNative.kt
       StudioClassicFasterPlan.kt StudioSileroV6Frames.kt StudioSileroV6Ort.kt StudioSileroV6Spans.kt
       StudioClassicFasterJapaneseDialogue.kt StudioClassicFasterQa.kt)
ksources=();for f in "${files[@]}"; do ksources+=("$ks/$f"); done
java -cp 'compiler/*' org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect \
    -classpath "compiler/kotlin-stdlib-2.0.21.jar:compiler/junit-4.13.2.jar:$ort" -d stable-tools.jar \
    "${ksources[@]}" "$qa/FasterWordTimingCli.kt" "$qa/StableSileroCli.kt" "$qa/StableTimelineCli.kt" "$qa/FasterPacketActualCli.kt" \
    "$tests/StudioStableSileroOrtTest.kt" "$tests/StudioClassicFasterRegroupTest.kt"
