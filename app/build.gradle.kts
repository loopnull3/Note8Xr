import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// CI provides a monotonically increasing run number so new APKs always
// install over older ones; tags (vX.Y.Z) become the versionName.
val ciRunNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
val ciVersionName = when {
    System.getenv("GITHUB_REF_TYPE") == "tag" -> System.getenv("GITHUB_REF_NAME").removePrefix("v")
    else -> "0.0.$ciRunNumber-dev"
}
val gitSha = (System.getenv("GITHUB_SHA") ?: "local").take(7)
val cardboardSdkDir = rootProject.file("third_party/cardboard/sdk")

android {
    namespace = "dev.note8vr"
    compileSdk = libs.versions.compileSdk.get().toInt()
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        applicationId = "dev.note8vr"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = ciRunNumber
        versionName = ciVersionName
        buildConfigField("String", "GIT_SHA", "\"$gitSha\"")

        ndk {
            // Galaxy Z Flip5 (Snapdragon 8 Gen 2) and Note8 (Exynos 8895) both run a 64-bit userspace.
            abiFilters += "arm64-v8a"
        }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DCARDBOARD_SDK_DIR=${cardboardSdkDir.absolutePath}",
                )
                cppFlags += "-std=c++17"
            }
        }
    }

    signingConfigs {
        // A fixed, committed debug key so every CI build can be installed
        // over the previous one (pm install -r) without uninstalling.
        getByName("debug") {
            storeFile = rootProject.file("keystore/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = libs.versions.cmake.get()
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
    }

    androidResources {
        // MediaPipe memory-maps the model straight from the APK.
        noCompress += listOf("task", "tflite")
    }

    packaging {
        jniLibs { useLegacyPackaging = false }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":cardboard"))
    implementation(libs.arcore)
    implementation(libs.mediapipe.tasks.vision)
    implementation(libs.libsu.core)
}
