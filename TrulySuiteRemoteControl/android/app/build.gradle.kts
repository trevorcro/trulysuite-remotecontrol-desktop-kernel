plugins {
    id("com.android.application")
    // The Flutter Gradle Plugin must be applied after the Android and Kotlin Gradle plugins.
    id("dev.flutter.flutter-gradle-plugin")
}

// Truly Suite Remote Control (the user asked, 2026-10-26: "remote control -
// create a separate app just for remote control"): the one Truly app with an
// Accessibility service (truly_remote_control's RemoteControlService), so
// Google Play's Accessibility API policy weighs it alone and never Truly One.
// Truly One keeps the call and the screen share, and relays the allowed
// person's taps here (truly_remote_control_link -> RemoteControlBridge).
// No other permission: no SMS, phone, contacts, camera, location or network.
android {
    namespace = "com.trulysuite.remotecontrol"
    compileSdk = 37
    ndkVersion = flutter.ndkVersion

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        applicationId = "com.trulysuite.remotecontrol"
        // Only the ABIs asked for (--target-platform), as All In One.
        val abiOf = mapOf(
            "android-arm" to "armeabi-v7a",
            "android-arm64" to "arm64-v8a",
            "android-x64" to "x86_64",
        )
        val askedAbis = (project.findProperty("target-platform") as String?)
            ?.split(",")?.mapNotNull { abiOf[it.trim()] }.orEmpty()
        if (askedAbis.isNotEmpty()) {
            ndk {
                abiFilters.clear()
                abiFilters += askedAbis
            }
        }
        // Android 7 and up, as All In One (and AccessibilityService
        // .disableSelf, this app's Turn off, is Android 7's).
        minSdk = maxOf(flutter.minSdkVersion, 24)
        targetSdk = flutter.targetSdkVersion
        versionCode = flutter.versionCode
        versionName = flutter.versionName
    }

    // The Truly release key, as Truly One's and every other Truly app's
    // (2026-12-13: this app was still on the debug key, so its Play bundle
    // was refused, and Truly One, on the release key, could not drive it).
    // One keystore outside the repo, named by the user's environment
    // (TRULY_KEYSTORE_PATH, TRULY_KEYSTORE_PASSWORD, TRULY_KEY_ALIAS,
    // TRULY_KEY_PASSWORD, which defaults to the store's). The same key is
    // what lets Truly One drive this app: the bridge takes orders only from
    // an app signed with this app's key (RemoteControlBridge.kt).
    val releaseStore = System.getenv("TRULY_KEYSTORE_PATH")
        ?.takeIf { it.isNotBlank() && file(it).exists() }
    signingConfigs {
        if (releaseStore != null) {
            create("release") {
                storeFile = file(releaseStore)
                storePassword = System.getenv("TRULY_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("TRULY_KEY_ALIAS") ?: "truly"
                keyPassword = System.getenv("TRULY_KEY_PASSWORD")
                    ?: System.getenv("TRULY_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = if (releaseStore != null) {
                signingConfigs.getByName("release")
            } else {
                // A release build never goes out on the debug key: it stops.
                // Debug builds and flutter run still go.
                gradle.taskGraph.whenReady {
                    if (allTasks.any { it.name.contains("Release") }) {
                        throw GradleException("TRULY_KEYSTORE_PATH is not set (or its file is missing): no release build on the debug key.")
                    }
                }
                signingConfigs.getByName("debug")
            }
            // No R8 shrinking, as the other standalone apps (it broke
            // shared_preferences_android in the Home Screen, 2026-10-20).
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

flutter {
    source = "../.."
}
