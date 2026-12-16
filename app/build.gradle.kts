import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// With -PlocalModel, LocalModelTest tries the prompts on this computer. See the README.
val localModel = rootProject.file("models/gemma-4-E2B-it.litertlm").takeIf { hasProperty("localModel") }

// Not in the repo. CI writes it from GitHub secrets (see .github/workflows/release.yml).
val releaseKey = rootProject.file("keystore.properties").takeIf { it.exists() }
    ?.let { file -> Properties().apply { file.inputStream().use(::load) } }

android {
    namespace = "dev.clocktock"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "dev.clocktock"
        minSdk = 36 // Android 16, what the Pixel 10 shipped with
        targetSdk = 36
        // The release workflow sets both from the tag. Android only installs an update over an
        // older build if versionCode went up.
        versionCode = providers.gradleProperty("clocktockVersionCode").orNull?.toInt() ?: 1
        versionName = providers.gradleProperty("clocktockVersionName").orNull ?: "0.0.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        if (releaseKey != null) create("release") {
            storeFile = rootProject.file(releaseKey.getProperty("RELEASE_STORE_FILE"))
            storePassword = releaseKey.getProperty("RELEASE_STORE_PASSWORD")
            keyAlias = releaseKey.getProperty("RELEASE_KEY_ALIAS")
            keyPassword = releaseKey.getProperty("RELEASE_KEY_PASSWORD")
        }
    }
    buildTypes {
        debug {
            // Installs next to the released app instead of clashing with it.
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
        }
        release {
            // Without the key, a plain clone can still build something that runs.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    buildFeatures { compose = true }
    // Phrases.kt is used both on the phone (with Gemini Nano) and in local tests.
    sourceSets {
        getByName("test").kotlin.directories.add("src/sharedTest/java")
        if (localModel != null) getByName("test").kotlin.directories.add("src/localModelTest/java")
        getByName("androidTest").kotlin.directories.add("src/sharedTest/java")
    }
}

dependencies {
    implementation("com.google.mlkit:genai-prompt:1.0.0")

    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.19.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // Android's org.json is a stub in local tests

    androidTestImplementation("androidx.test:core-ktx:1.7.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")

    if (localModel != null) testImplementation("com.google.ai.edge.litertlm:litertlm-jvm:0.20.1")
}

if (localModel != null) tasks.withType<Test>().configureEach {
    executable = rootProject.file("models/jdk/Contents/Home/bin/java").path // the engine needs Java 25
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    systemProperty("localModel", localModel.path)
    maxHeapSize = "2g"
    testLogging.showStandardStreams = true
}
