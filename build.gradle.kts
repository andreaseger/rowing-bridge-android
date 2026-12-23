plugins {
    alias(libs.plugins.android.application) apply false
    // AGP brings its own Kotlin; this pins the version the Compose compiler needs.
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
