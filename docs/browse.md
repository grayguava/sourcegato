# Browse and streams guide

Platform surfaces in `api`: `Track`, `api/browse` (search/browse/pages),
`api/audio` + `api/video` (stream resolution), implemented by `:youtube`
(YouTube/YouTube Music). Package root: `com.grayguava.sourcegato.api`
(+ `.browse`, `.audio`, `.video`).

## Wiring `:youtube`

One shared `Http` instance feeds everything. `StreamResolver.create`
wires the InnerTubeX engine and BotGuard PoToken path internally when a
`Context` is given; without one the resolver still works (player-client
walk, then NewPipe), it just loses the InnerTubeX alternation and PoToken
path. Cookie persistence is yours: pass a `CookieStore` (or keep poking
`innertube.cookie` directly):

```kotlin
val http = Http(sharedOkHttpClient)
val innertube = Innertube(http, logger, cookieStore = myCookieStore)

val browse = YoutubeBrowse(innertube)
// With a Context: InnerTubeX + PoToken wired internally.
// Without: player walk + NewPipe only.
val streams = YoutubeStreams(StreamResolver.create(http, innertube, context, logger))
val captions = YoutubeCaptions(innertube, http)
```

The provider slots in the other modules take these directly:
`LyricsService(captionProvider = captions, ...)`,
`SongInfoService(youtubeProvider = YoutubeSongInfo(innertube, http), ...)`,
`CoverService(youtubeProvider = YoutubeMusicCover(), ...)`, and
`YoutubeMusicLyricsProvider(innertube)` as a lyrics custom provider.

## Track

One playable track, shared by every platform module:

```kotlin
val track = Track(
    sourceId = "youtube",   // platform that owns it; stable id
    nativeId = videoId,     // that platform's own id
    title = title, artist = artist,
    thumbnailUrl = thumbnailUrl, durationText = "3:45",
    artistId = artistBrowseId, albumId = albumBrowseId, albumName = albumName,
    isVideo = false, isExplicit = null, // null = platform does not say
)
track.ref        // "youtube:<nativeId>"
track.durationMs // from durationText, 0 when unparseable
```

App-only state (queue position, playback origin, local paths, playlist
entry ids) never enters `Track`; keep a richer consumer model and adapt at
your boundary.

## Browse

One `BrowseProvider` per platform, implementing only what its platform
offers. Results carry `sourceId` on every row; continuations are opaque
and single-owner (pass them back to the provider that issued them).

```kotlin
val page = youtube.search("query", SearchFilter.SONGS)
page.items // List<SearchResult>: TopTrack / TrackRow / Browse
val more = youtube.moreSearch(page.continuation!!)

val home = youtube.home()                 // List<HomeShelf>
val feed = youtube.feed("FEmusic_home")   // BrowsePage<HomeShelf>
val moreFeed = youtube.moreFeed(feed.continuation!!)
val shelf = youtube.shelfItems(browseId)
val moreShelf = youtube.moreShelfItems(shelf.continuation!!)
val artist = youtube.artistPage(browseId) // ArtistPage (songs + sections)
val playlist = youtube.playlistPage(browseId)
val next = youtube.morePlaylist(playlist.continuation!!)
val queue = youtube.watchQueue(track)     // radio/mix following a track
val me = youtube.account()                // signed-in account or null
```

Leaf types: `BrowseItem`, `ShelfItem`, `HomeShelf`, `MoodGenreSection`,
`Account`, `AccountChannel`, `UserPlaylist`, `LibraryState`,
`SubscriptionState`, `ArtistPage`, `PlaylistPage`, enums `BrowseType`,
`SearchFilter`, `LikeStatus`, `PlaylistPrivacy`. Account/session secrets
(cookies, tokens) never appear in these types.

First playlist pages fill `PlaylistPage.subtitle`, `thumbnailUrl`, `owned`
and `privacy` from the header where the page states them; continuation
pages leave those four null.

Search merges per source with attribution; dedupe happens within a source
only. The same song on two platforms is two results, and grouping is your
UI's decision.

## Streams

```kotlin
val router = StreamRouter(
    audioSources = listOf(youtubeAudio),
    videoSources = listOf(youtubeVideo),
)
val audio: StreamInfo = router.audio(track, StreamQuality.HIGH)
val video: StreamInfo = router.video(track, StreamQuality.MEDIUM)
```

`StreamInfo` carries the URL, request headers, expiry (epoch ms when
known), mime/codec/bitrate/content-length, loudness, and for
video-carrying streams height/width/fps. Signed URLs die: re-resolve
rather than persist.

Dispatch is by `Track.sourceId`. A track whose platform has no wired
source fails as `SourceException(SourceError.Unsupported("audio:<id>"))`;
a provider asked for a foreign track refuses the same way.

## Errors

Providers throw `SourceException` (wrapping `SourceError`: `Offline`,
`Refused(status)`, `BotCheck`, `Unavailable(reason)`, `Parse(message)`,
`Unsupported(operation)`) for platform failures. Branch on the sealed type,
never on message text.
