// SPDX-License-Identifier: GPL-3.0-only
// Runs models on the phone: a language model for the writing assistant (llama.cpp) and speech recognition for
// dictation (whisper.cpp).

plugins {
    id("com.android.library")
}

android {
    namespace = "helium314.keyboard.llm"
    compileSdk = 37
    ndkVersion = "28.0.13004108"

    defaultConfig {
        // llama.cpp needs Android 6, the app checks before loading it
        minSdk = 23
        consumerProguardFiles("consumer-rules.pro")
        ndk {
            // a model of a few GB needs a 64 bit processor
            abiFilters += "arm64-v8a"
        }
        externalNativeBuild {
            cmake {
                // the debug app needs a fast model too
                arguments += "-DCMAKE_BUILD_TYPE=Release"
                // there are several libraries, which have to share the C++ library
                arguments += "-DANDROID_STL=c++_shared"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    packaging {
        // whisper.cpp also has a library for another kind of speech model, which is not used
        jniLibs.excludes += "**/libparakeet.so"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
