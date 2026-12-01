# Changelog

## 1.0.0

First release: Kodi 21.3 Omega's playback engine as an Android library with a Kotlin API.

- `KodiLib`: the engine in the app's `:kodi` process (`create`, `destroy`, `state`, `awaitReady`),
  the GUI and video Surfaces, Kodi's notifications and log, and raw JSON-RPC (`call`, `request`)
  for every method of Kodi's API.
- Typed modules: `player`, `playlist`, `application`, `settings`, `input`, `info`, `files` and
  `addons`, with models for streams, chapters, media info (decoders, HDR type), video settings,
  view modes, settings, files and add-ons.
- `KodiPlayer.state`: a `StateFlow<PlayerState>` (status, position, streams, chapters, tempo,
  delays, errors) kept current from Kodi's notifications.
- `KodiCall`: one result type for Kotlin (`await`) and Java (`then`, `get`); calls reach Kodi in
  call order, library and file queries run concurrently.
- `MediaItem` and `MediaTarget`: files and URLs with HTTP headers, `content://` URIs, start
  position or percentage, resume point, start paused, external subtitles; directories, library
  items, PVR items, playlists and party mode.
- `KodiConfig`: Kodi settings and advancedsettings.xml at start, debug logging.
- `ui.KodiVideoView`: Kodi's GUI and video layers in one view, placed where Kodi puts the picture;
  direct MediaCodec output for HDR10, HDR10+, HLG and Dolby Vision.
- Engine patches 0001-0010 for Kodi 21.3 (see `kodi/README.md`).
- The sample app (`sample/`), with an on-device self-test of the API.
