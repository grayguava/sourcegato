# Artwork guide

Covers, artist photos, and playback art, behind `api/artwork` contracts in
`com.grayguava.sourcegato.api.artwork`. Package roots:
`com.grayguava.sourcegato.api.artwork` (contracts/models) and
`com.grayguava.sourcegato.artwork` (service). `:artwork` is an Android
library (minSdk 26, like `:lyrics`) only because the artist-photo pin store
wraps `SharedPreferences`; no other Android dependency.

Every lookup is scalar-in (title/artist/album/duration, no track model),
and every result names its supplier by stable id (`sourceId`).

## Dependency

`:artwork` first shipped in `0.3.0`.

```kotlin
repositories {
    google()
    mavenCentral()
    maven("https://jitpack.io")
}

implementation("com.github.grayguava.sourcegato:artwork:0.16.0")
```

`:api` and `:net` arrive transitively through `:artwork` as well.
Requirements: Android `minSdk 26`, compileSdk 37 or later (an OkHttp 5.5
requirement, see building.md), Kotlin, and an `OkHttpClient` of your own
to inject.

## Constructing the service

One instance per process. It keeps an optional on-disk per-source answer
cache (pass a `File`; omit it for memory-only) and does no other file I/O.

The config is a lambda queried on every lookup, so changing source order
or enablement live takes effect on the next lookup without rebuilding the
service (the artist-art session cache survives too). A frozen value works
via the `configValue` secondary constructor.

```kotlin
val service = CoverService(
    config = { mySettings.artworkConfig }, // queried per lookup
    http = Http(sharedOkHttpClient),      // your client, never a second pool
    cacheFile = File(cacheDir, "cover-cache-v1.json"), // optional
    logger = SourceLogger.None,           // optional sink
    userAgent = "myapp/1.0 (https://example.com)", // MusicBrainz asks for this
    youtubeProvider = null,               // optional, see Providers below
)
```

The first enabled source with an answer wins. YouTube Music stands in the
order as the point where "keep what the song came with" is decided: a
catalogue above it may replace the cover, one below it never will.

## Looking covers up

```kotlin
// Cleaned path: title/artist are cleaned and the credit reduced to its
// primary artist for you, as every catalogue expects.
val cover: CoverResult? = service.coverFor(
    title = title, artist = artist, album = albumName,
    durationMs = exactDurationMs,
)

// Raw path: you supply already-cleaned scalars.
service.coverFor(CoverRequest(title, artist, album, durationMs))

// Already resolved, before anything displays: first answer in order.
service.cached(title, artist, albumName)

// Every provider's answer, as each comes in, for a picker UI.
service.everySource(request).collect { (sourceId, result) -> }
```

`CoverResult(url, sourceId)` names the winning catalogue by stable id
(`"apple"`, `"deezer"`, `"cover_art_archive"`, `"youtube_music"`, or a custom
id). A `null` return means the song's own art is the answer (YouTube Music
or a cached "already there"), or no source matched. Answers, misses
included, are cached per source, so re-ordering the list asks only sources
that have not answered yet. A source that could not be reached is not
cached and is asked again next time.

### Providers (`ArtworkSources`)

| Id constant | Provider | Supplies |
|---|---|---|
| `APPLE` (`"apple"`) | Apple Music via the iTunes Search API | Cover up to 3000px; matches only when title, credited artist, length and album all agree, and on one album. Only asked when the length is known |
| `YOUTUBE_MUSIC` (`"youtube_music"`) | The song's own cover via `:youtube` | "Already there" (known length) or None; wire `YoutubeMusicCover` from `:youtube` as `youtubeProvider` |
| `DEEZER` (`"deezer"`) | Deezer public search | Cover up to 1200px; title/artist/length within 3s, same album when named. Only asked when the length is known |
| `COVER_ART_ARCHIVE` (`"cover_art_archive"`) | Cover Art Archive through MusicBrainz | Front cover up to 1200px from official releases (compilations, DJ mixes, live, remix, mixtape and demo releases skipped), existence probed before use |

All requests are spaced per host by `net.Http` (Apple 3.1s, MusicBrainz
1.1s), so share one `Http` instance with `:songinfo` and your own lookups.

## Sizing artwork (`artworkAt`)

Every image host writes its size its own way, and the size is the caller's
to choose in both directions (the advertised size is often far more bytes
than the square it fills):

```kotlin
val url = coverUrl.artworkAt(PLAYER_ART_PX) // 1400
ROW_ART_PX        // 160, list rows
CARD_ART_PX       // 480, shelf cards
HEADER_ART_PX     // 720, page headers
NOTIFICATION_ART_PX // 544, media session surfaces
PLAYER_ART_PX     // 1400, the full player
```

Asking above a host's ceiling returns its largest copy (Apple 3000px,
Deezer and the archive 1200px; a 500px-only archive cover stays 500px).

## Artist photos

```kotlin
// What Apple shows at the top of an artist page: hero photo (or looping
// clip), aspect, and the colour behind it, ready to match a page to.
// Bundled Apple art by default; override via the artistArtProvider slot.
val art: ArtistArt? = service.artistArt(artistName)
// Same-name guard: pass titles known to belong to this artist (e.g. from
// the page being shown) and Apple must share one with its Top Songs shelf.
// `videoUrl` is the square clip; `wideVideoUrl` the 16:9 header clip.
val guarded: ArtistArt? = service.artistArt(artistName, evidenceTitles = pageSongTitles)
val known: ArtistArt? = service.cachedArtistArt(artistName)

// Pin the photo a page showed, by browse id, for a day, so revisits show
// the same picture instead of re-choosing.
val photos = ArtistPhotos(prefs) // SharedPreferences("artist_photos")
photos.pinned(browseId)
photos.pin(browseId, url)        // keeps first for the day
photos.upgrade(browseId, url)    // swaps in a downloaded better photo
```

The bundled Apple provider answers with id `"apple"`; answers and misses
are remembered for the session, failed requests are not.

## Animated covers

Looping motion artwork for a song, resolved from the catalogues that
ship it. `AnimatedCovers` mirrors `CoverService`: consumer-owned order
(`AnimatedCoverConfig`), first confident match wins, misses fall through
silently so the still cover always stands underneath. Hits are cached
per source to an optional `cacheFile` (misses memory-only, since
providers report miss and failure alike as null).

```kotlin
val animated = AnimatedCovers(
    config = { mySettings.animatedCoverConfig },
    http = sharedHttp,
    cacheFile = File(cacheDir, "animated-cache-v1.json"), // optional
    // Configuration, not UI: declare community indexes in code, or none.
    communityManifestUrls = listOf("https://index.example/canvas.json"),
    // Optional sharing: one strict-match search and one token across services.
    appleCover = sharedAppleCover,
    appleToken = sharedAppleToken,
)
val loop: AnimatedCover? = animated.animatedFor(
    title = title, artist = artist, album = albumName, durationMs = exactDurationMs,
)
// AnimatedCover(url, sourceId, transport, title, artist, album, posterUrl)
// transport == "hls" means url is a playlist; null means a direct file.
// posterUrl is a sharp still from the same clip, for while it prepares.
```

Share one `AppleWebToken(http)` with `AnimatedCovers` if you also use
the lyrics Paxsenix token; `CoverService` accepts a shared `appleCover`
for its stills. (`ArtistArt.videoUrl` already carries the looping artist
clip from the artist page; no animated-cover lookup is needed for it.)

| Source id | Provider | Supplies |
|---|---|---|
| `apple` | Apple Music motion artwork (`editorialVideo`, via a scored catalogue search with the web-player token; no duration needed) | HLS loop + poster frame |
| `tidal` | TIDAL video cover (album `videoCover` via the embed token) | 1280px mp4 file |
| `community` | Community manifests you declare | Whatever the index publishes |

Spotify Canvas is deliberately not bundled: it needs the listener's own
Spotify sign-in, which is app plumbing. Playing/caching the clip and
any mid-song swap behaviour stay with the app; the service only
supplies a verified-match URL with its source id.

## Playback art

One high-resolution image per playing track, immune to later metadata,
except one sharper catalogue cover found while it plays:

```kotlin
val playback = PlaybackArtwork(preferred = { trackId -> savedCoverFor(trackId) })
val shown = playback.choose(trackId, existingUrl, betterUrlFromCoverService)
playback.clear()
```

A `file:` cover (a downloaded song's own art) is never replaced.

## Custom providers

```kotlin
val mine = object : CoverProvider {
    override val id = "mine"
    override suspend fun cover(request: CoverRequest): CoverAnswer =
        CoverAnswer.Found(id, myApi.cover(request.title, request.artist)) // or None/AlreadyThere
}

val service = CoverService(
    config = { ArtworkConfig(customProviders = listOf(mine)) }, // merged after bundled
    http = Http(client),
)
```

Custom answers join the same order/cache machinery and stamp their fields
with your id. A custom provider that throws is logged and retried next
lookup, never cached as a miss.
