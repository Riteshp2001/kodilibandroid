# KodiLib engine guide

How the engine works, what it changes in Kodi, and how to build a distributable AAR. For setup and
the API, see the [project README](../README.md).

## How it works

Kodi has no embeddable player API: `libkodi.so` is the whole application, a `NativeActivity` that
keeps global state and calls `exit(0)` when it quits. KodiLib runs it headless:

- **Own process.** `KodiEngineService` runs in the app's `:kodi` process. `KodiLib` (in the app's
  process) binds to it over AIDL: `IKodiEngine` carries JSON-RPC requests, Surfaces and file
  descriptors, and `IKodiEngineListener` brings back the engine state, Kodi's notifications, its log
  and the video rectangle. `KodiLib.destroy()` ends that process, because Kodi cannot start twice in
  one process; the next `create()` starts a new one and reattaches any still-valid Surfaces. When the
  engine process dies, `KodiLib.state` becomes `Failed` and Android starts the bound service again.
- **No Activity.** `libkodiengine.so` (`src/main/cpp/kodi_engine.c`) builds the `ANativeActivity`
  that Kodi's `android_main()` expects, with the headless `org.xbmc.kodi.Main` as its activity.
  `Main`, `XBMCMainView`, `XBMCVideoView` and `XBMCMediaSession` replace Kodi's classes and keep
  their native methods, which `libkodi.so` registers by name.
- **No GUI.** Kodi starts with `skin.kodilib.headless` (`headless/`), a skin that draws nothing but
  video and subtitles. `EngineSettings` writes what a headless engine needs on every start: that
  skin, no screensaver, pause dimmer, interface sounds, refresh-rate switching or network services,
  and the advancedsettings.xml of `KodiConfig` merged with the engine's (tempo up to 2.1, no splash
  screen). Neither an older `guisettings.xml` nor a runtime change can bring Kodi's GUI back.
- **Host Surfaces.** Kodi renders into Surfaces of the app, passed over Binder: the GUI layer and,
  optionally, the video layer for MediaCodec. Until the app attaches one, Kodi renders off-screen.
  Kodi positions the video inside the GUI layer and the engine reports that rectangle
  (`KodiLib.videoRect`), where `KodiVideoView` places the video layer.
- **JSON-RPC.** Requests run in-process through Kodi's JNI transport (`EngineBridge.jsonRpc`), on
  Binder threads, with all permissions. Large requests and replies use read-only file descriptors
  rather than occupying the Binder transaction buffer. Kodi's announcements reach the app as
  JSON-RPC notifications (patch 0008). `FdStreamServer` serves file descriptors of the app
  (`content://` URIs without a file path) to Kodi over loopback HTTP with range requests.
- **Assets.** `AssetInstaller` extracts `assets/kodi/kodi-assets.zip` (about 60 MB: Kodi's
  add-ons, Python and the headless skin) into `<cacheDir>/apk/assets`, Kodi's home directory, on
  the first start and whenever the archive's checksum changes. Kodi's data (settings, databases,
  installed add-ons) lives in `<filesDir>/kodilib/.kodi`. Kodi's optional
  `service.xbmc.versioncheck` add-on is left out: it would start Python and go online.

### The client

- **Ordered calls.** Every API call returns a `KodiCall`, started at once in the caller's thread:
  a request takes its place in the ordered lane before the call returns, so requests reach Kodi in
  call order whether or not anyone waits for them. Library and file queries (`Files.*`,
  `VideoLibrary.*`, `AudioLibrary.*`, `PVR.*`, `Addons.*`, `Textures.*`, `Favourites.*`,
  `Profiles.*`) run concurrently instead, so a slow network listing doesn't hold up playback
  control.
- **Numbers.** Kodi tells a number from an integer by its JSON form and rejects `2` where it takes a
  number (`Player.SetTempo`, number settings). KodiLib writes doubles with their fraction (`2.0`).
- **Player state.** `KodiPlayer.state` follows Kodi's player notifications at once and refreshes
  the details with batched requests. While someone observes it and something plays, it polls the
  position (twice a second, every 2 s while paused); `PlayerState.currentPositionMs()` extrapolates
  in between. Kodi starts playback at once: a `startPaused` item is paused as soon as Kodi can pause
  it. A rejected `open()` leaves current playback alone. A directly opened `content://` descriptor
  stays available through repeats, until a successful replacement, an explicit stop, or engine shutdown.

## Changes to Kodi

### Native code (`patches/`)

Applied by `scripts/build-kodi-source.sh`. They only change Kodi's behaviour when the engine sets
`KODI_ENGINE_MODE`, except 0004 and 0009, whose JSON-RPC additions are also available in Kodi
itself, and 0007, which fixes bugs of Kodi itself.

| Patch | Change |
|---|---|
| `0001-engine-gui-follows-surface-size` | The GUI resolution follows the size of the app's Surface (rotation, split screen, picture in picture). Adds `kodi_engine_capabilities()`, which the engine checks. |
| `0002-engine-host-owns-audio-focus` | Kodi doesn't request or abandon the audio focus; the app owns it and pauses the engine. |
| `0003-engine-display-capabilities` | Kodi's window is never attached, so it falls back to the default display for HDR capabilities, display modes and the refresh rate. Display mode and refresh-rate changes are left to the app's window. |
| `0004-engine-jsonrpc-player-extensions` | `Player.GetVideoSettings`, `Player.SetVideoSettings` (picture, view mode, deinterlacing, scaling, tone mapping, volume amplification) and `Player.GetChapters`. `Player.Open` checks that a local file exists without Kodi's directory cache. |
| `0005-engine-paused-video-redraw` | A paused video drawn in the GUI layer is redrawn twice a second, and at full rate for half a second after a seek or frame step, instead of on every frame. |
| `0006-engine-system-reference-clock` | Kodi's reference clock follows the system clock instead of counting display vblanks. Kodi reads the refresh rate once, but the app's window changes it (frame-rate hints, adaptive refresh), so the vblank clock drifted and audio kept resyncing (silence, skips, mutes). |
| `0007-audio-tempo-sync` | Audio at other tempos: a tempo filter drained before it got input no longer stalls the audio for good; the filter's timestamps no longer jump by about 89 s (a negative sample count divided by an unsigned sample rate), so the sync controller doesn't race the audio after every adjustment; the filter may run up to 30% above `maxtempo` (limit 2.0 before), so audio catches up at 2x; a new speed is followed at once instead of up to 3 s later; returning to normal speed after a tempo no longer seeks. |
| `0008-engine-notifications` | Every announcement of Kodi (player, playlist, application, library, ...) goes to the app as the JSON-RPC notification a TCP or WebSocket client would get, through `org.xbmc.kodi.EngineBridge.onNotification(byte[])`. A playback error is the notification `Player.OnError` instead of an error dialog. |
| `0009-jsonrpc-subtitle-delay` | `Player.GetSubtitleDelay` and `Player.SetSubtitleDelay`, like the audio delay methods: an offset in seconds within advancedsettings.xml's subtitle delay range, or a 0.1 s step. |
| `0010-engine-host-file-access` | `Files.GetDirectory`, `Files.GetFileDetails` and `Files.SetFileDetails` accept every path Kodi can read for requests of the engine's app (Kodi's in-process JNI transport), not only paths in Kodi's media sources. Requests over Kodi's TCP, HTTP and WebSocket servers are restricted as before. |

### Java glue

`scripts/prepare_kodi.py` generates Kodi's Java glue from `tools/android/packaging/xbmc/src/*.java.in`
with Kodi's package name, which the native code expects, and applies `JAVA_PATCHES`. It fails if any
of them no longer applies:

- Provider authorities come from the host package (`KodiHost.authorityRoot()`).
- The optional `/sdcard/xbmc_env.properties` override is read from
  `/sdcard/<host package>.xbmc_env.properties`, so it isn't shared with an installed Kodi.
- The remaining patches adapt Kodi's activity glue (`Splash`, autostart, global search), which the
  engine doesn't start; they keep those classes consistent with the embedded package.

## What the AAR contains

| Part | Source |
|---|---|
| `app.gyrolet.kodilib.*` | The Kotlin API (`KodiLib`, the modules, `KodiVideoView`) and the engine (`internal`: the service, the client, the runtime). |
| `org.xbmc.kodi.*` | Kodi's generated Java glue and the headless replacements, which `libkodi.so` binds to by name. |
| `jni/<abi>/*.so` | `libkodi.so`, binary add-ons and Python modules from a Kodi APK (`arm64-v8a`, `armeabi-v7a`, `x86`; Kodi ships no `x86_64`), and the engine shim `libkodiengine.so`. Kodi's own `libc++_shared.so` is packaged as `libc++_kodi.so` (its SONAME and the `DT_NEEDED` entries of Kodi's libraries are renamed): Kodi's code carries the older NDK's unwinder, and with a newer `libc++_shared.so` any C++ exception in Kodi crashed the engine. Nothing in the AAR uses the app's `libc++_shared.so`. |
| `res/` | Kodi's Android resources, renamed with a `kodi_` prefix so they don't clash with the app's. |
| `assets/kodi/` | `kodi-assets.zip` (the APK's `assets/` tree plus the headless skin), `LICENSE.md` and `SOURCES.txt` (Kodi version, APK checksums, patches). |
| `AndroidManifest.xml` | `KodiEngineService` in `android:process=":kodi"`, not exported; the INTERNET, ACCESS_NETWORK_STATE and MODIFY_AUDIO_SETTINGS permissions. |

## Build

```sh
./gradlew :kodi:assembleRelease   # kodi/build/outputs/aar/kodi-release.aar
./gradlew ktlintCheck :kodi:testDebugUnitTest
```

Requires JDK 17, Python 3, Git, Android SDK platform 36, CMake `3.22.1`, and NDK `27.3.13750724`.
[`kodi.properties`](kodi.properties) pins the Kodi tag and the official APK checksums, and holds
`library.version`. The `prepareKodi` task downloads and verifies those APKs, sparse-clones Kodi's
packaging sources at the tag, and generates `kodi/build/generated/kodi/`. Downloads are cached in
`~/.cache/kodilibandroid` (`KODILIBANDROID_CACHE` overrides it).

Official APKs lack the patches above, so they are suitable for working on the Kotlin side only:
Kodi keeps its first GUI resolution, takes the audio focus, sees no HDR display, resyncs its audio
when the display's refresh rate changes, sends no notifications, and lacks the JSON-RPC additions.
Published AARs package Kodi built from source. On Linux, follow the prerequisites in
[Kodi's Android build guide](https://github.com/xbmc/xbmc/blob/21.3-Omega/docs/README.Android.md),
then build and package the ABIs you need, for example:

```sh
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 ANDROID_HOME=$HOME/Android/Sdk \
  kodi/scripts/build-kodi-source.sh arm64-v8a ~/kodi-android-build
./gradlew :kodi:assembleRelease :sample:assembleRelease -PkodiAbis=arm64-v8a \
  -PkodiApk.arm64-v8a=$HOME/kodi-android-build/arm64-v8a/xbmc/kodiapp-arm64-v8a-release.apk
```

`build-kodi-source.sh` follows Kodi's `docs/README.Android.md` for the pinned tag: NDK r21e, release
depends, the `peripheral.joystick` add-on, Kodi with `patches/*.patch`, then `make apk`. Each ABI
gets its own checkout under the work directory. Completed steps are skipped when the script runs
again, so it resumes after a failure. The depends tarballs come from several Kodi mirrors in
parallel (`prefetch_kodi_tarballs.py`). One ABI takes about an hour on 6 cores and about 10 GB of
disk.

Optional Gradle properties:

- `-PkodiAbis=x86,arm64-v8a`: package a subset of ABIs (the sample builds one APK per ABI).
- `-PkodiApk.<abi>=/path/to/kodi.apk`: package a Kodi APK built from source for that ABI.
- `-PkodiSourceDir=/path/to/xbmc`: generate the Java glue from an existing Kodi checkout.

### CI and releases

[GitHub Actions](../.github/workflows/kodi.yml) lints, unit-tests and builds the AAR and the sample
with official APKs on pull requests and pushes to `main`, and checks that every ABI packages
`libc++_kodi.so` and no `libc++_shared.so`. Tag builds and manual runs compile patched Kodi APKs for
all three ABIs (cached by Kodi's tag, the patches and the build scripts) and verify the patch
markers in each `libkodi.so`.

To publish a release, bump `library.version` in [`kodi.properties`](kodi.properties), add it to the
[changelog](../CHANGELOG.md), then push the tag `v<library.version>` or run the workflow manually
with `publish` enabled. The release has `kodilib-<version>.aar`, the sample app for each ABI,
`SHA256SUMS` and `SOURCES.txt`. Use a new version for each publication; existing release files are
not replaced.

## Using it in an app

1. Depend on the AAR and on `kotlinx-coroutines-android`, `androidx.tvprovider:tvprovider` and
   `com.google.code.gson:gson`; AARs from releases have no dependency metadata.
2. Keep native libraries extracted (`packaging.jniLibs.useLegacyPackaging = true`). Kodi loads
   add-on libraries from the native library directory.
3. Skip the app's own initialization in the `:kodi` process (`KodiLib.isEngineProcess()`).
4. Request the audio focus when playback starts and pause Kodi when you lose it (Kodi leaves the
   focus to the app, patch 0002); see the sample's `AudioFocus`.
5. The engine process has the app's permissions: to play files by path, the app needs storage
   access. `content://` URIs need none beyond the URI grant.

## License

Kodi is licensed GPL-2.0-or-later, with some files under other licenses; see `assets/kodi/LICENSE.md`
in the AAR and <https://github.com/xbmc/xbmc/tree/21.3-Omega/LICENSES>. Its source is at
<https://github.com/xbmc/xbmc>; the changes are in `patches/` and `scripts/prepare_kodi.py`. Kodi® is a
registered trademark of the XBMC Foundation, which does not endorse this package. Review both before
you distribute an app that contains it.
