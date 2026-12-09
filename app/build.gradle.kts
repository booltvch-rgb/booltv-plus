plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

fun publicSetting(name: String, fallback: String = ""): String {
    val value = providers.gradleProperty(name).orElse(providers.environmentVariable(name)).orElse(fallback).get()
    require(value.matches(Regex("[A-Za-z0-9._/-]*"))) { "Invalid characters in $name" }
    return "\"$value\""
}

android {
    namespace = "com.bool.iptv"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.bool.tvplus"
        minSdk = 26
        targetSdk = 35
        versionCode = 8
        versionName = "1.5.2"
        val catalogRepo = providers.gradleProperty("BOOL_KIDS_CATALOG_REPOSITORY").orElse(providers.environmentVariable("BOOL_KIDS_CATALOG_REPOSITORY")).orElse("booltvch-rgb/ofek-catalog").get()
        require(catalogRepo.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) { "Invalid catalog repository" }
        buildConfigField("String", "KIDS_CATALOG_URL", "\"https://github.com/$catalogRepo/releases/download/kids-catalog-current/kids-catalog.json\"")
        buildConfigField("String", "TELEGRAM_API_ID", publicSetting("BOOL_TELEGRAM_API_ID"))
        buildConfigField("String", "TELEGRAM_API_HASH", publicSetting("BOOL_TELEGRAM_API_HASH"))
        buildConfigField("String", "FIREBASE_PROJECT", publicSetting("BOOL_FIREBASE_PROJECT"))
        buildConfigField("String", "FIREBASE_WEB_API_KEY", publicSetting("BOOL_FIREBASE_WEB_API_KEY"))
        buildConfigField("String", "UPDATE_REPOSITORY", publicSetting("BOOL_UPDATE_REPOSITORY", "booltvch-rgb/booltv-plus"))
        // נגן הגיבוי (VLC) כולל ספריות מקומיות: רק למעבדי ARM (טלפונים וטלוויזיות)
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
    }

    // Use a persistent private signing identity if explicitly provisioned in CI.
    val signingFile = providers.environmentVariable("BOOL_PLUS_SIGNING_FILE").orNull
    if (!signingFile.isNullOrBlank()) {
        signingConfigs.create("plusDistribution") {
            storeFile = file(signingFile)
            storePassword = providers.environmentVariable("BOOL_PLUS_SIGNING_STORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("BOOL_PLUS_SIGNING_ALIAS").get()
            keyPassword = providers.environmentVariable("BOOL_PLUS_SIGNING_KEY_PASSWORD").get()
        }
        buildTypes.getByName("debug").signingConfig = signingConfigs.getByName("plusDistribution")
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("plusDistribution")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    // הספריות המקומיות של VLC נשמרות דחוסות: קובץ ההתקנה קטן בהרבה
    packaging { jniLibs { useLegacyPackaging = true } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.maxHeapSize = "2g"; it.jvmArgs("-Xss4m") }
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // קוד QR להגדרה מהטלפון
    implementation("com.google.zxing:core:3.5.3")
    implementation("org.videolan.android:libvlc-all:3.6.5")
    implementation("io.github.tdlib-android:core:0.1.4")
    implementation("com.pierfrancescosoffritti.androidyoutubeplayer:core:13.0.0")

    // בדיקות: ממשק טלוויזיה ושלט, על המחשב (Robolectric)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.13")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
