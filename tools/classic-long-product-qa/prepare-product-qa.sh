#!/usr/bin/env bash
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
cd "${1:?disposable checkout}"
payload="$(realpath "${2:?pinned fixture and models}")"
native="${3:?fresh out-of-tree native work}"
sdk="${ANDROID_HOME:?}"
for f in app/src/main/java/com/studiosubtitle/StudioJobs.kt app/build.gradle.kts app/src/main/cpp/classic_ct2/CMakeLists.txt scripts/build-android-classic-ct2.sh; do test -f "$f"; done
while read -r sha path; do [[ "$(git hash-object "$path")" = "$sha" ]]; done <<'PIN'
9a92ff921781da18fe762d8e4d5df40d23c17095 app/src/main/java/com/studiosubtitle/StudioJobs.kt
8cf546bb977e136bd49ef7b973d4ed07da05ac83 app/build.gradle.kts
8564aaabfd7858ff660f0b9e9e3f216e96996d6a app/src/main/cpp/classic_ct2/CMakeLists.txt
26f1a9d95737be776e87220d112b6682b399e4a8 scripts/build-android-classic-ct2.sh
PIN
(cd "$payload"; sha256sum --check --strict "$here/payload.sha256")
bash scripts/prepare-classic-ct2.sh
ct2=third_party/ctranslate2
git -C "$ct2" submodule update --init --depth=1 -- third_party/cpu_features
[[ "$(git -C "$ct2/third_party/cpu_features" rev-parse HEAD)" = 8a494eb1e158ec2050e5f699a504fbc9b896a43b ]]
sed -i 's/arm64-v8a/x86_64/g' 'app/src/main/cpp/classic_ct2/CMakeLists.txt' 'scripts/build-android-classic-ct2.sh'
bash 'scripts/build-android-classic-ct2.sh' "$sdk" 27.2.12479018 "$native" "$native/jni"
dest=app/src/main/jniLibs/x86_64
mkdir -p "$dest"
cp "$native/jni/x86_64/libstudiosubtitle_classic_ct2.so" "$dest/"
cp "$sdk/ndk/27.2.12479018/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/x86_64-linux-android/libc++_shared.so" "$dest/"
python3 - <<'PY'
from pathlib import Path
def patch(path, changes):
    p=Path(path)
    s=p.read_text()
    for anchor, updated in changes:
        if s.count(anchor)!=1: raise RuntimeError(f"Expected single anchor: {anchor}")
        s=s.replace(anchor,updated)
    p.write_text(s)
patch('app/src/main/java/com/studiosubtitle/StudioJobs.kt', [
    ('    internal fun startClassicLongPreview() {', '''    internal var classicProductQaBeforeSave: (List<Cue>) -> Unit = {}
    internal suspend fun awaitClassicProductQaIdle() { work?.join() }
    internal fun startClassicLongPreview() {'''),
    ('                progress("Saving Classic long preview subtitles", null)', '''                classicProductQaBeforeSave(cues)
                check()
                progress("Saving Classic long preview subtitles", null)'''),
])
patch('app/build.gradle.kts',[
  ('ndk { abiFilters += "arm64-v8a" }','ndk { abiFilters += "x86_64" }\n        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"'),
  ('dependencies {', '''dependencies {
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")'''),
])
PY
asset=app/src/androidTest/assets/classic-long-qa
test_src=app/src/androidTest/java/com/studiosubtitle
mkdir -p "$asset" "$test_src"
while read -r hash path; do mkdir -p "$asset/$(dirname "$path")"; cp "$payload/$path" "$asset/$path"; done < "$here/payload.sha256"
cp "$here/payload.sha256" "$asset/"
cp "$here/StudioClassicLongProductTest.kt" "$test_src/"
echo 'Build disposable APKs with ./gradlew -PskipNative :app:assembleDebug :app:assembleDebugAndroidTest'
