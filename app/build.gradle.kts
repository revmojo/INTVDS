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

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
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
