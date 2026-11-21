pluginManagement {
    repositories {
        google()
        // Official Google-hosted mirror of Maven Central. GitHub runners that hit
        // repo.maven.apache.org directly get throttled with HTTP 429 during plugin
        // resolution; this serves the same artifacts from a different host. The
        // original repositories stay as a fallback for anything the mirror misses.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        // Same rate-limit workaround for ordinary dependencies (kotlin-reflect, stdlib,
        // guava, protobuf, ... all 429'd in the failing CI run).
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
    }
}
rootProject.name = "MedOS"
include(":shared", ":androidApp", ":desktopApp")
