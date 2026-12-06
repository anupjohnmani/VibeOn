import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

// TMDB API key, read from local.properties (git-ignored). Blank when unset → poster lookup is a no-op.
val tmdbApiKey: String = localProps.getProperty("TMDB_API_KEY", "")

// Release signing, also from local.properties (RELEASE_STORE_FILE / _STORE_PASSWORD / _KEY_ALIAS /
// _KEY_PASSWORD). The keystore lives outside the repo. When unset, release builds stay unsigned.
val releaseStoreFile: String? = localProps.getProperty("RELEASE_STORE_FILE")?.takeIf { it.isNotBlank() }

android {
    namespace = "com.vibeon.player"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.vibeon.player"
        minSdk = 33
        targetSdk = 35
        versionCode = 3
        versionName = "1.0.2"
        // Shown in Settings › About. Update it (ISO yyyy-MM-dd) together with versionName.
        buildConfigField("String", "RELEASE_DATE", "\"2026-11-18\"")
        vectorDrawables { useSupportLibrary = true }
        buildConfigField("String", "TMDB_API_KEY", "\"$tmdbApiKey\"")
    }

    signingConfigs {
        if (releaseStoreFile != null) {
            create("release") {
                storeFile = file(releaseStoreFile)
                storePassword = localProps.getProperty("RELEASE_STORE_PASSWORD")
                keyAlias = localProps.getProperty("RELEASE_KEY_ALIAS")
                keyPassword = localProps.getProperty("RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfigs.findByName("release")?.let { signingConfig = it }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)

    // Compose (BOM-aligned, except material3 which is pinned for the Expressive components).
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.foundation)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    debugImplementation(libs.androidx.ui.tooling)

    // Coil — async thumbnails (incl. video frame decoding).
    implementation(libs.coil.compose)
    implementation(libs.coil.video)

    // Room — persistent resume positions + played flags.
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // OkHttp + kotlinx.serialization — TMDB movie-poster lookup.
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)

    // Unit tests for pure logic (filename parsing, poster matching).
    testImplementation(libs.junit)

    // Media3 / ExoPlayer — universal container + codec playback.
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.media3.common)
    implementation(libs.androidx.media3.session)
    // GL frame-processor — required by ExoPlayer.setVideoEffects (the "Decoding only" HW-accel tier).
    implementation(libs.androidx.media3.effect)

    // Google Cast (Chromecast) — CastPlayer bridge + framework UI, plus a LAN HTTP server to
    // stream local files to the receiver.
    implementation(libs.androidx.media3.cast)
    implementation(libs.play.services.cast.framework)
    implementation(libs.nanohttpd)

    // ---- FFmpeg audio software-decoder fallback (AC3/EAC3/DTS/TrueHD/etc.) --------------------
    // Jellyfin's prebuilt of the official media3 decoder_ffmpeg module. UniversalRenderersFactory's
    // EXTENSION_RENDERER_MODE_PREFER picks its FfmpegAudioRenderer up reflectively, giving software
    // decoding for Dolby/DTS audio that many phones (Pixels included) can't decode natively —
    // without it, an MKV with an E-AC3 track fails playback outright.
    // Alternatives if this artifact ever lags media3 (see README + settings.gradle.kts):
    //   (a) Composite build from source:  implementation(libs.androidx.media3.decoder.ffmpeg)
    //   (b) Own prebuilt AAR:             implementation(files("libs/media3-decoder-ffmpeg.aar"))
    implementation(libs.media3.ffmpeg.decoder)
}
