plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val releaseKeystorePath: String = listOfNotNull(
    System.getenv("HARMONYDROID_KEYSTORE_PATH"),
    System.getenv("DROIDDOCK_KEYSTORE_PATH"),
    "${System.getProperty("user.home")}/.android/harmonydroid-companion-release.jks",
    "${System.getProperty("user.home")}/.android/droiddock-companion-release.jks",
).firstOrNull { file(it).exists() }
    ?: "${System.getProperty("user.home")}/.android/harmonydroid-companion-release.jks"
val releaseKeystoreFile = file(releaseKeystorePath)

android {
    namespace = "com.harmonydroid.companion"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.harmonydroid.companion"
        minSdk = 29
        targetSdk = 35
        versionCode = 14
        versionName = "0.5.1"
    }

    signingConfigs {
        if (releaseKeystoreFile.exists()) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = System.getenv("HARMONYDROID_KEYSTORE_PASS")
                    ?: System.getenv("DROIDDOCK_KEYSTORE_PASS")
                    ?: "droiddock2026"
                keyAlias = System.getenv("HARMONYDROID_KEY_ALIAS")
                    ?: System.getenv("DROIDDOCK_KEY_ALIAS")
                    ?: "droiddock"
                keyPassword = System.getenv("HARMONYDROID_KEY_PASS")
                    ?: System.getenv("DROIDDOCK_KEY_PASS")
                    ?: "droiddock2026"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (releaseKeystoreFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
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

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
        }
    }

    applicationVariants.all {
        val variant = this
        variant.outputs
            .map { it as com.android.build.gradle.internal.api.BaseVariantOutputImpl }
            .forEach { output ->
                if (variant.buildType.name == "release") {
                    output.outputFileName = "HarmonyDroid-Companion.apk"
                }
            }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    implementation("androidx.camera:camera-core:1.4.0")
    implementation("androidx.camera:camera-camera2:1.4.0")
    implementation("androidx.camera:camera-lifecycle:1.4.0")
    implementation("androidx.camera:camera-view:1.4.0")
    implementation("com.google.zxing:core:3.5.3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
