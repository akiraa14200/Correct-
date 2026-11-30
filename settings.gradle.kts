pluginManagement {
    repositories {
        google()
        // Google-hosted Maven Central mirror reduces CI failures from Maven Central rate limits.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Prefer the mirror for Maven Central artifacts, including Android Lint's dependencies.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
        maven { url = uri("https://maven.mozilla.org/maven2/") }
        maven { url = uri("https://jitpack.io") }
    }
    versionCatalogs {
        create("libs") {
            from(files("third_party/Velune/gradle/libs.versions.toml"))
        }
    }
}
rootProject.name = "9tail"
include(":app")


// Full upstream Velune source is compiled as an Android library inside 9tail.
include(":velune-app")
project(":velune-app").projectDir = file("velune-app")

// Velune's original feature modules are included directly from the pinned source submodule.
listOf("innertube", "kugou", "lrclib", "lastfm", "betterlyrics", "kizzy", "simpmusic", "canvas").forEach { module ->
    include(":$module")
    project(":$module").projectDir = file("third_party/Velune/$module")
}
