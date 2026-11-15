// Top-level build file — shared plugin declarations for all modules.

// Overrides the R8 bundled with AGP: AGP 8.13's copy predates Kotlin 2.4 and can't read its
// metadata. AGP picks up whichever R8 is first on the build classpath. Remove once AGP is upgraded.
buildscript {
    repositories {
        google()
    }
    dependencies {
        classpath(libs.r8)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
}
