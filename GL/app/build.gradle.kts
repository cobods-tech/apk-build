plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.cobods.gl"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.cobods.gl"
        minSdk = 23
        targetSdk = 35
        versionCode = 10302
        versionName = "S1.3.2"
    }
    signingConfigs {
        create("glStable") {
            storeFile = rootProject.file("../signing/notes_signing.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("glStable")
        }
        release {
            signingConfig = signingConfigs.getByName("glStable")
            isMinifyEnabled = false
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
}
