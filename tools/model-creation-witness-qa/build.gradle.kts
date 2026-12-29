plugins { id("com.android.application") version "8.8.2" }
android {
    namespace = "com.studiosubtitle.creationqa"
    compileSdk = 35
    defaultConfig { applicationId = "com.studiosubtitle.creationqa"; minSdk = 28; targetSdk = 35; versionCode=1; versionName="fixture" }
    compileOptions { sourceCompatibility=JavaVersion.VERSION_17; targetCompatibility=JavaVersion.VERSION_17 }
}
