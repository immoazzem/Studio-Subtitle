#!/usr/bin/env bash
set -euo pipefail
# Run only in a disposable checkout containing the production timer candidate.
qa=$(cd "$(dirname "$0")" && pwd)
sdk="${ANDROID_HOME:?ANDROID_HOME must point to the Android SDK}"
ndk="$sdk/ndk/27.2.12479018"
cmake="$sdk/cmake/3.22.1/bin"
bash scripts/prepare-crispasr.sh
grep -Fq 'abiFilters += "arm64-v8a"' app/build.gradle.kts
sed -i 's/abiFilters += "arm64-v8a"/abiFilters += "x86_64"/' app/build.gradle.kts
"$cmake/cmake" -S app/src/main/cpp -B build/timing-android-x86 -G Ninja \
    -DCMAKE_MAKE_PROGRAM="$cmake/ninja" -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=x86_64 -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_static -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON \
    -DGGML_AVX=OFF -DGGML_AVX2=OFF -DGGML_FMA=OFF -DGGML_F16C=OFF -DGGML_BMI2=OFF
"$cmake/cmake" --build build/timing-android-x86 --target studiosubtitle_jni --parallel 2
mkdir -p app/src/debug/jniLibs/x86_64 app/src/debug/java/com/studiosubtitle
cp build/timing-android-x86/libstudiosubtitle_jni.so app/src/debug/jniLibs/x86_64/
cp "$qa/StudioCombinedTimingSmoke.kt" app/src/debug/java/com/studiosubtitle/
cat > app/src/debug/AndroidManifest.xml <<'MANIFEST'
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <instrumentation android:name=".StudioCombinedTimingSmoke" android:targetPackage="com.studiosubtitle" />
</manifest>
MANIFEST
bash ./gradlew -PskipNative :app:assembleDebug
unzip -Z1 app/build/outputs/apk/debug/app-debug.apk | grep -Fx 'lib/x86_64/libstudiosubtitle_jni.so'
