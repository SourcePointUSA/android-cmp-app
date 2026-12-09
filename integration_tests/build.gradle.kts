plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

apply(from = rootDir.resolve("gradleutils/test_config.gradle"))

android {
    namespace = "com.sourcepoint.cmplibrary"
    compileSdk = 35

    defaultConfig {
        minSdk = 23

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Didomi is a process-wide singleton: every test runs in a fresh process with clean app data
        testInstrumentationRunnerArguments["clearPackageData"] = "true"
        consumerProguardFiles("consumer-rules.pro")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    sourceSets {
        // The sample app's local Didomi configurations (didomi_config_gdpr.json, didomi_config_usnat.json), reused by the migration tests
        getByName("androidTest").assets.srcDir("../samples/app/src/main/assets")
    }
    testOptions {
        execution = "ANDROIDX_TEST_ORCHESTRATOR"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "11"
    }
}

dependencies {
    implementation(project(":cmplibrary"))
    androidTestImplementation("androidx.activity:activity:1.9.3")
    androidTestImplementation("androidx.fragment:fragment:1.8.5")
    implementation("com.sourcepoint:core:0.1.17")
    implementation("org.jetbrains.kotlinx:kotlinx-datetime:0.6.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
}
