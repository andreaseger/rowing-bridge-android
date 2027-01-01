plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val appVersion = providers.gradleProperty("appVersion").get()
val keystore = providers.environmentVariable("SIGNING_KEYSTORE").orNull

android {
    namespace = "io.a6.rowingbridge"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.a6.rowingbridge"
        minSdk = 33
        targetSdk = 37
        versionName = appVersion + providers.gradleProperty("versionSuffix").getOrElse("")
        // 2026.12.3 -> 20261203
        versionCode =
            appVersion.split(".").map(String::toInt).let { (year, month, patch) ->
                (year * 100 + month) * 100 + patch
            }
        // Kept out of the repository. Without it, the key has to be entered in the app.
        val antNetworkKey = providers.environmentVariable("ANT_NETWORK_KEY").getOrElse("").trim()
        require(antNetworkKey.matches(Regex("([0-9a-fA-F]{16})?"))) { "ANT_NETWORK_KEY needs 16 hex digits" }
        buildConfigField("String", "ANT_NETWORK_KEY", "\"$antNetworkKey\"")
    }

    signingConfigs {
        if (keystore != null) {
            create("release") {
                storeFile = file(keystore)
                storePassword = providers.environmentVariable("SIGNING_PASSWORD").get()
                keyAlias = "rowing-bridge"
                keyPassword = storePassword
            }
        }
    }

    // Lint, tests and APK all use the release variant, so CI compiles the app once.
    testBuildType = "release"

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Without the CI key the APK still installs, but can't update a CI build.
            signingConfig = signingConfigs.getByName(if (keystore != null) "release" else "debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // The test recordings double as the simulated rower in debug builds.
    sourceSets
        .getByName("debug")
        .assets.directories
        .add("src/test/resources")

    lint {
        warningsAsErrors = true
        // Update notices would break unrelated builds.
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion", "OldTargetApi")
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.compose)
    implementation(libs.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.json)
    testImplementation(libs.coroutines.test)
}
