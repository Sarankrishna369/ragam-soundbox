plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.shopsoundbox.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.shopsoundbox.app"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }

    buildFeatures {
        buildConfig = true
    }

    flavorDimensions += "appMode"
    productFlavors {
        create("counter") {
            dimension = "appMode"
            applicationId = "com.ragam.counter"
            buildConfigField("boolean", "IS_COUNTER_APP", "true")
            buildConfigField("String", "APP_TAG", "\"COUNTER\"")
        }
        create("soundbox") {
            dimension = "appMode"
            applicationId = "com.ragam.soundbox"
            buildConfigField("boolean", "IS_COUNTER_APP", "false")
            buildConfigField("String", "APP_TAG", "\"SOUNDBOX\"")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
