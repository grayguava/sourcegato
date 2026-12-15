# Changelog

All notable changes to sourcegato. Versions follow the repo tag consumed
via JitPack; tags are never moved.

## [Unreleased]

## [0.2.0] - 2026-12-15

Adds `:artwork`: album covers from Apple Music, Deezer, and the Cover Art
Archive (through MusicBrainz), artist photos, and playback art, all with
per-result stable source ids. Release notes in `.github/RELEASE_TEMPLATE.md`.

### Added

- `:artwork` module: `CoverService` (scalar-in, consumer-owned source
  order, per-source disk cache, `everySource` picker feed) over Apple,
  Deezer, and Cover Art Archive providers, with the YouTube Music
  "keep your own cover" marker in the order. YouTube sleeves arrive with
  the future youtube platform module behind the same provider slot.
- `api/artwork`: `CoverRequest`/`CoverAnswer`/`CoverProvider`,
  `ArtworkConfig` (ordered, enable/disable-able source list),
  `ArtistArt`/`ArtistArtProvider`, `artworkAt` host sizing with the
  `ROW_ART_PX`/`CARD_ART_PX`/`HEADER_ART_PX`/`NOTIFICATION_ART_PX`/
  `PLAYER_ART_PX` ladder, `ArtistPhotos` pin store, `PlaybackArtwork`.

## [0.1.2] - 2026-12-15

### Changed

- `:net`: `Http` now spaces request starts per polite-rate host
  (musicbrainz.org at least 1100ms apart, itunes.apple.com at least
  3100ms; all other hosts unspaced), so every caller sharing one instance
  is covered by one timer per host. The per-provider timers in
  `:songinfo` are gone; spacing comes from `Http`.

## [0.1.1] - 2026-12-14

Adds `:songinfo` (credits and metadata from Apple Music and MusicBrainz),
and gives every `:lyrics` result a stable `sourceId` alongside its display
name.

### Added

- `:songinfo` module: credits and metadata from Apple Music and
  MusicBrainz behind `SongInfoService`, with per-field stable source ids
  on `SongInfo`. YouTube credits arrive with the future `youtube` module
  behind the same provider interface.

### Changed

- `Lyrics` results now carry a stable `sourceId` alongside the display
  `source` string, stamped by the service with the id it asked. Serialized
  lyrics gain the field; older stored lyrics still decode, with the mapped
  default filling it in.
- `:lyrics` repo builds now compile against SDK 37 by default (an OkHttp
  5.5 Android artifact requirement; counted as Internal in the release
  notes). JitPack publishing still passes compileSdk 36, so the published
  artifact is unchanged.

## [0.1.0] - 2026-12-13

First published release, lyrics only.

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
- `:lyrics` compiles against SDK 37 normally (OkHttp 5.5's Android artifact
  requires it), but JitPack publishes it with `-PsourcegatoCompileSdk=36`:
  its image ships the Android 37.0 preview platform layout, which AGP
  8.10.1 cannot resolve by target name, and the first tagged build failed
  on that. Nothing in the module uses APIs above 36, and `minSdk` stays
  26. The `0.1.0` tag was recreated at the fix commit and built
  successfully on JitPack.
