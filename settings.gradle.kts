pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.10.0"
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Local FFmpeg AAR (see README) is resolved via flatDir if you copy it into app/libs.
        flatDir { dirs("app/libs") }
    }
}

rootProject.name = "VibeOn Media Player"
include(":app")

// --- OPTIONAL: official Media3 FFmpeg audio decoder (not on Maven) ----------------------------
// 1. git clone https://github.com/androidx/media  (sibling folder ../media)
// 2. Build the native libs:  libraries/decoder_ffmpeg/src/main/jni/build_ffmpeg.sh  (see README)
// 3. Uncomment the composite build below to depend on the freshly built module:
//
// includeBuild("../media") {
//     dependencySubstitution {
//         substitute(module("androidx.media3:media3-decoder-ffmpeg"))
//             .using(project(":lib-decoder-ffmpeg"))
//     }
// }
//
// Or skip the composite build and drop a prebuilt media3-decoder-ffmpeg.aar into app/libs
// (the flatDir repo above + the commented implementation() line in app/build.gradle.kts).
