plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.aacharyashri.medpulsesms"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.aacharyashri.medpulsesms"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"

        // The hospital web app's Base44 app id (from the editor URL).
        buildConfigField("String", "BASE44_APP_ID", "\"6a4cfecfe7b255ad74a0bf7e\"")
        buildConfigField("String", "BASE44_URL", "\"https://app.base44.com\"")
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
