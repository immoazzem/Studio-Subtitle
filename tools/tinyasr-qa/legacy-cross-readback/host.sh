#!/usr/bin/env bash
# Host-only, manual. Inputs are checkout roots, two upstream Java sources, pinned parser,
# and a scratch directory which must not exist. Requires JDK 17+ and kotlinc/kotlin.
set -euo pipefail
test "$#" = 6
old="$(realpath "$1")"; new="$(realpath "$2")"; a9="$(realpath "$3")"; a15="$(realpath "$4")"
json="$(realpath "$5")"; out="$(realpath -m "$6")"
test ! -e "$out"; mkdir "$out"
here="$(cd "$(dirname "$0")" && pwd)"
test "$(git hash-object "$old/app/src/main/java/com/studiosubtitle/StudioJobs.kt")" = ffb19e704f9b18435f3a82c6685b8a7e1153eb43
test "$(git hash-object "$new/app/src/main/java/com/studiosubtitle/StudioJobs.kt")" = 981d584bb4baab0a1a7aa322acada1ff0bbbea7b
echo "dfb7bae2f404cfe0b72b4d23944698cb716b7665171812a0a4d0f5926c0fac79  $json" | sha256sum --check
python3 -B "$here/../legacy-recovery/prepare.py" "$old" "$a9" "$out/pre"
python3 -B "$here/../legacy-recovery/prepare.py" "$new" "$a9" "$out/post"
python3 -B "$here/modern.py" "$a15" "$out/modern"
mkdir "$out/old-java" "$out/new-java" "$out/old-kotlin" "$out/new-kotlin"
javac --release 17 -d "$out/old-java" $(find "$out/pre/java" -name '*.java')
javac --release 17 -cp "$out/old-java" -d "$out/new-java" $(find "$out/modern" -name '*.java')
kotlinc -jvm-target 17 -cp "$out/old-java:$json" -d "$out/old-kotlin" "$out"/pre/kt/*.kt "$here/LegacySeed.kt"
kotlinc -jvm-target 17 -cp "$out/new-java:$out/old-java:$json" -d "$out/new-kotlin" "$out"/post/kt/*.kt "$here/ColdReadback.kt"
kotlin -cp "$out/old-java:$out/old-kotlin:$json" com.studiosubtitle.LegacySeedKt "$out/fixtures"
kotlin -cp "$out/new-java:$out/old-java:$out/new-kotlin:$json" com.studiosubtitle.ColdReadbackKt "$out/fixtures"
