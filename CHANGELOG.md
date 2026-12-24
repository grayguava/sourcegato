# Changelog

All notable changes to sourcegato. Versions follow the repo tag consumed
via JitPack; tags are never moved.

## [Unreleased]

## [0.16.0] - 2026-12-24

### Added

- `:artwork`: Apple animated covers now resolve through a scored
  amp-api catalogue search (no duration or album needed, compilations
  rejected), `AnimatedCovers` re-verifies every provider answer
  against the request before accepting it, and the on-disk cache keeps
  transport + poster. `TrackNameCleaner` also strips pipe suffixes.
- `:api`: `AnimatedCover.posterUrl` (already present) is now populated
  by the Apple provider from the clip's preview frame.
- `:api`/`:artwork`: `ArtistArt.wideVideoUrl` (the 16:9 header clip,
  alongside the square `videoUrl`), its preview-frame colour preferred
  for `background`, and an optional `evidenceTitles` guard on
  `ArtistArtProvider.art` (must share a title with Apple's Top Songs
  shelf when supplied).

### Changed (breaking, 0.x)

- `:artwork`: `AnimatedCovers` no longer takes an `appleCover`
  constructor argument; the shared strict-match instance is no longer
  needed there. `CoverService` still accepts it for stills.

## [0.15.1] - 2026-12-24

### Added

- `:artwork`: `AnimatedCovers` now caches per source (hits to an optional
  `cacheFile`, misses in memory), `AnimatedCover.posterUrl` from the
  clip's preview frame, and shared `AppleCover`/`AppleWebToken`
  injection across `CoverService` and `AnimatedCovers` so the strict
  iTunes match runs once per song.

## [0.15.0] - 2026-12-24

### Added

- `:artwork`: animated covers. New `AnimatedCover`/
  `AnimatedCoverProvider` surface in `:api/artwork` and an
  `AnimatedCovers` service with consumer-owned order: Apple motion
  artwork (`editorialVideo`), TIDAL video covers, and community
  manifests declared in code (multiple URLs supported). Spotify
  Canvas is not bundled; it needs the listener's own sign-in.

## [0.14.3] - 2026-12-24

### Fixed

- `:youtube`: stream engine labels now name the engine that served the
  track (`Innertube walk`, `InnerTubeX`, `NewPipe`, plus the
  authenticated upgrade candidate) instead of calling the walk and
  InnerTubeX alike "YouTube Music". The NewPipe fallback also reports
  `NewPipe` through the engine callback instead of overwriting it
  afterwards.

### Removed

- `:links`: Tidal playlist import (`TidalPlaylists`) removed. Its
  embed only renders the first 50 tracks and the rest sit behind
  TIDAL's token-gated API; completing them would mean borrowing the
  web player's token, which this project does not do.

## [0.14.1] - 2026-12-23

### Added

- `:net`: `Http.bytes(url, headers, limit)`, a binary twin of `text()`
  sharing spacing, retry and coalescing. `text()` now decodes from it.
- `:links`/`:api`: `ImportedPlaylist.totalTracks` holds the source's
  stated track count (Spotify Pathfinder `totalCount`, Apple header
  line, TIDAL JSON-LD `numTracks`), so an import that only got an
  embedded prefix says so instead of looking complete. Apple playlist
  covers are now requested at 1200px.

> [!NOTE]
> TIDAL imports stop at 50 tracks. `totalTracks` is filled from the main
> page when available. Apple embeds complete lists. TIDAL's remaining
> tracks sit behind its token-gated API. To complete them a developer
> could mint a token the way the web player does (client-credentials
> grant, or harvesting it PoToken-style from a WebView) or supply their
> own TIDAL developer credential. We left both out: borrowing TIDAL's
> first-party token impersonates their client, and the maintainers are
> not willing to carry that takedown risk alone.

## [0.14.0] - 2026-12-23

### Added

- `:links`: public Spotify playlist import (`Spotify.playlist`), reading
  title, cover and track metadata anonymously via the embed page and
  Pathfinder paging. New `ImportedPlaylist`/`ImportedTrack` models in
  `:api/links`.
- `:links`: Apple Music playlist import (`ApplePlaylists.playlist`):
  title, cover and track metadata from the playlist page's embedded
  server data, same models.
- `:links`: Tidal playlist import (`TidalPlaylists.playlist`): title,
  cover and track metadata from the embed player page, same models.

## [0.13.0] - 2026-12-21

### Added

- `:addons`: new module. User-configured HTTP audio addons (BitChord
  protocol) as manifest/search/stream clients with ordered multi-source
  lookup and probing. Declared format metadata only; verifying true
  lossless stays with the app.

## [0.12.0] - 2026-12-20

### Added

- `:links`: Apple Music links now resolve directly (iTunes lookup, page
  title, then slug search) before the UniTune fallback.

## [0.11.0] - 2026-12-19

### Removed

- `:local`: module dropped, and `api/local` (`LocalSources.LOCAL`) removed
  with it. sourcegato stays network-side.

## [0.10.0] - 2026-12-18

### Added

- `:local`: new module. On-device MediaStore audio as `Track`s owned by
  `LocalSources.LOCAL`, plus content-Uri helpers.
- `:links`: new module. Shared song links resolved to title/artist via
  Deezer and UniTune, with a reusable Deezer catalogue client.

## [0.9.3] - 2026-12-18

### Added

- `:api`: `HomeShelf`/`ShelfItem` are now `@Serializable` for consumers that
  cache feeds on disk.

## [0.9.2] - 2026-12-18

### Fixed

- `:youtube`: playlist pages now populate `PlaylistPage.subtitle`,
  `thumbnailUrl`, `owned` and `privacy` from the header and ownership state
  where the response carries them; continuation pages leave them null.

## [0.9.1] - 2026-12-17

### Changed

- `:youtube`: `videoPair` on the muxed ladder now returns a null audio side
  instead of resolving a separate audio stream beside video that already
  carries sound.

## [0.9.0] - 2026-12-17

### Added

- `:api`: generic feed paging on `BrowseProvider`: `feed(browseId, params)`
  and `moreFeed(continuation)` (defaults `Unsupported`, so existing
  providers compile unchanged); `moreShelfItems(continuation)` (default
  `Unsupported`); `PlaylistPage.owned`/`privacy`. All additive.
- `:youtube`: `YoutubeBrowse.feed`/`moreFeed` (shelf-shaped pages with the
  home fallback, `feed:` continuation tokens), `moreShelfItems` closing
  the `shelf:` dead end, `charts(country)` convenience (not on the
  interface; charts select country through the client's `charts` call),
  and `homePage()`/`home()` delegating to `feed("FEmusic_home")`.
- `:api`: `VideoSource.videoPair` (default `Unsupported`) and
  `StreamInfo.heightPx`/`widthPx`/`fps` for video-carrying streams.
- `:youtube`: muxed video ladder behind `VideoSource` (resolution/codec
  ranked progressive formats, dedicated probe, NewPipe muxed fallback);
  `StreamResolver.resolveVideoStream(videoId, maxHeightPx)`.
- `:youtube`: `CookieStore` interface (durable session-cookie backing,
  `None` default); `Innertube` loads/saves through it.

### Changed

- `:youtube`: `moreHome` accepts both `feed:` (current) and legacy `home:`
  tokens from 0.8.0 and delegates to `moreFeed`.
- `:artwork`: `CoverService.everySource` now emits in completion order
  (providers run concurrently) instead of config order sequentially.

## [0.8.0] - 2026-12-17

### Added

- `:api`: `BrowseProvider.homePage()` (default derives from `home()`),
  `shelfItems(browseId, params)` and `trackMenu(track)` (defaults:
  `Unsupported` / null, so existing providers compile unchanged);
  `PlaylistPage.subtitle`/`thumbnailUrl`; `TrackMenu` type. All additive.
- `:youtube`: `StreamResolver.resolveStream(videoId)` returning the walk's
  `Stream` directly; `StreamResolver.create(http, innertube, context, ...)`
  factory wiring InnerTubeX + PoToken internally; `urlExpiresAtMs` /
  `urlContentLength` URL readers.
- `:net`: in-flight GET coalescing (identical url + headers + limit share
  one fetch; failures propagate to all waiters).

### Changed

- `:youtube`: `YoutubeStreams` fully populates `StreamInfo` (headers via
  `mediaHeadersFor`, expiry, `clen`, loudnessDb, codec) instead of
  url/mime/bitrate only; resolver public surface now throws only
  `SourceException` (mapping moved in from the facade).
- `:net`: retry default flips 1 -> 2 attempts (one retry on 429/503 through
  the spacing turn, honoring `Retry-After`).

## [0.7.0] - 2026-12-17

### Added

- `:net`: bounded retry for transient statuses (429/503) in `Http.text`,
  through the spacing turn again honoring `Retry-After` (capped at 30s).
  Attempts are configurable (`maxAttempts`, default 1 = no retry, the
  previous behavior).

### Changed

- `:youtube`: Ktor deps demoted from `api` to `implementation` (no public
  signature leaks Ktor types, so consumers no longer inherit Ktor 3.6.2).
- `:youtube`: `po_token.html` bundled in the AAR (was read from the
  consumer's assets by exact name); consumer ProGuard rules shipped in the
  AAR for the reflection-reached libraries (NewPipe, Rhino, InnerTubeX,
  Ktor, protobuf).

## [0.6.0] - 2026-12-16

### Added

- `:api`: platform contracts for the youtube phase. `Track` (shared
  primitive with stable `sourceId` + native id), `api/browse`
  (`BrowseProvider`, `BrowseItem`, `ShelfItem`, `HomeShelf`, `ArtistPage`,
  `PlaylistPage`, account/library types, `SearchFilter`, continuations
  opaque), `api/audio` + `api/video` (`AudioSource`/`VideoSource`,
  `StreamInfo`, `StreamQuality`), and `StreamRouter` dispatching by
  `sourceId`.
- `:youtube` module (new): the YouTube/YouTube Music platform.
  `InnertubeParser` (search/home/artist/playlist/library pages, watch
  queue, account, library/ownership reads), `Captions` (caption track
  picking, XML/JSON3 body → synced lines, lyrics-likeness vetting),
  `WatchPage` (watch-page plays/date/length, credits page parsing and
  endpoint hunt), the `Innertube` client instance (session cookie, visitor
  data, session scope, channel selection; Ktor over the injected
  `OkHttpClient`), `YoutubeBrowse` (`BrowseProvider` with kind-namespaced
  opaque continuations), and stream resolution behind
  `api/audio` + `api/video`: `StreamResolver` (player-client walk with
  refusal/verdict caches, InnerTubeX engine alternation, NewPipe extraction
  failsafe, probed URLs), `InnerTubeXResolver`, `SignatureSolver`
  (signature/`n` solving via NewPipe), `FormatRanking`, PoToken WebView
  generation, and the `YoutubeStreams` facade (`AudioSource`/`VideoSource`,
  download ladder, typed `SourceException` mapping). NewPipeExtractor is
  bundled stripped into the AAR (its `Utils` replaced by the vendored
  patched copy) so consumers never resolve the upstream artifact.
  `spreadWords`/`singingMs` moved to `api/lyrics` (pure helpers, shared by
  lyrics and captions); `LrcParser.spreadWords` delegates, unchanged
  behavior. `LoudnessStore` interface for durable loudness backing
  (host-owned storage); resolver statistics are constructor callbacks
  instead of app globals. Transport failures surface as typed
  `SourceException`/`SourceError`.

### Changed

- `:api`: `HomeShelf.personal` and `UserPlaylist.subtitle` added;
  `UserPlaylist` simplified to playlistId/title/subtitle/thumbnailUrl with
  derived `browseId`.

## [0.5.0] - 2026-12-16

### Added

- `:api`: `SongInfoConfig` (ordered, enable/disable-able provider list for
  song-info merge priority), so song-info order is consumer-owned like the
  other services.

### Changed

- All services now take a live config lambda (`config: () -> XConfig`)
  queried on every lookup: change source order or enablement from settings
  and the next lookup sees it, caches retained. The old value constructors
  keep working as `configValue` secondary constructors; named-arg callers
  passing `config = LyricsConfig(...)` / `config = ArtworkConfig(...)` must
  switch to `config = { ... }` or rename to `configValue = ...`.
- `:songinfo`: `SongInfoService` gains first-class order/enablement via
  `SongInfoConfig` (previously hardcoded YouTube/Apple/MusicBrainz merge
  priority). Default order unchanged.

## [0.4.0] - 2026-12-16

### Added

- `:net`: typed `HttpException(code, url, retryAfterMs)` for non-success
  statuses (an `IOException` subtype, so existing catches keep working);
  `Retry-After` parsed. Spacing map is now a constructor parameter
  (`Http.DEFAULT_SPACING_MS` defaults: MusicBrainz 1100ms, iTunes 3100ms).

### Changed

- `:artwork`: `ArtistArtProvider.cached()` added to the interface (default
  null); `CoverService.cachedArtistArt` no longer casts to the concrete
  Apple provider, so custom providers report their own session answers.
- `:artwork`: `CoverRequest.existingUrl` removed (no bundled provider read
  it) along with the `coverFor(..., existingUrl)` convenience parameter.

## [0.3.0] - 2026-12-16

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
