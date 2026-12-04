import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

val localConfig = rootProject.layout.projectDirectory.file("local.properties").asFile
val localProperties = Properties().apply {
    if (localConfig.isFile) localConfig.inputStream().use(::load)
}
val amapAndroidKey = providers.environmentVariable("AMAP_ANDROID_KEY").orNull
    ?.takeIf(String::isNotBlank)
    ?: localProperties.getProperty("amap.androidKey", "").trim()
require(amapAndroidKey.matches(Regex("[A-Za-z0-9_-]*"))) {
    "AMAP_ANDROID_KEY contains unexpected characters"
}
val googleMapsKey = providers.environmentVariable("GOOGLE_MAPS_KEY").orNull
    ?.takeIf(String::isNotBlank)
    ?: localProperties.getProperty("google.mapsKey", "").trim()
require(googleMapsKey.matches(Regex("[A-Za-z0-9_-]*"))) {
    "GOOGLE_MAPS_KEY contains unexpected characters"
}

android {
    namespace = "com.lingyuwings.memotrace"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.lingyuwings.memotrace"
        minSdk = 29
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0"
        manifestPlaceholders["amapAndroidKey"] = amapAndroidKey
        buildConfigField("String", "AMAP_ANDROID_KEY", "\"$amapAndroidKey\"")
        buildConfigField("String", "GOOGLE_MAPS_KEY", "\"$googleMapsKey\"")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

ksp {
    arg("room.schemaLocation", layout.projectDirectory.dir("schemas").asFile.path)
}

dependencies {
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.exif)
    implementation(libs.amap.android)
    ksp(libs.androidx.room.compiler)
    testImplementation(libs.junit)
}
