plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "ai.nolee.notetaker"
    compileSdk = 35

    defaultConfig {
        applicationId = if (project.hasProperty("onboardingTest")) "ai.nolee.notetaker.open.onboarding" else if (project.hasProperty("uiPreview")) "ai.nolee.notetaker.open.preview" else if (project.hasProperty("isolatedVaultTest")) "ai.nolee.notetaker.open.vaulttest" else "ai.nolee.notetaker.open"
        if (project.hasProperty("onboardingTest")) manifestPlaceholders["appLabel"] = "Notetaker Onboarding"
        else if (project.hasProperty("uiPreview")) manifestPlaceholders["appLabel"] = "Notetaker UI Preview"
        else if (project.hasProperty("isolatedVaultTest")) manifestPlaceholders["appLabel"] = "Notetaker Vault Test"
        else manifestPlaceholders["appLabel"] = "@string/app_name"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-validation"
        vectorDrawables.useSupportLibrary = true
        ndk { abiFilters += "arm64-v8a" }
    }
    buildTypes {
        release {
            isMinifyEnabled = false

        }
        debug { applicationIdSuffix = ".debug"; versionNameSuffix = "-debug" }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_11; targetCompatibility = JavaVersion.VERSION_11 }
    kotlinOptions { jvmTarget = "11" }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.work:work-runtime-ktx:2.11.2")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.github.jaredmdobson:concentus:1.0.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
