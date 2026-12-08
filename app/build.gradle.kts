import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Optional ScreenScraper developer ID for this build, from local.properties (never committed):
//   screenscraper.devid=...   screenscraper.devpassword=...
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun localProp(key: String) = (localProps.getProperty(key) ?: "").replace("\\", "\\\\").replace("\"", "\\\"")

android {
    namespace = "com.intvds"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.intvds"
        minSdk = 33          // AYN Thor runs Android 13
        targetSdk = 35
        versionCode = 1
        versionName = "0.2-m2"
        ndk { abiFilters += listOf("arm64-v8a") }
        externalNativeBuild { cmake { arguments += listOf("-DANDROID_STL=none") } }
        buildConfigField("String", "SS_DEVID", "\"${localProp("screenscraper.devid")}\"")
        buildConfigField("String", "SS_DEVPASSWORD", "\"${localProp("screenscraper.devpassword")}\"")
    }

    buildFeatures { buildConfig = true }

    // Release signing key, from ~/.gradle/gradle.properties (never in the repo):
    //   intvds.release.storeFile=...  intvds.release.storePassword=...
    //   intvds.release.keyAlias=...   intvds.release.keyPassword=...
    // Without those, release builds fall back to the debug key.
    val releaseStoreFile = providers.gradleProperty("intvds.release.storeFile").orNull
    if (releaseStoreFile != null) {
        signingConfigs.create("release") {
            storeFile = file(releaseStoreFile)
            storePassword = providers.gradleProperty("intvds.release.storePassword").get()
            keyAlias = providers.gradleProperty("intvds.release.keyAlias").get()
            keyPassword = providers.gradleProperty("intvds.release.keyPassword").get()
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    // Licence texts and third-party notices, shown on the About page.
    sourceSets["main"].assets.srcDir(rootProject.file("licenses"))
    // The header font, with its licence and readme (which must travel with it).
    sourceSets["main"].assets.srcDir(rootProject.file("fonts"))

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // Hinge position and fold posture on foldables (single-screen split, see SplitLayout).
    implementation("androidx.window:window:1.5.1")
    implementation("androidx.window:window-java:1.5.1")
    implementation("androidx.core:core:1.15.0")   // Consumer, for the window-java listener
}
