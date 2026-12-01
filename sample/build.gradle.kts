import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.ktlint)
}

// One APK per ABI the library is built for (kodi/kodi.properties, or -PkodiAbis).
val kodiAbis: List<String> =
    (
        findProperty("kodiAbis")?.toString()
            ?: Properties()
                .apply { rootProject.file("kodi/kodi.properties").inputStream().use { load(it) } }
                .getProperty("apk.abis")
    ).split(',')
        .map { it.trim() }
        .filter { it.isNotEmpty() }

android {
    namespace = "app.gyrolet.kodilib.sample"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.gyrolet.kodilib.sample"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = project(":kodi").version.toString()
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Installable straight from CI artifacts.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include(*kodiAbis.toTypedArray())
            isUniversalApk = false
        }
    }

    packaging {
        jniLibs {
            // Kodi loads its binary add-ons from files in the native library directory.
            useLegacyPackaging = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":kodi"))
}
