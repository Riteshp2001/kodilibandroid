# Changelog

## 1.0.0

KodiLib is now a Kotlin library with Kodi's own API, instead of an mpv emulation.

### Added

- `app.gyrolet.kodilib.KodiLib`: the engine (`create`, `destroy`, `state`, `awaitReady`), Surfaces,
  Kodi's notifications and log, and raw JSON-RPC (`call`, `request`) for every method of Kodi's API.
- Typed modules: `player`, `playlist`, `application`, `settings`, `input`, `info`, `files` and
  `addons`, with models for streams, chapters, media info (decoders, HDR type), video settings,
  view modes, settings, files and add-ons.
- `KodiPlayer.state`: a `StateFlow<PlayerState>` (status, position, streams, chapters, tempo,
  delays, errors) kept current from Kodi's notifications.
- `KodiCall`: one result type for Kotlin (`await`) and Java (`then`, `get`); calls reach Kodi in
  call order, library and file queries run concurrently.
- `MediaItem` and `MediaTarget`: files and URLs with HTTP headers, start position or percentage,
  resume point, start paused, external subtitles; directories, library items, PVR items, playlists
  and party mode.
- `KodiConfig`: Kodi settings and advancedsettings.xml at start, debug logging.
- `ui.KodiVideoView`: Kodi's GUI and video layers in one view, placed where Kodi puts the picture.
- Engine patches: `0008` Kodi's notifications reach the app (and playback errors become
  `Player.OnError`), `0009` `Player.Get/SetSubtitleDelay`, `0010` `Files.*` access every path for
  the app.
- The sample app (`sample/`), with an on-device self-test of the API.

### Changed

- The package is `app.gyrolet.kodilib` (Kodi's Java glue stays in `org.xbmc.kodi`); the build uses
  the Gradle Kotlin DSL and a version catalog; releases are tagged `v<version>` and named
  `kodilib-<version>.aar`.
- The headless skin is `skin.kodilib.headless`; `MPVLIB_KODI_CACHE` is no longer read
  (`KODILIBANDROID_CACHE` is).

### Removed

- The mpv-style API (`org.xbmc.kodi.engine.KodiLib`: `command`, `setProperty*`, `getProperty*`,
  observers). Its features are Kodi's own API now:

  | mpv style | KodiLib 1.0 |
  |---|---|
  | `command("loadfile", url)` | `player.open(url)` |
  | `setPropertyBoolean("pause", true)` | `player.pause()` |
  | `command("seek", "10", "relative")` | `player.seekBy(10)` |
  | `setPropertyDouble("speed", 1.5)` | `player.setTempo(1.5)` |
  | `setPropertyInt("aid", n)` | `player.selectAudioStream(index)` |
  | `setPropertyDouble("sub-delay", s)` | `player.setSubtitleDelay(s)` |
  | `observeProperty("time-pos", ...)` | `player.state` |
  | `setOptionString("kodi-setting/<id>", v)` | `KodiConfig.Builder.setting(id, v)`, `settings.set(id, v)` |
  | `jsonRpc(request)` | `request(json)`, `call(method, params)` |

## 21.3.0-engine.4 and earlier

Prereleases of the mpv-style engine, tagged `kodi-v*`.
