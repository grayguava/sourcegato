# Browse and streams guide

Everything you need to go from "find music" to "play this track":
browse/search surfaces and stream resolution. Platform surfaces live in
`api` (`Track`, `api/browse`, `api/audio`, `api/video`); `:youtube`
implements them for YouTube/YouTube Music today. Package root:
`com.grayguava.sourcegato.api` (+ `.browse`, `.audio`, `.video`).

Mental model, in order:

1. **Identify** — browsing and search hand you `Track`s. A track names
   its owning platform and that platform's own id for the song.
2. **Browse** — search, feeds, shelves and pages return more tracks and
   cards, each page carrying an opaque continuation token for the next.
3. **Resolve** — when the user taps play, the track's owner mints a
   short-lived signed stream URL (plus the headers it needs) for your
   player.

No step talks to another platform: a provider only ever resolves its
own tracks, and the router dispatches strictly by `Track.sourceId`.

## Dependency

```kotlin
repositories {
    google()
    mavenCentral()
    maven("https://jitpack.io")
}

implementation("com.github.grayguava.sourcegato:youtube:0.13.0")
```

`:api` and `:net` arrive transitively through `:youtube`.

## Wiring `:youtube`

One shared `Http` instance feeds everything, including the other
modules. Sharing is what lets `Http` space requests per host and
coalesce identical concurrent GETs across surfaces.

```kotlin
val http = Http(sharedOkHttpClient)
val innertube = Innertube(http, logger, cookieStore = myCookieStore)

val youtube = YoutubeBrowse(innertube)
// With a Context: InnerTubeX + PoToken wired internally.
// Without: player walk + NewPipe only.
val youtubeStreams = YoutubeStreams(StreamResolver.create(http, innertube, context, logger))
val captions = YoutubeCaptions(innertube, http)
```

Notes that bite newcomers:

- `StreamResolver.create(http, innertube, context, logger)` is the
  supported assembly. Passing `null` context still resolves streams
  (player-client walk, then NewPipe); it only loses the InnerTubeX
  alternation and PoToken path.
- Sign-in state is a cookie string on `Innertube`. Persistence across
  restarts is yours: pass a `CookieStore`, or read/write
  `innertube.cookie` yourself. Signed out simply means guest browsing
  and guest playback.
- The provider slots in the other modules take these directly:
  `LyricsService(captionProvider = captions, ...)`,
  `SongInfoService(youtubeProvider = YoutubeSongInfo(innertube, http), ...)`,
  `CoverService(youtubeProvider = YoutubeMusicCover(), ...)`, and
  `YoutubeMusicLyricsProvider(innertube)` as a lyrics custom provider.

## Track identity

```kotlin
val track = Track(
    sourceId = "youtube",   // platform that owns it; stable id
    nativeId = videoId,     // that platform's own id for the song
    title = title, artist = artist,
    thumbnailUrl = thumbnailUrl, durationText = "3:45",
    artistId = artistBrowseId, albumId = albumBrowseId, albumName = albumName,
    isVideo = false, isExplicit = null, // null = platform does not say
)
track.ref        // "youtube:<nativeId>" — the stable full identity
track.durationMs // durationText parsed to ms, 0 when unparseable
```

Rules to internalize:

- `sourceId` is routing, not decoration. It decides which provider may
  resolve the track later; a provider asked for a foreign track refuses
  with `Unsupported`.
- `nativeId` is platform-true and opaque to you beyond identity: never
  parse it, prefix it, or reuse it against another platform.
- App-only state (queue position, playback origin, local file paths,
  playlist entry ids, download format) never enters `Track`. Keep your
  richer consumer model and adapt at your boundary.

## Browse

One `BrowseProvider` per platform, implementing only what its platform
offers. Unsupported operations fail as
`SourceException(SourceError.Unsupported(...))` — check with `runCatching`
or capability flags in your UI rather than assuming every provider feeds.

```kotlin
val page = youtube.search("query", SearchFilter.SONGS)
page.items // List<SearchResult>: TopTrack / TrackRow / Browse
val more = youtube.moreSearch(page.continuation!!)

val home = youtube.home()                 // List<HomeShelf>, one shot
val feed = youtube.feed("FEmusic_home")   // BrowsePage<HomeShelf> + token
val moreFeed = youtube.moreFeed(feed.continuation!!)
val shelf = youtube.shelfItems(browseId)
val moreShelf = youtube.moreShelfItems(shelf.continuation!!)
val artist = youtube.artistPage(browseId) // ArtistPage (songs + sections)
val playlist = youtube.playlistPage(browseId)
val next = youtube.morePlaylist(playlist.continuation!!)
val queue = youtube.watchQueue(track)     // radio/mix following a track
val me = youtube.account()                // signed-in account or null
```

### Continuations

Pages that continue carry an opaque token. Treat the whole string as
opaque: pass it back to the same provider and the same operation that
issued it (`moreSearch`, `moreFeed`, `moreShelfItems`, `morePlaylist`).
A `null` continuation means that list is exhausted. Tokens are
single-owner and may expire; never mint, split or recombine them.

### Search results

`SearchResult` is sealed — handle all three shapes:

```kotlin
for (row in page.items) {
    when (row) {
        is SearchResult.TopTrack -> play(row.track)        // promoted head card
        is SearchResult.TrackRow -> play(row.track)        // normal song row
        is SearchResult.Browse -> open(row.item)           // album/artist/playlist card
    }
}
```

Search merges per source with attribution; dedupe happens within a
source only. The same song on two platforms is two results, and
grouping is your UI's decision.

### Feeds, shelves and charts

`feed(browseId, params)` is the generic shelf-shaped paging primitive:
home, charts, new releases, moods and search categories all page
through it as `BrowsePage<HomeShelf>`. Prefer it over one-shot lists
when you need pagination. On `:youtube`, `charts(country)` is a
convenience on the concrete `YoutubeBrowse` class (it is deliberately
not on the `BrowseProvider` interface, because the country only enters
through that client's chart call):

```kotlin
val chartPage = youtube.charts("IN") // BrowsePage<HomeShelf>; then moreFeed(...)
```

`HomeShelf` and `ShelfItem` are `@Serializable`, so a home feed can be
cached on disk as-is. The other browse leaf types are plain models.

### Playlists

`playlistPage(browseId)` returns the first page: tracks, suggestions for
when the playlist runs out, and the continuation for the next page
(`morePlaylist` returns `BrowsePage<Track>`, not another `PlaylistPage`).

On a first page, header state is filled where the page states it:

- `subtitle`, `thumbnailUrl` — from the page header
- `owned` — whether the playlist is *editable by the signed-in account*.
  This is not `libraryState.saved`: saved means it is in the library,
  owned means the signed-in account can edit it. Null when the page
  does not decide (signed out, or a page with no header to decide from).
- `privacy` — who can see it, only when owned and stated

Continuation pages carry none of those four (they stay null); only the
first page has a header.

Leaf types you will meet: `BrowseItem`, `ShelfItem`, `HomeShelf`,
`MoodGenreSection`, `Account`, `AccountChannel`, `UserPlaylist`,
`LibraryState`, `SubscriptionState`, `ArtistPage`, `PlaylistPage`, enums
`BrowseType`, `SearchFilter`, `LikeStatus`, `PlaylistPrivacy`.
Account/session secrets (cookies, tokens) never appear in these types.

## Streams

Wire every platform you support into one router and let it dispatch by
`Track.sourceId`:

```kotlin
val router = StreamRouter(
    audioSources = listOf(youtubeStreams),
    videoSources = listOf(youtubeStreams),
)
val audio: StreamInfo = router.audio(track, StreamQuality.HIGH)
val video: StreamInfo = router.video(track, StreamQuality.MEDIUM)
```

`StreamQuality` is your stated preference, not a guarantee of an exact
bitrate or resolution. How `:youtube` maps it:

| Quality | Audio ceiling | Video ceiling |
|---|---|---|
| `LOW` | 64 kbps | 360p |
| `MEDIUM` | 128 kbps | 540p |
| `HIGH` | 192 kbps | 1080p |
| `LOSSLESS` | no ceiling | no ceiling |

### Using `StreamInfo`

```kotlin
val info = router.audio(track, StreamQuality.HIGH)
// GET info.url with info.headers, then hand the bytes to your player.
```

- **Send the headers exactly.** Signed stream URLs are minted for the
  request shape they were probed with; dropping `headers` is the common
  cause of 403s and throttled playback.
- **Signed URLs die.** `expiresAtMs` is when known; re-resolve rather
  than persist URLs (or cache bytes under your own keys).
- **Metadata is best-effort:** mime/codec/bitrate/content-length are
  present when the source states them. `loudnessDb` is the platform's
  normalization gain for that format — applying it is your player's job.
- **Video is muxed** on `:youtube`: `router.video` returns one file with
  picture and sound (`heightPx`/`widthPx`/`fps` describe the picture).
  If you call `VideoSource.videoPair` directly, a null audio side means
  the video side already carries sound — do not fetch a second audio
  stream to merge with it. The router has no pair dispatch.

### Ownership refusals

A track whose platform has no wired source fails as
`SourceException(SourceError.Unsupported("audio:<id>"))` (or
`"video:<id>"`). A provider asked directly for a foreign track refuses
the same way. Both mean "you wired the wrong source for this track",
not "the track is gone".

## Errors

Providers throw `SourceException` wrapping the sealed `SourceError`.
Branch on the type, never on message text:

- `Offline` — no route / timed out. Retry is reasonable (with backoff).
- `Refused(status)` — the platform answered with an HTTP refusal status.
- `BotCheck` — the platform is challenging automated traffic. Back off;
  do not hammer retry loops.
- `Unavailable(reason)` — the platform says this cannot be played or
  read right now. The reason is displayable.
- `Parse(message, cause)` — the answer arrived but could not be read.
  Report it with the cause attached.
- `Unsupported(operation)` — this provider/operation/track pairing is
  not supported. Hide the affordance instead of retrying.
