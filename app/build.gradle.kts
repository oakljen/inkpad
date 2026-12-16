import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Release signing details live OUTSIDE the repo (never committed). Point INKPAD_KEYSTORE_PROPS at a
// properties file (storeFile, storePassword, keyAlias, keyPassword), or use ~/.inkpad-signing/keystore.properties.
val signingProps = Properties().apply {
    val path = System.getenv("INKPAD_KEYSTORE_PROPS")
        ?: "${System.getProperty("user.home")}/.inkpad-signing/keystore.properties"
    val f = file(path)
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.oakljen.inkpad"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.oakljen.inkpad"
        minSdk = 30
        targetSdk = 36
        versionCode = 5
        versionName = "1.3.0"
        // Phones and tablets are ARM; dropping x86 native libraries roughly halves the APK.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        if (signingProps.getProperty("storeFile") != null) {
            create("release") {
                storeFile = file(signingProps.getProperty("storeFile"))
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = signingProps.getProperty("keyAlias")
                keyPassword = signingProps.getProperty("keyPassword")
            }
        }
    }

    // Two builds of the same app (same id, version and key): "github" is the APK on the GitHub releases page,
    // "play" is the bundle for Google Play. The Play build has no "All files access" (backup goes to a folder
    // the user picks; see src/play/AndroidManifest.xml) and no GitHub update check.
    flavorDimensions += "store"
    productFlavors {
        create("github") {
            dimension = "store"
            isDefault = true
            buildConfigField("boolean", "PLAY_STORE", "false")
        }
        create("play") {
            dimension = "store"
            buildConfigField("boolean", "PLAY_STORE", "true")
        }
    }

    buildTypes {
        release {
            // Signed with the release key when its details are available (see above).
            signingConfigs.findByName("release")?.let { signingConfig = it }
            isDebuggable = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation("androidx.documentfile:documentfile:1.0.1")
    // On-device handwriting recognition (the language model is downloaded once on first use).
    implementation("com.google.mlkit:digital-ink-recognition:19.0.0")
    testImplementation(libs.junit)
}
