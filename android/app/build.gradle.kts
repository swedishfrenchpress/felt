import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.screenshot)
}

screenshotTests {
    // References are rendered on macOS, CI renders on Linux: faint gradient
    // bands (the scroll edge fade) round 1/255 differently between the two —
    // a handful of pixels per image. The threshold is a percent of differing
    // pixels, so 0.01 passes that platform jitter (worst observed: 0.0007%)
    // while any real layout change still fails by orders of magnitude.
    imageDifferenceThreshold = 0.01f
}

android {
    experimentalProperties["android.experimental.enableScreenshotTest"] = true
    namespace = "com.swedishfrenchpress.felt"
    // 37: required by the compose 1.12/material3 1.5 alpha line (M3 Expressive).
    compileSdk = 37

    defaultConfig {
        applicationId = "com.swedishfrenchpress.felt"
        minSdk = 26
        targetSdk = 36
        versionCode = 5
        versionName = "0.3.2"
        val updateManifestUrl = (project.findProperty("felt.updateManifestUrl") as String?)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "https://github.com/swedishfrenchpress/felt/releases/latest/download/android-update.json"
        buildConfigField("String", "UPDATE_MANIFEST_URL", "\"$updateManifestUrl\"")
        testInstrumentationRunner = "com.swedishfrenchpress.felt.test.FeltUiTestRunner"
        testInstrumentationRunnerArguments["clearPackageData"] = "true"
        testInstrumentationRunnerArguments["useTestStorageService"] = "true"
        vectorDrawables {
            useSupportLibrary = true
        }
        // The vault engine's native search kernel (vaultkit/native) is built
        // for the processors phones and emulators have. Where it is missing,
        // or the processor lacks the SHA-256 instructions, the engine uses
        // its kernel written in Kotlin, with the same results.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("../vaultkit/native/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    val keystorePropertiesFile = rootProject.file("keystore.properties")
    val keystoreProperties = Properties().apply {
        if (keystorePropertiesFile.exists()) {
            keystorePropertiesFile.inputStream().use { load(it) }
        }
    }
    val releaseStorePath = keystoreProperties.getProperty("storeFile")
        ?: System.getenv("FELT_KEYSTORE_PATH")
    val releaseStorePassword = keystoreProperties.getProperty("storePassword")
        ?: System.getenv("FELT_KEYSTORE_PASSWORD")
    val releaseKeyAlias = keystoreProperties.getProperty("keyAlias")
        ?: System.getenv("FELT_KEY_ALIAS")
    val releaseKeyPassword = keystoreProperties.getProperty("keyPassword")
        ?: System.getenv("FELT_KEY_PASSWORD")
    val hasReleaseSigning = !releaseStorePath.isNullOrBlank() &&
        !releaseStorePassword.isNullOrBlank() &&
        !releaseKeyAlias.isNullOrBlank() &&
        !releaseKeyPassword.isNullOrBlank()

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(releaseStorePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        jvmToolchain(17)
        compilerOptions {
            // The app adopts M3 Expressive wholesale (theme, motion, components).
            freeCompilerArgs.add("-opt-in=androidx.compose.material3.ExperimentalMaterial3ExpressiveApi")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
    }

    // Test doubles the JVM unit tests and the device tests both use.
    sourceSets.getByName("test").java.srcDir("src/sharedTest/java")
    sourceSets.getByName("androidTest").java.srcDir("src/sharedTest/java")
    // The vault engine's own fixtures (the iPhone engine's answers), read in
    // place by the device tests that hold the engine to them on Android.
    sourceSets.getByName("androidTest").assets.srcDir("../vaultkit/src/test/resources")

    testOptions {
        execution = "ANDROIDX_TEST_ORCHESTRATOR"
        animationsDisabled = true
        // The app logs through android.util.Log, which the JVM unit tests
        // only have as a stub.
        unitTests.isReturnDefaultValues = true
        managedDevices {
            localDevices {
                create("pixel2Api35") {
                    device = "Pixel 2"
                    apiLevel = 35
                    // The primary CI suite is instrumentation-only. ATD removes
                    // background services that are irrelevant to tests, reducing
                    // memory/CPU pressure on GitHub-hosted runners and making the
                    // long managed-device run less prone to losing ADB.
                    systemImageSource = "aosp-atd"
                }
                create("modernApi36") {
                    device = "Pixel 6"
                    apiLevel = 36
                    systemImageSource = "aosp"
                }
                create("tabletApi35") {
                    device = "Pixel Tablet"
                    apiLevel = 35
                    systemImageSource = "aosp-atd"
                }
            }
        }
    }
}

// SHRINCSnet's engine is the iPhone's Rust core (ios/ShrincsKit/RustCore),
// built in place with cargo-ndk: one libshrincs_core.so per processor type,
// which the app reaches through one JNI function (ShrincsCore). It needs
// rustup's Android targets and cargo-ndk on the computer that builds.
val shrincsCore: File = rootProject.file("../ios/ShrincsKit/RustCore")
val shrincsLibs: File = layout.buildDirectory.dir("shrincs/jniLibs").get().asFile
val buildShrincsCore by tasks.registering(Exec::class) {
    description = "Builds SHRINCSnet's Rust engine for Android"
    inputs.dir(shrincsCore.resolve("src"))
    inputs.files(shrincsCore.resolve("Cargo.toml"), shrincsCore.resolve("Cargo.lock"))
    outputs.dir(shrincsLibs)
    workingDir = shrincsCore
    val cargoBin = System.getenv("CARGO_HOME")?.let { "$it/bin" } ?: "${System.getProperty("user.home")}/.cargo/bin"
    val cargo = File(cargoBin, "cargo").takeIf { it.exists() }?.path ?: "cargo"
    environment("PATH", "$cargoBin${File.pathSeparator}${System.getenv("PATH")}")
    commandLine(
        cargo, "ndk",
        "-t", "arm64-v8a", "-t", "armeabi-v7a", "-t", "x86_64",
        "--platform", "26",
        "-o", shrincsLibs.path,
        "build", "--release", "--lib",
    )
    doFirst { environment("ANDROID_NDK_HOME", android.ndkDirectory.path) }
}
android.sourceSets.getByName("main").jniLibs.srcDir(shrincsLibs)
tasks.named("preBuild") { dependsOn(buildShrincsCore) }

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.concurrent.futures)
    implementation(libs.androidx.concurrent.futures.ktx)
    implementation(libs.androidx.metrics.performance)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.work.runtime)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.datetime)
    implementation(libs.zxing.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.mlkit.barcode.scanning)
    implementation(libs.okhttp)
    implementation(libs.bcprov)
    implementation(libs.bdk.android)
    implementation(libs.coil.compose)
    // The quantum vault's engine, and the native curve code it needs on a phone.
    implementation(libs.vaultkit)
    implementation(libs.secp256k1.android)

    testImplementation(libs.junit)
    // The curve code for the computer the unit tests run on.
    testRuntimeOnly(libs.secp256k1.jvm.darwin)
    testRuntimeOnly(libs.secp256k1.jvm.linux)
    testRuntimeOnly(libs.secp256k1.jvm.mingw)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.core.ktx)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.test.uiautomator)
    androidTestImplementation(libs.androidx.concurrent.futures)
    androidTestImplementation(libs.androidx.concurrent.futures.ktx)
    androidTestImplementation(libs.androidx.work.testing)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4.accessibility)
    androidTestUtil(libs.androidx.test.orchestrator)
    androidTestUtil(libs.androidx.test.services)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    screenshotTestImplementation(libs.screenshot.validation.api)
    screenshotTestImplementation(libs.androidx.compose.ui.tooling)
}
