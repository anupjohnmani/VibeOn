// Top-level build file — shared plugin declarations for all modules.

// AGP 9's built-in Kotlin depends on KGP 2.2.10. Putting KGP 2.4.0 on the buildscript classpath makes
// AGP compile with it instead, matching the Compose / serialization compiler plugins below.
buildscript {
    repositories {
        mavenCentral()
    }
    dependencies {
        classpath(libs.kotlin.gradle.plugin)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
}
