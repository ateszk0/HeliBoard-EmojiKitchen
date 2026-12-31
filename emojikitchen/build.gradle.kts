// SPDX-License-Identifier: GPL-3.0-only
// Helper app of the Emoji Kitchen stickers. It is the only part with internet permission.
import java.util.Properties

plugins {
    id("com.android.application")
}

// same key as the keyboard: the helper only talks to apps with its own signature
val keystore = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "helium314.keyboard.emojikitchen.helper"
    compileSdk = 37

    defaultConfig {
        applicationId = "helium314.keyboard.emojikitchen.helper"
        minSdk = 21
        targetSdk = 37
        versionCode = 8
        versionName = "1.7" + System.getenv("KITCHEN_BUILD").orEmpty()
    }

    signingConfigs {
        if (keystore.isNotEmpty()) create("release") {
            storeFile = rootProject.file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("storePassword")
            keyAlias = keystore.getProperty("keyAlias")
            keyPassword = keystore.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release")
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    androidComponents.onVariants { variant ->
        variant.outputs.forEach { output ->
            if (output is com.android.build.api.variant.impl.VariantOutputImpl) {
                output.outputFileName = "EmojiKitchen-helper_${defaultConfig.versionName}-${variant.buildType}.apk"
            }
        }
    }
}

dependencies {
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit")
    testImplementation("org.robolectric:robolectric:4.16.1")
}
