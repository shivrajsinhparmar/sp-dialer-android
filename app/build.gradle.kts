plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.gms.google-services")
}

android {
    namespace = "com.sp.dialer"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.sp.dialer"
        minSdk = 26
        targetSdk = 34
        versionCode = 6
        versionName = "3.0"
    }

    // Same signing key on every build, so a new APK installs over the old app
    // (keeps the phone connected, no uninstall needed).
    signingConfigs {
        create("fixed") {
            storeFile = file("spdialer.keystore")
            storePassword = "spdialer123"
            keyAlias = "spdialer"
            keyPassword = "spdialer123"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("fixed")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("fixed")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")
}
