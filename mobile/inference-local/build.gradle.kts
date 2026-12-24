plugins {
    id("com.android.library")
}

android {
    namespace = "com.meh.ai.inference.local"
    compileSdk {
        version = release(37)
    }
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        minSdk = 24
        consumerProguardFiles("consumer-rules.pro")
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_static", "-DCMAKE_BUILD_TYPE=RelWithDebInfo")
                val localSource = rootProject.layout.buildDirectory.dir("gguf-inputs/llama.cpp").get().asFile
                if (localSource.resolve("CMakeLists.txt").isFile) {
                    arguments += "-DFETCHCONTENT_SOURCE_DIR_LLAMA_CPP=${localSource.absolutePath}"
                }
            }
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = libs.versions.cmake.get()
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    api(project(":inference-api"))
    implementation(libs.kotlinx.coroutines.core)
}
