plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.chaquo.python")
}

val vendorReticleDir = rootProject.layout.projectDirectory.dir("vendor/reticle")
val stagedReticlePythonDir = layout.buildDirectory.dir("generated/reticle_python")

// Stage ONLY runtime Python modules from the pinned vendor/reticle submodule.
// Excludes docs, benchmarks, tests, CLI entrypoint (run.py), traces, and caches.
val stageReticleEngine by tasks.registering(Sync::class) {
    description = "Stage required runtime Python modules from vendor/reticle into build directory."
    from(vendorReticleDir.dir("engine")) {
        include("*.py")
        into("engine")
    }
    from(vendorReticleDir.dir("protocol")) {
        include("*.py")
        into("protocol")
    }
    from(vendorReticleDir.file("recorder.py"))
    exclude("**/__pycache__/**", "**/*.pyc", "**/*.pyo")
    into(stagedReticlePythonDir)
}

val requestedAbis = providers.gradleProperty("reticle.abi")
    .map { raw -> raw.split(",").map { it.trim() }.filter { it.isNotEmpty() } }
    .orElse(listOf("arm64-v8a", "x86_64"))

val configuredBuildPython = providers.gradleProperty("reticle.buildPython").orNull

android {
    namespace = "com.reticle.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.reticle.app"
        minSdk = 33
        targetSdk = 36
        versionCode = 1
        versionName = "0.3.0-phase3a"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += requestedAbis.get()
        }
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "ENABLE_DEBUG_SIMULATOR", "true")
        }
        release {
            isMinifyEnabled = false
            buildConfigField("boolean", "ENABLE_DEBUG_SIMULATOR", "false")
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

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

chaquopy {
    defaultConfig {
        version = "3.11"
        if (!configuredBuildPython.isNullOrBlank()) {
            buildPython(configuredBuildPython)
        } else if (System.getProperty("os.name").lowercase().contains("win")) {
            buildPython("py", "-3.11")
        } else {
            buildPython("python3.11")
        }
        pip {
            // Single third-party runtime dependency from vendor/reticle/requirements.txt
            install("requests==2.32.3")
        }
    }

    sourceSets {
        getByName("main") {
            srcDir("src/main/python")
            srcDir(stagedReticlePythonDir)
        }
        getByName("debug") {
            srcDir("src/debug/python")
        }
    }
}

tasks.configureEach {
    if (name.contains("PythonSources", ignoreCase = true) ||
        name.startsWith("merge") && name.endsWith("Assets") ||
        name == "preBuild"
    ) {
        dependsOn(stageReticleEngine)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.04.01")
    implementation(composeBom)
    testImplementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.fragment:fragment-ktx:1.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.10.1")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")

    // Google Code Scanner (no CAMERA permission required)
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    implementation("com.google.android.gms:play-services-base:18.5.0")

    // Unit testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")

    // Instrumented tests
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
