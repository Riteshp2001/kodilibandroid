import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion
import java.util.Properties

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ktlint)
}

val kodiProps =
    Properties().apply {
        file("kodi.properties").inputStream().use { load(it) }
    }

version = kodiProps.getProperty("library.version")

// The engine shim is built for the ABIs Kodi ships (or the -PkodiAbis subset).
val kodiAbis: List<String> =
    (findProperty("kodiAbis")?.toString() ?: kodiProps.getProperty("apk.abis"))
        .split(',')
        .map { it.trim() }
        .filter { it.isNotEmpty() }

val generatedDir: File =
    layout.buildDirectory
        .dir("generated/kodi")
        .get()
        .asFile

android {
    // Kodi's Java glue lives in org.xbmc.kodi (libkodi.so binds to it by name) and uses this R class.
    namespace = "org.xbmc.kodi"
    compileSdk = 36
    ndkVersion = "27.3.13750724"

    defaultConfig {
        minSdk = 24
        consumerProguardFiles("consumer-rules.pro")
        externalNativeBuild {
            cmake {
                abiFilters += kodiAbis
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildFeatures {
        aidl = true
    }

    sourceSets {
        getByName("main") {
            java.srcDir(File(generatedDir, "java"))
            res.srcDir(File(generatedDir, "res"))
            assets.srcDir(File(generatedDir, "assets"))
            jniLibs.srcDir(File(generatedDir, "jniLibs"))
        }
    }

    // The official libraries are already stripped (--strip-unneeded) by Kodi's build.
    packaging {
        jniLibs {
            keepDebugSymbols += "**/*.so"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    lint {
        abortOnError = false
    }
}

kotlin {
    explicitApi()
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        // Readable by apps compiled with Kotlin 2.1 and newer (a compiler reads one newer metadata version).
        languageVersion.set(KotlinVersion.KOTLIN_2_2)
        apiVersion.set(KotlinVersion.KOTLIN_2_2)
    }
}

dependencies {
    api(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.tvprovider)
    implementation(libs.gson)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    testImplementation(libs.kotlinx.coroutines.test)
}

// -PkodiSourceDir=<xbmc checkout>, -PkodiAbis=x86,arm64-v8a and -PkodiApk.<abi>=<path> override
// the pinned inputs (for example to package a Kodi source build).
val prepareKodi =
    tasks.register<Exec>("prepareKodi") {
        description = "Generates Kodi Java glue, resources, native libraries and assets."
        val script = file("scripts/prepare_kodi.py")
        val overrides = project.properties.filterKeys { it.startsWith("kodi") }
        inputs.file(script)
        inputs.file("kodi.properties")
        inputs.dir("headless")
        // Listed in SOURCES.txt for source-built APKs.
        inputs.dir("patches")
        // Compared with Kodi's templates: their native methods must match.
        inputs.files(
            listOf("Main", "XBMCMainView", "XBMCVideoView", "XBMCMediaSession").map {
                "src/main/java/org/xbmc/kodi/$it.java"
            },
        )
        inputs.property("overrides", overrides.map { (k, v) -> "$k=$v" }.sorted().joinToString(";"))
        // A rebuilt local APK at the same path must regenerate the outputs.
        inputs.files(overrides.filterKeys { it.startsWith("kodiApk.") }.values.map { file(it.toString()) })
        outputs.dir(generatedDir)

        val args = mutableListOf("python3", script.absolutePath, "--out", generatedDir.absolutePath)
        overrides["kodiSourceDir"]?.let { args += listOf("--kodi-source", it.toString()) }
        overrides["kodiAbis"]?.let { args += listOf("--abis", it.toString()) }
        overrides.forEach { (k, v) ->
            if (k.startsWith("kodiApk.")) args += listOf("--apk", "${k.removePrefix("kodiApk.")}=$v")
        }
        commandLine(args)
    }

tasks.named("preBuild").configure {
    dependsOn(prepareKodi)
}
