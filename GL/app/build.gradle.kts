plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
configurations.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "androidx.core" &&
            (requested.name == "core" || requested.name == "core-ktx")) {
            useVersion("1.15.0")
            because("Keep AndroidX Core compatible with compileSdk 35 and AGP 8.7.3")
        }
        if (requested.group == "org.jetbrains.kotlin" &&
            requested.name.startsWith("kotlin-stdlib")) {
            useVersion("2.0.21")
            because("Keep Kotlin standard library metadata compatible with the project's Kotlin 2.0.21 compiler")
        }
    }
}

android {
    namespace = "com.cobods.gl"
    compileSdk = 35
    buildFeatures { buildConfig = true }
    defaultConfig {
        applicationId = "com.cobods.glweb"
        minSdk = 26
        targetSdk = 35
        versionCode = 10495
        versionName = "4.9.14"
        ndk { abiFilters += listOf("arm64-v8a") }
    }
    val stableStorePath = System.getenv("GL_KEYSTORE_PATH")
    val stableStorePassword = System.getenv("GL_KEYSTORE_PASSWORD")
    val stableKeyAlias = System.getenv("GL_KEY_ALIAS")
    val stableKeyPassword = System.getenv("GL_KEY_PASSWORD")
    if (!stableStorePath.isNullOrBlank() && !stableStorePassword.isNullOrBlank() &&
        !stableKeyAlias.isNullOrBlank() && !stableKeyPassword.isNullOrBlank()) {
        signingConfigs {
            create("stable") {
                storeFile = file(stableStorePath)
                storePassword = stableStorePassword
                keyAlias = stableKeyAlias
                keyPassword = stableKeyPassword
            }
        }
    }
    buildTypes {
        debug {
            if (!stableStorePath.isNullOrBlank() && !stableStorePassword.isNullOrBlank() &&
                !stableKeyAlias.isNullOrBlank() && !stableKeyPassword.isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("stable")
            }
        }
        release {
            isMinifyEnabled = false
            if (!stableStorePath.isNullOrBlank() && !stableStorePassword.isNullOrBlank() &&
                !stableKeyAlias.isNullOrBlank() && !stableKeyPassword.isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("stable")
            }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("org.mozilla.geckoview:geckoview:146.0.20251217121356")
}
