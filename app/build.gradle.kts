import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// Pass `-PenableAmap=false` to build a lightweight pure-FOSS APK without the proprietary AMap SDK.
val amapEnabled = providers.gradleProperty("enableAmap").map { it.toBoolean() }.getOrElse(true)

android {
    namespace = "com.lingyuwings.memotrace"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.lingyuwings.memotrace"
        minSdk = 29
        targetSdk = 35
        versionCode = 3
        versionName = "0.2.1"
    }

    sourceSets {
        getByName("main") {
            java.srcDir(if (amapEnabled) "src/amap/java" else "src/foss/java")
        }
    }

    // Users must be able to change language without fetching a language split.
    bundle {
        language {
            enableSplit = false
        }
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    packaging {
        jniLibs {
            // Strip unused AMap Location native engine; only the 3D map renderer is used.
            excludes += "**/libapssdk.so"
        }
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
    implementation(libs.gson)
    implementation(libs.androidx.exif)
    if (amapEnabled) {
        implementation(libs.amap.android)
    }
    ksp(libs.androidx.room.compiler)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
