# KodiLibAndroid

Embed Kodi's playback engine in an Android app without shipping Kodi's interface. The engine runs
in the host app's `:kodi` process and renders video and subtitles into Android surfaces supplied by
the app. `KodiLib` exposes a subset of mpv-style commands, properties, and events without depending on
libmpv.

- **Android:** 7.0 (API 24) and newer
- **Native ABIs:** `arm64-v8a`, `armeabi-v7a`, `x86` (no `x86_64`)
- **Playback:** OpenGL ES rendering, with optional direct MediaCodec output for HDR

## Install

Download an AAR from [GitHub Releases](https://github.com/Riteshp2001/kodilibandroid/releases)
and save it as `app/libs/kodilibandroid.aar` in your app. Older prereleases retain their original
`mpvlib-kodi-*.aar` filenames and checksums.

Add it to the app module's `build.gradle.kts` along with the dependencies not carried by a standalone
AAR:

```kotlin
dependencies {
    implementation(files("libs/kodilibandroid.aar"))
    implementation("androidx.tvprovider:tvprovider:1.1.0-alpha01")
    implementation("com.google.code.gson:gson:2.10.1")
}

android {
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}
```

The host app must provide a compatible `libc++_shared.so` for every ABI it ships with Kodi. It must
also skip its normal app initialization in the `:kodi` process.

## Play media

Once the host's `SurfaceView` has a valid surface, for example in `SurfaceHolder.Callback.surfaceCreated`:

```kotlin
import org.xbmc.kodi.engine.KodiLib

KodiLib.create(context)
KodiLib.attachSurface(holder.surface)
KodiLib.command("loadfile", mediaUrl)
```

Detach the surface when it is destroyed. When finished with playback, call `KodiLib.destroy()` off
the main thread.

## Build from source

For a quick local build, install JDK 17, Python 3, Git, and the Android SDK with platform 36, NDK
`27.3.13750724`, and CMake `3.22.1`. Then run:

```sh
./gradlew :kodi:assembleRelease
```

The build produces `kodi/build/outputs/aar/kodi-release.aar`. By default this packages verified
official Kodi APKs **without** the engine patches. For release builds, see the
[patched native build instructions](kodi/README.md#build). The [engine guide](kodi/README.md)
also covers the API, architecture, surface setup, and HDR behavior.

## License

See the [wrapper's license](LICENSE). The AAR includes Kodi (GPL-2.0-or-later) and third-party
components under their own licenses. See `assets/kodi/LICENSE.md` and `assets/kodi/SOURCES.txt` in
the AAR, the [upstream Kodi source](https://github.com/xbmc/xbmc), and the
[engine patches](kodi/patches).

Kodi is a registered trademark of the XBMC Foundation. KodiLibAndroid is not an official Kodi project
and is not endorsed by the XBMC Foundation.
