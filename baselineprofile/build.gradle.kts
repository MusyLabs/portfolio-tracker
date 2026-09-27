plugins {
    id("com.android.test")
    id("org.jetbrains.kotlin.android")
    id("androidx.baselineprofile")
}

// Baseline Profile Generator module (AGP 8.2+ template, hand-rolled per
// skydoves/generating-baseline-profiles): the BaselineProfileRule test below
// drives startup + market-grid scroll + detail navigation on a Gradle Managed
// Device; `./gradlew :app:generateReleaseBaselineProfile` merges the resulting
// baseline-prof.txt into the release APK so ART AOT-compiles the hot paths.
android {
    namespace = "com.pouya.portfolio.baselineprofile"
    compileSdk = 35

    defaultConfig {
        minSdk = 28
        targetSdk = 34
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions.managedDevices.localDevices {
        create("pixel6Api33") {
            device = "Pixel 6"
            apiLevel = 33
            systemImageSource = "aosp"
        }
    }

    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true
}

baselineProfile {
    // Run profile generation on the Gradle Managed Device above — never
    // expect a connected device (CI has none).
    managedDevices += "pixel6Api33"
    useConnectedDevices = false
}

dependencies {
    implementation("androidx.benchmark:benchmark-macro-junit4:1.3.3")
    implementation("androidx.test.ext:junit:1.2.1")
    implementation("androidx.test.uiautomator:uiautomator:2.3.0")
    implementation("androidx.test.espresso:espresso-core:3.6.1")
}
