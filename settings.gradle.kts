pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        google()
        // Google's Maven Central mirror first: repo.maven.apache.org
        // rate-limits (HTTP 429) fresh CI runners fetching new artifacts.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
        mavenCentral(); maven { url = uri("https://jitpack.io") }
        val flutterStorageUrl = System.getenv("FLUTTER_STORAGE_BASE_URL") ?: "https://storage.googleapis.com"
        maven { url = uri("$flutterStorageUrl/download.flutter.io") }
        ivy {
            url = uri("https://github.com/SagerNet/libghostty-android/releases/download/")
            patternLayout { artifact("v[revision]/library-release.[ext]") }
            metadataSources { artifact() }
            content { includeModule("io.github.sagernet", "libghostty-android") }
        }
        ivy {
            url = uri("https://github.com/SagerNet/libghostty-android/releases/download/")
            patternLayout { artifact("v[revision]/library-extras-release.[ext]") }
            metadataSources { artifact() }
            content { includeModule("io.github.sagernet", "libghostty-android-extras") }
        }
    }
}
rootProject.name = "Singbox-R"
include(":app")
include(":interop-fetch")
apply(from = File(settingsDir, "ui/flutter_module/.android/include_flutter.groovy"))
