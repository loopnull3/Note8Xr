// Gradle module that compiles the Java/proto side of the Google Cardboard SDK
// (QR code scanner, device/screen params helpers) straight from the pinned
// upstream checkout in third_party/cardboard. The native side
// (libGfxPluginCardboard.so) is built by the app's CMake project.
import java.io.File

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.protobuf)
}

val cardboardSdk: File = rootProject.file("third_party/cardboard/sdk")
if (!cardboardSdk.isDirectory) {
    throw GradleException(
        "Cardboard SDK sources not found at $cardboardSdk. Run ./scripts/fetch_deps.sh first."
    )
}

/** All `<feature>/android/<name>` directories of the SDK (e.g. qrcode/android/java). */
fun sdkAndroidDirs(name: String): List<File> =
    cardboardSdk.walkTopDown()
        .onEnter { it.name != "unity" && it.name != "build" && !it.name.startsWith(".") }
        .filter { it.isDirectory && it.name == name && it.parentFile?.name == "android" }
        .toList()

android {
    namespace = "com.google.cardboard.sdk"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        consumerProguardFiles("consumer-rules.pro")
    }

    sourceSets.getByName("main") {
        manifest.srcFile("src/main/AndroidManifest.xml")
        java.setSrcDirs(sdkAndroidDirs("java"))
        res.setSrcDirs(sdkAndroidDirs("res"))
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

protobuf {
    protoc { artifact = libs.protobuf.protoc.get().toString() }
    generateProtoTasks {
        all().configureEach {
            builtins {
                create("java") { option("lite") }
            }
        }
    }
}

dependencies {
    api(libs.protobuf.javalite)
    implementation(libs.androidx.appcompat)
    // The QR scanner uses the Play Services barcode detector.
    implementation(libs.play.services.vision)
}
