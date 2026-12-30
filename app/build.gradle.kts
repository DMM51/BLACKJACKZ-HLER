plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "ch.suarez.bjzaehler"
    compileSdk = 35

    defaultConfig {
        applicationId = "ch.suarez.bjzaehler"
        minSdk = 26
        targetSdk = 35
        versionCode = 25
        versionName = "5.0"

        // KI-Lesehilfe (onnxruntime) nur für 64-Bit-Handys mitliefern: hält die APK kleiner
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    // Fester Debug-Schlüssel, damit neue Versionen über die alte installiert werden können
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")

    // Kamera (zuschaltbar)
    val camerax = "1.4.2"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")

    // KI-Lesehilfe für die Kartenecken (Modell wird beim Build geladen)
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")

    testImplementation("junit:junit:4.13.2")
}
