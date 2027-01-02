import java.io.File
import java.util.Properties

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

val isReleaseTaskRequested = gradle.startParameter.taskNames.any {
    it.contains("Release", ignoreCase = true)
}

val requestedAbis = providers.gradleProperty("reticle.abi")
    .map { raw -> raw.split(",").map { it.trim() }.filter { it.isNotEmpty() } }
    .orElse(if (isReleaseTaskRequested) listOf("arm64-v8a") else listOf("arm64-v8a", "x86_64"))

val configuredBuildPython = providers.gradleProperty("reticle.buildPython").orNull

// Include loopback Sony simulator in pre-release candidate builds (override with -Preticle.includeSimulator=false for 1.0 GA).
val includeReleaseSimulator = providers.gradleProperty("reticle.includeSimulator")
    .map { it.equals("true", ignoreCase = true) }
    .orElse(true)
    .get()

// Load local release signing credentials from git-ignored keystore.properties, environment, or Gradle properties.
val keystoreProperties = Properties().apply {
    val propsFile = rootProject.file("keystore.properties")
    if (propsFile.isFile) {
        propsFile.inputStream().use { load(it) }
    }
}

fun signingValue(propKey: String, envKey: String, gradleKey: String): String? {
    return keystoreProperties.getProperty(propKey)?.takeIf { it.isNotBlank() }
        ?: System.getenv(envKey)?.takeIf { it.isNotBlank() }
        ?: providers.gradleProperty(gradleKey).orNull?.takeIf { it.isNotBlank() }
}

val releaseStorePath = signingValue("storeFile", "RETICLE_KEYSTORE_PATH", "reticle.keystore.path")
val releaseStorePassword = signingValue("storePassword", "RETICLE_KEYSTORE_PASSWORD", "reticle.keystore.password")
val releaseKeyAlias = signingValue("keyAlias", "RETICLE_KEY_ALIAS", "reticle.keystore.alias")
val releaseKeyPassword = signingValue("keyPassword", "RETICLE_KEY_PASSWORD", "reticle.keystore.keyPassword")
val hasReleaseSigning = !releaseStorePath.isNullOrBlank() &&
    !releaseStorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank()

android {
    namespace = "com.reticle.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.reticle.app"
        minSdk = 33
        targetSdk = 36
        versionCode = 3
        versionName = "0.9.0-rc.2"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += requestedAbis.get()
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                val resolved = File(releaseStorePath!!)
                storeFile = if (resolved.isAbsolute) resolved else rootProject.file(releaseStorePath)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "ENABLE_DEBUG_SIMULATOR", "true")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            buildConfigField("boolean", "ENABLE_DEBUG_SIMULATOR", includeReleaseSimulator.toString())
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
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
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/DEPENDENCIES",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json",
            )
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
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
        if (includeReleaseSimulator) {
            getByName("release") {
                srcDir("src/debug/python")
            }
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
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.10.1")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")

    // Google Code Scanner (no CAMERA permission required)
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    implementation("com.google.android.gms:play-services-base:18.5.0")

    constraints {
        implementation("androidx.fragment:fragment:1.8.6") {
            because("Upgrade transitive fragment:1.0.0 pulled by play-services-base for ActivityResult APIs")
        }
    }

    // Unit testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")

    // Instrumented & debug-only preview tooling
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
