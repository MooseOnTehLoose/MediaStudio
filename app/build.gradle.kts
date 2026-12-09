import java.util.Properties

plugins {
    id("com.android.application")
}

// Release signing. The key lives outside the repo: by default in
// ~/Android/keys/mediastudio-release.properties (storeFile, storePassword,
// keyAlias, keyPassword), or wherever -Pmediastudio.signing=<file> points,
// or in the environment (the release workflow): MEDIASTUDIO_STORE_FILE,
// MEDIASTUDIO_STORE_PASSWORD, MEDIASTUDIO_KEY_ALIAS and MEDIASTUDIO_KEY_PASSWORD.
// Without any of them, release builds are unsigned.
val signingFile = file(
    providers.gradleProperty("mediastudio.signing").orNull
        ?: "${System.getProperty("user.home")}/Android/keys/mediastudio-release.properties",
)
val signing = Properties().apply {
    val env = mapOf(
        "storeFile" to "MEDIASTUDIO_STORE_FILE",
        "storePassword" to "MEDIASTUDIO_STORE_PASSWORD",
        "keyAlias" to "MEDIASTUDIO_KEY_ALIAS",
        "keyPassword" to "MEDIASTUDIO_KEY_PASSWORD",
    ).mapValues { providers.environmentVariable(it.value).orNull }
    if (env.values.all { !it.isNullOrEmpty() }) {
        env.forEach { (k, v) -> setProperty(k, v) }
    } else if (signingFile.isFile) {
        signingFile.inputStream().use { load(it) }
    }
}

android {
    namespace = "io.github.mooseontehloose.mediastudio"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.mooseontehloose.mediastudio"
        minSdk = 30
        targetSdk = 36
        versionCode = 2
        versionName = "0.1.0-alpha.2"
    }

    signingConfigs {
        if (signing.isNotEmpty()) {
            create("release") {
                storeFile = file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20260814")
}
