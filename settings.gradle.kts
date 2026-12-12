pluginManagement {
  repositories {
    google {
      content {
        includeGroupByRegex("com\\.android.*")
        includeGroupByRegex("com\\.google.*")
        includeGroupByRegex("androidx.*")
      }
    }
    // Google's mirror of Maven Central; repo.maven.apache.org answers shared CI
    // egress IPs with HTTP 429, which Gradle fails on instead of retrying.
    // Keep mavenCentral() last so portal-only plugins resolve before touching it.
    maven(url = "https://maven-central.storage-download.googleapis.com/maven2/")
    gradlePluginPortal()
    mavenCentral()
  }
}
plugins {
  id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    google()
    maven(url = "https://maven-central.storage-download.googleapis.com/maven2/")
    maven(url = "https://www.jitpack.io") {
      content {
        // Only use JitPack for specific dependencies to avoid unnecessary checks
        includeGroup("io.github.abdallahmehiz")
        includeGroup("com.github.abdallahmehiz")
        includeGroup("com.github.K1rakishou")
        includeGroup("com.github.marlboro-advance")
        includeGroup("com.github.thegrizzlylabs")
        includeGroup("com.github.nanihadesuka")
      }
    }
    // Keep mavenCentral() last so JitPack-only groups never fail on Maven Central HTTP 429.
    mavenCentral()
  }
}

rootProject.name = "Mpv∞"
include(":app")
include(":subtitle-libass")
include(":media3-decoder-ffmpeg")
