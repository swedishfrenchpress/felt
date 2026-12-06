import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// VaultKit for Android: the engine of felt's quantum vault, in Kotlin.
// A plain JVM library, so it builds and tests without the app, an emulator
// or a phone. See README.md.
plugins {
    // The same Kotlin as the app (android/gradle/libs.versions.toml).
    kotlin("jvm") version "2.2.21"
}

group = "com.swedishfrenchpress.felt"
version = "1"

// ACINQ's secp256k1-kmp, Apache License 2.0: bitcoin-core/secp256k1 0.8.0
// behind JNI, the same release the iPhone engine vendors. Pinned exactly.
val secp256k1 = "0.24.0"

dependencies {
    // The API only. The native code comes from a second artifact, which the
    // user of this library chooses: secp256k1-kmp-jni-android in the app,
    // the ones for a computer in the tests here.
    implementation("fr.acinq.secp256k1:secp256k1-kmp-jvm:$secp256k1")

    // The native code for a computer. The artifact that gathers the three,
    // secp256k1-kmp-jni-jvm, is published for Java 21 and up; its parts are not.
    listOf("darwin", "linux", "mingw").forEach { system ->
        testRuntimeOnly("fr.acinq.secp256k1:secp256k1-kmp-jni-jvm-$system:$secp256k1")
    }
    testImplementation("junit:junit:4.13.2")
    // Only to read the JSON fixtures.
    testImplementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
    }
}

tasks.test {
    useJUnit()
    maxHeapSize = "1g"
    // Where felt's own tools are: dev/pqsb/read-spend.py, two folders up.
    systemProperty("vaultkit.repository", rootDir.parentFile.parentFile.absolutePath)
    // The native kernel, when native/build-host.sh has built it for this computer.
    // VAULTKIT_KERNEL=kotlin runs everything on the Kotlin kernel all the same.
    val native = listOf("libvaultkit.dylib", "libvaultkit.so").map { layout.buildDirectory.file("native/$it").get().asFile }.firstOrNull { it.isFile }
    if (native != null && System.getenv("VAULTKIT_KERNEL") != "kotlin") {
        systemProperty("vaultkit.native.library", native.absolutePath)
    }
    outputs.upToDateWhen { false }
    testLogging {
        events("passed", "skipped", "failed")
        showStandardStreams = true
        exceptionFormat = TestExceptionFormat.FULL
    }
}
