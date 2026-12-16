# Songinfo guide

Credits and catalogue metadata for one track, merged from several
providers. Package roots: `com.grayguava.sourcegato.api.metadata`
(contracts/models) and `com.grayguava.sourcegato.songinfo` (service).
`:songinfo` is a pure Kotlin/JVM module: no Android deps, minimum consumer
`OkHttpClient` injection exactly like `:lyrics`.

## Dependency

`:songinfo` first shipped in `0.1.1`. The master version moves every
module together, so take the latest for everything.

```kotlin
repositories {
    google()
    mavenCentral()
    maven("https://jitpack.io")
}

implementation("com.github.grayguava.sourcegato:songinfo:0.9.0")
```

`:api` and `:net` arrive transitively through `:songinfo` as well.

## Constructing the service

One instance per process. It keeps an in-memory cache (complete answers
only, one day TTL, 200 entries) and does no file I/O.

The config is a lambda queried on every lookup, so changing provider order
or enablement live takes effect on the next lookup without rebuilding the
service. A frozen value works too via the `configValue` secondary
constructor (pass `SongInfoConfig()` for the default priority order).

```kotlin
val service = SongInfoService(
    config = { mySettings.songInfoConfig },
    http = Http(sharedOkHttpClient),        // your client, never a second pool
    logger = SourceLogger.None,             // optional sink
    youtubeProvider = null,                 // optional, see Providers below
    customProviders = listOf(myProvider),   // optional, see Custom providers
    isYouTubeId = { !it.startsWith("local:") }, // default
)
```

## Looking info up

Scalar-in, like lyrics. `durationMs` wins when the caller knows the exact
length; `durationText` ("3:45" as rows carry it) is the fallback.

```kotlin
val info: SongInfo = service.load(
    videoId = videoId,
    title = title,
    artist = artist,
    albumName = albumName,       // caller-known album outranks providers
    durationMs = exactDurationMs,
    durationText = durationText, // used only when durationMs is 0
    country = country,           // catalogue storefront, default device locale
)

// Every provider's partial answer, as each comes in, for a retry or picker
// UI. Pair<sourceId, Result<SongInfo?>>; partials carry only the fields
// that provider supplied.
service.everySource(videoId, title, artist, albumName, durationMs)
    .collect { (sourceId, result) -> }
```

`load` on a `local:` id (or whatever `isYouTubeId` rejects) short-circuits:
it returns the caller's album and length and asks nobody. `everySource`
still asks the raw providers, since Apple and MusicBrainz match on title,
artist, and length alone, never on the video id.

### The merged `SongInfo`

| Field | Meaning |
|---|---|
| `album` | Album name; caller's album wins, then merge priority below |
| `lengthMs` | Effective length; caller duration wins, then first provider length |
| `releaseDate` | `YYYY-MM-DD` where the provider states one |
| `plays` | YouTube view count text; only the YouTube provider supplies it |
| `credits` | `List<SongCredit>` from the first provider with any |
| `failed` | Stable ids of providers that failed and whose fields are still missing |

Every field names its supplier by stable id: `albumSourceId`,
`releaseDateSourceId`, `playsSourceId`, `creditsSourceId`, and
`lengthSourceId` hold the winning provider's id (`"apple"`,
`"musicbrainz"`, `"youtube"`, or a custom id), or null when the caller
supplied the value or nobody did. Use them to caption a sheet ("Album
from Apple Music") without guessing, and to retry exactly the providers
listed in `failed`.

Merge priority per field: YouTube (when wired), then Apple, then
MusicBrainz, then custom providers in list order. Complete answers (empty
`failed`) are cached per instance keyed by video id, caller duration, and
country; incomplete answers are never cached, so the next `load` asks
every provider again.

### Providers (`SongInfoSources`)

| Id constant | Provider | Supplies |
|---|---|---|
| `APPLE` (`"apple"`) | Apple Music via the iTunes Search API | Album, release date. Token-free documented API; strict title/artist/album/length match, requests spaced to one every 3.1 s by `net.Http`, matches and misses cached a day |
| `MUSICBRAINZ` (`"musicbrainz"`) | MusicBrainz recording search | Album, release date, credits (mapped to one "Performed by" credit). Requests spaced to one every 1.1 s by `net.Http` |
| `YOUTUBE` (`"youtube"`) | YouTube Music, future `youtube` module | Plays, release date, full credits, album. Not bundled in `0.9.0`; wire your own via `youtubeProvider` or wait for that module |

Apple and MusicBrainz answers are partial by design: fields a provider
does not state stay null in its partial instead of being guessed.

### Helpers

```kotlin
info.credit("Written by")          // SongCredit? matched case-insensitively
info.credits                       // already in sheet order per provider
SONG_INFO_ROLES                    // ["Performed by", "Written by", "Produced by", "Music metadata provided by"]
compactCount("1234567")            // "1.2M", truncated like YouTube counts
```

## Custom providers

```kotlin
val mine = object : SongInfoProvider {
    override val id = "mine"
    override suspend fun info(query: SongInfoQuery): SongInfo? =
        myApi.info(query.title, query.artist) // return only what you can supply
}

val service = SongInfoService(
    http = Http(client),
    customProviders = listOf(mine), // merged after the bundled providers
)
```

Custom partials join the same merge and stamp their fields with your id.
A custom provider that throws lands in `SongInfo.failed` when album, date,
or credits are still missing afterwards.
