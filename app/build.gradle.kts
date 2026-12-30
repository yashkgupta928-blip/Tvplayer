plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "app.tvplayer"
    compileSdk = 35
    defaultConfig { applicationId = "app.tvplayer"; minSdk = 26; targetSdk = 35; versionCode = 1; versionName = "0.2"
        buildConfigField("String", "TMDB_KEY", "\"${System.getenv("TMDB_API_KEY") ?: ""}\"")
        ndk { abiFilters += "armeabi-v7a" } }
    signingConfigs { create("own") { storeFile = file("tv.p12"); storeType = "pkcs12"; storePassword = "tvplayer"; keyAlias = "tv"; keyPassword = "tvplayer" } }
    buildTypes { release { isMinifyEnabled = true; isShrinkResources = true; signingConfig = signingConfigs.getByName("own")
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "rules.pro") } }
    packaging { resources.excludes += "META-INF/versions/**" }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("eu.agno3.jcifs:jcifs-ng:2.1.10")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("net.java.dev.jna:jna:5.14.0@aar")
}
