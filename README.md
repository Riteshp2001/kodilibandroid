# KodiLib for Android

Kodi's playback engine as an Android library. Kodi runs headless in your app and plays inside your
own views, and its whole API is yours: every JSON-RPC method, every notification, every setting.
Build your own player UI on Kodi's decoders, formats, streaming, subtitles, add-ons, library and
PVR, with no Kodi interface in sight.

- **Kotlin API**, usable from Java: typed modules for the player, playlists, settings, input, info
  labels, files and add-ons, plus raw access to all of Kodi's JSON-RPC methods.
- **Kodi 21.3 Omega**, built from source with [engine patches](kodi/patches) that make it work as an
  embedded engine (host-sized GUI, host-owned audio focus, notifications, ...).
- **Video:** OpenGL ES rendering with Kodi's picture settings and tone mapping, or MediaCodec
  straight to a video Surface for HDR10, HDR10+, HLG and Dolby Vision.
- **Android 7.0 (API 24)** and newer; `arm64-v8a`, `armeabi-v7a`, `x86`.

## Install

Download `kodilib-<version>.aar` from [GitHub Releases](https://github.com/Riteshp2001/kodilibandroid/releases)
into your app's `libs/`, then add it and the dependencies a standalone AAR doesn't declare:

```kotlin
android {
    packaging {
        // Kodi loads its binary add-ons from files in the native library directory.
        jniLibs.useLegacyPackaging = true
    }
}

dependencies {
    implementation(files("libs/kodilib-1.0.0.aar"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("androidx.tvprovider:tvprovider:1.1.0")
    implementation("com.google.code.gson:gson:2.11.0")
}
```

Kodi runs in your app's `:kodi` process. Android creates your `Application` there too, so skip your
own initialization in it:

```kotlin
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        if (KodiLib.isEngineProcess()) return
        // your initialization
    }
}
```

## Play

```kotlin
// Once, for example in your Activity:
KodiLib.create(context)

// A view Kodi plays in (it hands its Surfaces to KodiLib); your controls go on top of it.
setContentView(KodiVideoView(this))

KodiLib.player.open(mediaItem("https://example.com/film.mkv") {
    header("Authorization", "Bearer $token")
    startPositionMs = 90_000
    subtitle(subtitleUri)
})

lifecycleScope.launch {
    KodiLib.player.state.collect { state ->
        seekBar.progress = state.currentPositionMs().toInt()
        playButton.isActivated = state.isPlaying
    }
}

KodiLib.player.pause()
KodiLib.player.seekTo(120_000)
KodiLib.player.setTempo(1.5)
KodiLib.player.selectAudioStream(KodiLib.player.currentState.audioStreams[1].index)
```

`open()` takes paths, `file://` and `content://` URIs (from the Storage Access Framework too), and
everything Kodi reads: http(s) with headers, HLS, smb, nfs, ftp, dav, upnp, `plugin://`
URLs of Kodi add-ons, archives, `.strm` files and playlists. [`MediaTarget`](kodi/src/main/kotlin/app/gyrolet/kodilib/player/MediaItem.kt)
also plays directories, library items (movies, episodes, songs, ...), PVR channels and recordings,
playlists and party mode.

Call `KodiLib.destroy()` when you no longer need Kodi; it ends the engine process.

## API

Every call returns a [`KodiCall`](kodi/src/main/kotlin/app/gyrolet/kodilib/KodiCall.kt), already on
its way to Kodi: `await()` it in a coroutine, `then { }` for a callback on the main thread, `get()`
on a worker thread, or ignore it. Calls reach Kodi in the order you make them (library and file
queries run alongside, so a slow network listing doesn't hold up playback control). Failures are
[`KodiException`](kodi/src/main/kotlin/app/gyrolet/kodilib/KodiException.kt)s:
`KodiRpcException` when Kodi refused a request, `KodiEngineException` when the engine isn't
running.

| `KodiLib.` | What it covers |
|---|---|
| `create()`, `destroy()`, `state`, `awaitReady()` | The engine and its process; [`KodiConfig`](kodi/src/main/kotlin/app/gyrolet/kodilib/KodiConfig.kt) sets Kodi settings and advancedsettings.xml at start. |
| `attachSurface()`, `attachVideoSurface()`, `videoRect` | Kodi's GUI and video layers, if you don't use `KodiVideoView`. |
| `player` | Open, play, pause, stop, seek (time, percentage, steps, chapters), speed and tempo, audio, video and subtitle streams, external subtitles, audio and subtitle delay, view modes, Kodi's per-video settings (picture, deinterlacing, scaling, tone mapping, volume amplification), media info (decoders, HDR type, frame rate), and `state`: a `StateFlow<PlayerState>` with status, position, streams, chapters, tempo, errors. |
| `playlist` | Kodi's audio, video and picture playlists. |
| `application` | Volume, mute, Kodi and API versions. |
| `settings` | Every Kodi setting: read, change, reset, list with their options ([`KodiSettingIds`](kodi/src/main/kotlin/app/gyrolet/kodilib/settings/KodiSettingIds.kt) has the playback ones). |
| `input` | Kodi's actions ([`KodiActions`](kodi/src/main/kotlin/app/gyrolet/kodilib/input/KodiInput.kt)) and text input. |
| `info` | Kodi's info labels and boolean conditions (`VideoPlayer.HdrType`, `Player.Process(videofps)`, `System.CpuUsage`, ...). |
| `files` | Directory listings of local folders and everything Kodi reads, with Kodi's media filters. |
| `addons` | Installed add-ons: list, enable, run. |
| `call(method, params)`, `request(json)` | Any of Kodi's [JSON-RPC methods](https://kodi.wiki/view/JSON-RPC_API/v13): `VideoLibrary.*`, `AudioLibrary.*`, `PVR.*`, `Favourites.*`, `Textures.*`, ... |
| `notifications`, `addNotificationListener()` | Kodi's notifications: `Player.OnPlay`, `Player.OnAVStart`, `Player.OnStop`, `Player.OnError`, `Application.OnVolumeChanged`, library updates, ... |
| `logs`, `setLogLevel()` | Kodi's log, as it is written. |

From Java, the same API: `KodiLib.getPlayer().open(item).then(callback)`, `KodiLib.call("JSONRPC.Ping").get()`.
See [`JavaApiExample`](sample/src/main/java/app/gyrolet/kodilib/sample/JavaApiExample.java).

### Video output and HDR

- **Direct** (`KodiVideoView.directVideo`, the default): MediaCodec decodes to the video layer, a
  SurfaceView below a translucent GUI layer with subtitles. HDR10, HDR10+, HLG and Dolby Vision
  reach an HDR display unchanged, at the lowest power use.
  `KodiSettingIds.VIDEO_CONVERT_DOLBY_VISION` and `VIDEO_ALLOWED_HDR_FORMATS` apply.
- **GL:** Kodi draws the video in its GL layer, from FFmpeg or MediaCodec frames, so Kodi's picture
  settings, deinterlacing and scaling methods apply, and HDR is tone mapped to SDR
  (`setVideoSettings { toneMapMethod = ... }`).
- Kodi 21 renders with OpenGL ES on Android; it has no Vulkan renderer.

## Sample app

[`sample/`](sample) is a small player on KodiLib: open files (Storage Access Framework) or URLs,
seek, tempo, audio and subtitle selection, external subtitles, view modes and media info. Release
builds of it are on the releases page (`kodilib-sample-<version>-<abi>.apk`). It also runs a
self-test of the API on a file and logs a line per step (tag `KodiLibSelfTest`):

```sh
adb shell am start -n app.gyrolet.kodilib.sample/.MainActivity --es selftest /sdcard/Movies/film.mkv
```

## Build from source

Install JDK 17, Python 3, Git, and the Android SDK with platform 36, NDK `27.3.13750724` and CMake
`3.22.1`, then:

```sh
./gradlew :kodi:assembleRelease :sample:assembleRelease
```

This packages the official Kodi APKs pinned in [`kodi.properties`](kodi/kodi.properties), which
lack the engine patches, so it is only good for working on the Kotlin side. Released AARs package
Kodi built from source with the patches; see the [engine guide](kodi/README.md#build), which also
covers how the engine works and what each patch changes.

## License

See the [wrapper's license](LICENSE). The AAR includes Kodi (GPL-2.0-or-later) and third-party
components under their own licenses. See `assets/kodi/LICENSE.md` and `assets/kodi/SOURCES.txt` in
the AAR, the [upstream Kodi source](https://github.com/xbmc/xbmc), and the
[engine patches](kodi/patches). Review them before you distribute an app that contains Kodi.

Kodi is a registered trademark of the XBMC Foundation. KodiLib is not an official Kodi project and
is not endorsed by the XBMC Foundation.
