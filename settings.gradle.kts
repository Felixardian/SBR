pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google(); mavenCentral(); maven { url = uri("https://jitpack.io") }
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
