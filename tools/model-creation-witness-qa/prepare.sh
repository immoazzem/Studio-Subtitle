#!/usr/bin/env bash
set -euo pipefail
cd "$GITHUB_WORKSPACE"
test "$GITHUB_ACTIONS/$GITHUB_SERVER_URL/$GITHUB_REPOSITORY/$GITHUB_REF/$GITHUB_EVENT_NAME" = 'true/https://github.com/immoazzem/Studio-Subtitle/refs/heads/qa/private-creation-witness/push'
python3 -B - <<'PY'
import json,os,subprocess
e=json.load(open(os.environ['GITHUB_EVENT_PATH']));r=e['repository']
assert r['full_name']=='immoazzem/Studio-Subtitle' and r['visibility']=='public' and r['private'] is False
assert e['ref']==os.environ['GITHUB_REF'] and e['after']==os.environ['GITHUB_SHA']==subprocess.check_output(['git','rev-parse','HEAD'],text=True).strip()
PY
test "$(git rev-parse HEAD:app)" = c67ceffde6d6ec1efd71b53e940eca825a5bc9ec
test -z "$(git status --porcelain)"
q="$GITHUB_WORKSPACE/tools/model-creation-witness-qa"; dst="$RUNNER_TEMP/creation-fixture"; mkdir "$dst"
mkdir -p "$dst/src/main/java/com/studiosubtitle/creationqa" "$dst/src/main/jniLibs/x86_64"
cp -r gradle "$dst"; cp gradlew "$dst"; cp "$q/build.gradle.kts" "$dst/build.gradle.kts"
sed '/^rootProject.name/,$d' settings.gradle.kts > "$dst/settings.gradle.kts"
printf '\nrootProject.name="CreationWitness"\n' >> "$dst/settings.gradle.kts"
cp "$q/WitnessRun.java" "$dst/src/main/java/com/studiosubtitle/creationqa/"
cp "$q/AndroidManifest.xml" "$dst/src/main/"
# Use the preinstalled NDK, preferring the repository's exact revision. No model, model SDK, or model origins.
ndk="$ANDROID_HOME/ndk/27.2.12479018"
if ! test -x "$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/x86_64-linux-android30-clang"; then
    ndk="$(find "$ANDROID_HOME/ndk" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)"
fi
cc="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/x86_64-linux-android30-clang"
test -x "$cc"; cat "$ndk/source.properties"; "$cc" --version
"$cc" -std=c11 -Wall -Wextra -Werror -O2 -fPIC -shared -Wl,-z,max-page-size=16384 "$q/witness.c" -ldl -o "$dst/src/main/jniLibs/x86_64/libcreationprobe.so"
(cd "$dst" && bash gradlew --no-daemon --no-build-cache assembleDebug)
mapfile -t packages < <(find "$dst/build/outputs/apk/debug" -type f -name '*.apk')
test "${#packages[@]}" = 1
apk="${packages[0]}"
aapt="$(find "$ANDROID_HOME/build-tools" -type f -name aapt | sort -V | tail -1)"; test -x "$aapt"
perms="$("$aapt" dump permissions "$apk")"; echo "$perms"
if grep -q '^uses-permission' <<< "$perms"; then echo 'unexpected requested permission'; exit 1; fi
unzip -Z1 "$apk" | grep -Fx lib/x86_64/libcreationprobe.so
unzip -Z1 "$apk" | grep -Fx classes.dex
printf '%s\n' "$apk" > "$RUNNER_TEMP/creation-apk-path"
echo 'No Studio app source, model files, permissions, production storage, signing identity, or distribution artifacts.'
