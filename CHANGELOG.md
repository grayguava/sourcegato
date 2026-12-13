# Changelog

All notable changes to sourcegato. Versions follow the repo tag consumed
via JitPack; tags are never moved.

## [Unreleased]

First successful tag will be `0.1.1`. The `0.1.0` tag produced no
artifact: its JitPack build failed (see the compileSdk entry under
Changed), and JitPack kept serving that cached failure when the tag was
recreated, so the first published release uses a fresh version string.

### Added

- `:api`: lyrics models (`Lyrics`, `LyricLine`, `LyricWord`, `SongPart`,
  `LyricGap`, `LyricsJson`), `LyricsConfig`/`SourceToggle`/`LyricsSources`
  (provider priority is consumer-owned), `LyricsProvider`/`CaptionProvider`
  interfaces, `SourceLogger`, `SourceError`, `TrackNameCleaner`.
- `:net`: `Http` over an injected `OkHttpClient`.
- `:lyrics`: `LyricsService` (instance, config-driven) over nine sources:
  lrc.red, Paxsenix (Apple Music), LRCLIB, LyricsPlus, Better Lyrics,
  SimpMusic, KuGou, NetEase, Unison. Concurrent asking with rank/order
  selection, vetting, cross-source auto-offset, `lyricsUpdates` upgrade
  flow, `everySource` picker feed, per-song `chosenSourceId`.
- `LrcParser`, `Romanizer`, `JapaneseReadings` helpers.
- GPL-3.0 licence, third-party notices, build/publish docs.

### Changed

- One master version for all modules, held in the root `version` file.
  Publications read `project.version`; bump that file and tag the same
  number for any fix in any module.
- `:lyrics` compileSdk lowered from 37 to 36. JitPack's image ships the
  Android 37.0 preview platform layout, which AGP 8.10.1 cannot resolve by
  target name, and the first tagged build failed on it. Nothing in the
  module uses APIs above 36, and `minSdk` stays 26.
