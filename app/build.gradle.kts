import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val skipNative = providers.gradleProperty("skipNative").isPresent
// Deliberately opt-in, debug instrumentation only. Normal ARM64 packaging is unchanged.
val fidelityEmulator = providers.gradleProperty("fidelityQaEmulator").isPresent
require(!fidelityEmulator || skipNative) { "The isolated emulator variant requires -PskipNative." }
val translatorJniDir = layout.buildDirectory.dir("generated/studio-translator-jni")
val translatorBuildDir = layout.buildDirectory.dir("intermediates/studio-translator-cmake")
val classicCt2JniDir = layout.buildDirectory.dir("generated/studio-classic-ct2-jni")
val classicCt2BuildDir = layout.buildDirectory.dir("intermediates/studio-classic-ct2-cmake")
val fireredFbankJniDir = layout.buildDirectory.dir("generated/studio-firered-fbank-jni")
val fireredFbankBuildDir = layout.buildDirectory.dir("intermediates/studio-firered-fbank-cmake")
val studioNdkVersion = "27.2.12479018"

android {
    namespace = "com.studiosubtitle"
    compileSdk = 35
    ndkVersion = studioNdkVersion
    defaultConfig {
        applicationId = "com.studiosubtitle"
        minSdk = 28
        targetSdk = 35
        versionCode = 14
        versionName = "0.1.13"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += if (fidelityEmulator) "x86_64" else "arm64-v8a" }
        externalNativeBuild { cmake {
            arguments += listOf("-DANDROID_STL=c++_shared", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON", "-DCMAKE_EXPORT_COMPILE_COMMANDS=ON")
        } }
    }
    buildTypes {
        getByName("debug") { versionNameSuffix = "-debug" }
    }
    if (fidelityEmulator) sourceSets.getByName("debug").jniLibs.srcDir(layout.buildDirectory.dir("generated/fidelity-emulator-jni"))
    if (!skipNative) {
        sourceSets.getByName("main").jniLibs.srcDir(translatorJniDir)
        sourceSets.getByName("main").jniLibs.srcDir(classicCt2JniDir)
        sourceSets.getByName("main").jniLibs.srcDir(fireredFbankJniDir)
        externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}
if (!skipNative) {
    val sdkPath = providers.environmentVariable("ANDROID_HOME").orElse(providers.environmentVariable("ANDROID_SDK_ROOT"))
        .orElse(providers.fileContents(rootProject.layout.projectDirectory.file("local.properties")).asText.map { content ->
            Properties().apply { load(content.reader()) }.getProperty("sdk.dir", "")
        })
    val buildTranslator by tasks.registering(Exec::class) {
        group = "build"
        description = "Cross-build the pinned, symbol-isolated Android text translator"
        val script = rootProject.file("scripts/build-android-translator.sh")
        inputs.file(script)
        inputs.file(rootProject.file("scripts/prepare-llama.sh"))
        inputs.dir(layout.projectDirectory.dir("src/main/cpp/translator"))
        inputs.property("translationNdk", studioNdkVersion)
        outputs.file(translatorJniDir.map { it.file("arm64-v8a/libstudiosubtitle_translate.so") })
        doFirst {
            val sdk = sdkPath.orNull?.takeIf { it.isNotBlank() } ?: error("Set ANDROID_HOME or sdk.dir in local.properties.")
            commandLine("bash", script.absolutePath, sdk, studioNdkVersion,
                translatorBuildDir.get().asFile.absolutePath, translatorJniDir.get().asFile.absolutePath)
        }
    }
    val buildClassicCt2 by tasks.registering(Exec::class) {
        group = "build"
        description = "Cross-build pinned Classic CT2 Tiny CPU bridge"
        val script = rootProject.file("scripts/build-android-classic-ct2.sh")
        inputs.file(script)
        inputs.file(rootProject.file("scripts/prepare-classic-ct2.sh"))
        inputs.file(rootProject.file("scripts/ct2-android-affinity.patch"))
        inputs.dir(layout.projectDirectory.dir("src/main/cpp/classic_ct2"))
        inputs.property("classicCt2Ndk", studioNdkVersion)
        outputs.file(classicCt2JniDir.map { it.file("arm64-v8a/libstudiosubtitle_classic_ct2.so") })
        doFirst {
            val sdk = sdkPath.orNull?.takeIf { it.isNotBlank() } ?: error("Set ANDROID_HOME or sdk.dir in local.properties.")
            commandLine("bash", script.absolutePath, sdk, studioNdkVersion,
                classicCt2BuildDir.get().asFile.absolutePath, classicCt2JniDir.get().asFile.absolutePath)
        }
    }
    val buildFireredFbank by tasks.registering(Exec::class) {
        group = "build"
        description = "Cross-build exact official FireRedVAD native Kaldi frontend (QA-only)"
        val script = rootProject.file("scripts/build-android-firered-fbank.sh")
        inputs.file(script)
        inputs.file(rootProject.file("scripts/prepare-firered-fbank.sh"))
        inputs.dir(layout.projectDirectory.dir("src/main/cpp/firered_fbank"))
        inputs.property("fireredFbankNdk", studioNdkVersion)
        outputs.file(fireredFbankJniDir.map { it.file("arm64-v8a/libstudiosubtitle_firered_fbank.so") })
        doFirst {
            val sdk = sdkPath.orNull?.takeIf { it.isNotBlank() } ?: error("Set ANDROID_HOME or sdk.dir in local.properties.")
            commandLine("bash", script.absolutePath, sdk, studioNdkVersion,
                fireredFbankBuildDir.get().asFile.absolutePath, fireredFbankJniDir.get().asFile.absolutePath)
        }
    }
    tasks.named("preBuild") { dependsOn(buildTranslator, buildClassicCt2, buildFireredFbank) }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.01.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation(platform("androidx.compose:compose-bom:2025.01.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")

}
