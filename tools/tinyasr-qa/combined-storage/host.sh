#!/usr/bin/env bash
# host.sh <Android 9 AtomicFile.java> <Android 15 AtomicFile.java> <pinned Android JSON jar> <new scratch directory>
set -euo pipefail
test "$#" = 4
here="$(cd "$(dirname "$0")" && pwd)"; root="$(cd "$here/../../.." && pwd)"
a9="$(realpath "$1")"; a15="$(realpath "$2")"; json="$(realpath "$3")"; out="$(realpath -m "$4")"
test ! -e "$out"; mkdir "$out"
test "$(git -C "$root" rev-parse HEAD:app)" = 1c2a3b8bc5b9244a30e3a0d2225652dc11d2b73d
test "$(git hash-object "$root/app/src/main/java/com/studiosubtitle/StudioJobs.kt")" = 981d584bb4baab0a1a7aa322acada1ff0bbbea7b
echo "dfb7bae2f404cfe0b72b4d23944698cb716b7665171812a0a4d0f5926c0fac79  $json" | sha256sum --check
python3 -B "$here/../legacy-recovery/prepare.py" "$root" "$a9" "$out/legacy"
python3 -B "$here/../legacy-cross-readback/modern.py" "$a15" "$out/modern"
mkdir "$out/java9" "$out/java15" "$out/kotlin"
if command -v javac >/dev/null; then compiler=(javac --release 17); else compiler=(java -m jdk.compiler/com.sun.tools.javac.Main -source 17 -target 17); fi
"${compiler[@]}" -d "$out/java9" $(find "$out/legacy/java" -name '*.java')
"${compiler[@]}" -cp "$out/java9" -d "$out/java15" $(find "$out/modern" -name '*.java')
kotlinc -jvm-target 17 -cp "$out/java9:$json" -d "$out/kotlin" "$out"/legacy/kt/*.kt "$here/CombinedCold.kt" "$here/../legacy-recovery/LegacyRecoveryProbe.kt"
compilerhome="$(cd "$(dirname "$(realpath "$(command -v kotlinc)")")/.." && pwd)"
nine="$out/java9:$out/kotlin:$json:$compilerhome/lib/kotlin-stdlib.jar"
fifteen="$out/java15:$nine"
test -f "$compilerhome/lib/kotlin-stdlib.jar"
cc -std=c11 -O2 -Wall -Wextra -Werror -fPIC -shared "$here/../atomic-pair/rename_gate.c" -ldl -o "$out/rename_gate.so"
java -cp "$nine" com.studiosubtitle.LegacyRecoveryProbeKt "$out/recovery" | tee "$out/recovery.log"
grep -Fx 'RESULT total=8 failures=0 names=' "$out/recovery.log"
python3 -Bu "$here/supervise.py" "$out" "$nine" "$fifteen" "$out/rename_gate.so"
