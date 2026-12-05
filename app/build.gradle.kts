import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// ---------------------------------------------------------------------------
// sherpa-onnx (the on-device speech engine) ships as an .aar on GitHub Releases,
// not on Maven. This task downloads the pinned version once into app/libs/.
// ---------------------------------------------------------------------------
val sherpaVersion: String = providers.gradleProperty("sherpaOnnxVersion").get()
val sherpaSha256: String = providers.gradleProperty("sherpaOnnxSha256").orNull.orEmpty().trim()
val sherpaAar: File = layout.projectDirectory.file("libs/sherpa-onnx-$sherpaVersion.aar").asFile

val fetchSherpaOnnx by tasks.registering {
    description = "Downloads the pinned sherpa-onnx Android library."
    inputs.property("version", sherpaVersion)
    inputs.property("sha256", sherpaSha256)
    outputs.file(sherpaAar)
    doLast {
        val url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/sherpa-onnx-$sherpaVersion.aar"
        val partial = File(sherpaAar.parentFile, sherpaAar.name + ".part")
        sherpaAar.parentFile.mkdirs()
        logger.lifecycle("Downloading $url")
        URI(url).toURL().openStream().use { input ->
            partial.outputStream().use { output -> input.copyTo(output) }
        }
        val digest = MessageDigest.getInstance("SHA-256")
        partial.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (sherpaSha256.isNotEmpty() && !actual.equals(sherpaSha256, ignoreCase = true)) {
            partial.delete()
            throw GradleException(
                "sherpa-onnx $sherpaVersion has SHA-256 $actual but gradle.properties pins $sherpaSha256"
            )
        }
        if (sherpaSha256.isEmpty()) {
            logger.warn("sherpa-onnx is not pinned. Set sherpaOnnxSha256=$actual in gradle.properties.")
        }
        if (sherpaAar.exists()) sherpaAar.delete()
        if (!partial.renameTo(sherpaAar)) throw GradleException("Could not move ${partial.name} into place")
    }
}

tasks.named("preBuild") { dependsOn(fetchSherpaOnnx) }

// A fixed signing key lets a new build install over the previous one.
// CI passes it through these environment variables; without them the debug key is used.
val keystorePath: String? = System.getenv("AG_KEYSTORE_FILE")?.takeIf { it.isNotBlank() }
val buildNumber: Int = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

android {
    namespace = "ai.contentivo.audiograbber"
    compileSdk = 35

    defaultConfig {
        applicationId = "ai.contentivo.audiograbber"
        minSdk = 29 // Android 10: the first version that lets apps capture playback audio
        targetSdk = 35
        versionCode = buildNumber
        versionName = "0.1.$buildNumber"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        if (keystorePath != null) {
            create("sideload") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("AG_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("AG_KEY_ALIAS") ?: "audiograbber"
                keyPassword = System.getenv("AG_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (keystorePath != null) "sideload" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(files(sherpaAar).builtBy(fetchSherpaOnnx))

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    implementation(platform("androidx.compose:compose-bom:2025.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
