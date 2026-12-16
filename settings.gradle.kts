pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2") {
            name = "MavenCentralOnnxRuntime"
            content { includeGroup("com.microsoft.onnxruntime") }
        }
        mavenCentral()
    }
}
rootProject.name = "Studio Subtitle"
include(":app")
