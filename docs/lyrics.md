# Lyrics guide

Package roots:
`com.grayguava.sourcegato.api.lyrics` (contracts/models) and
`com.grayguava.sourcegato.lyrics` (service + helpers).

## Dependency

```kotlin
// app build.gradle.kts
repositories {
    google()
    mavenCentral()
    maven("https://jitpack.io")
}

implementation("com.github.grayguava.sourcegato:lyrics:0.15.0")
```

`:api` and `:net` come in transitively; publish nothing else by hand.

Requirements: Android `minSdk 26`, compileSdk 37 or later (an OkHttp 5.5
requirement), Kotlin, and an `OkHttpClient` of your own to inject. Share
the client your player already uses instead of letting the library build a
second pool.

## Constructing the service

One instance per process is the intended use. It is thread-safe, keeps
in-memory caches, and does no file I/O. Persist answers yourself (see
`LyricsJson`) if you want them kept.

The config is a lambda queried on every lookup, so changing source order
or enablement live (from your settings) takes effect on the next lookup
without rebuilding the service or losing caches. A frozen value works too
via the `configValue` secondary constructor.

```kotlin
val service = LyricsService(
    config = { mySettings.lyricsConfig },  // queried per lookup
    http = Http(sharedOkHttpClient),       // your OkHttpClient, never a second pool
    logger = SourceLogger.None,            // optional sink: d/w/e(tag, message, throwable?)
    captionProvider = null,                // optional, see Captions below
    isYouTubeId = { !it.startsWith("local:") }, // default; override for other id schemes
)
```

### LyricsConfig

```kotlin
LyricsConfig(
    sources = listOf(                    // your order = priority order
        SourceToggle(LyricsSources.LRC_RED),
        SourceToggle(LyricsSources.LRCLIB),
        SourceToggle(LyricsSources.KUGOU, enabled = false),
    ),
    preferWordSynced = true,             // keep looking past line-synced answers?
    customProviders = listOf(myProvider), // optional, see Custom providers
)
```

Resolution rules: the service ignores unknown ids; duplicates keep the first
occurrence; known sources you didn't list are appended enabled, in
`LyricsSources.DEFAULT_ORDER` order. Changing the enabled set or order
changes the service's cache keys, so stale picks are never reused.

### Source ids (`LyricsSources`)

| Id constant | Value | Source | Notes |
|---|---|---|---|
| `LRC_RED` | `lrc_red` | lrc.red | Word-by-word TTML by ISRC (identified via BiniLyrics/Deezer, else its own search); strict title/version/length match |
| `PAXSENIX` | `paxsenix` | Paxsenix → Apple Music | Word TTML with duets/backing vocals; song found in Apple's catalogue first |
| `LRCLIB` | `lrclib` | LRCLIB | Exact match, then field search, then free-text; closest duration wins |
| `LYRICSPLUS` | `lyricsplus` | LyricsPlus servers | Community servers raced; word-by-word where the catalogue has it |
| `BETTERLYRICS` | `betterlyrics` | Better Lyrics | Word TTML, only for songs someone has already looked up |
| `SIMPMUSIC` | `simpmusic` | SimpMusic | Matched by video id; rich/line/plain answers |
| `KUGOU` | `kugou` | KuGou | Line-synced LRC; strong on CJK catalogue |
| `NETEASE` | `netease` | NetEase | Line-synced LRC from NetEase web endpoints |
| `UNISON` | `unison` | Unison (Better Lyrics) | Community timed entries by video id; hidden/low-confidence entries skipped |
| `YOUTUBE_CAPTIONS` | `youtube_captions` | via `CaptionProvider` | Supplied by `:youtube`'s `YoutubeCaptions`; only asked when wired in |

`SIMPMUSIC`, `UNISON` and `YOUTUBE_CAPTIONS` match by video id, and the
service skips them whenever `isYouTubeId(videoId)` is false (default:
`local:` ids).

## Looking lyrics up

All entry points are scalar-in (`videoId`, `title`, `artist`, `durationMs`;
`durationMs = 0` means unknown). No track model needed.

```kotlin
// One-shot: best answer available, or null.
val lyrics: Lyrics? = service.lyricsFor(videoId, title, artist, durationMs)

// Best-so-far, upgrading as slower sources land (see Behaviour).
service.lyricsUpdates(videoId, title, artist, durationMs)
    .collect { update -> /* Lyrics?, may start plain/null and improve */ }

// Every known source's raw answer, as it arrives, for a picker UI.
// Includes sources disabled in config. Pair<sourceId, Result<Lyrics?>>;
// a failed Result carries the exception, success+null means "no lyrics".
service.everySource(videoId, title, artist, durationMs)
    .collect { (sourceId, result) -> }

// Why the automatic choice would pass on an answer (picker explainer):
val reason: String? = service.problemWith(lyrics, durationMs)
```

Per-song source pick: store the chosen source id yourself and pass it back:

```kotlin
service.lyricsFor(videoId, title, artist, durationMs, chosenSourceId = "lrclib")
```

A chosen source is asked first, on its own, and its (tidied) answer used
as-is; if it has nothing, the normal search runs.

### Behaviour

- Every enabled source is asked concurrently. The service tidies and vets
  each answer against the track and leaves out anything timed for another
  length, running past the end, placeholder-only ("Instrumental",
  "No lyrics found", …), or disagreeing with the other sources' words.
- Rank decides: word-synced > line-synced > plain. `preferWordSynced`
  chooses the target rank (word, or line); your source order breaks ties.
  The read stops early once a target-rank answer is in hand; overall read
  budget is 12 s, after which only completed answers count.
- `lyricsUpdates` re-asks after 15 s and again after 45 s while the answer
  is unsettled (e.g. only plain text because a source was down), emitting
  only on rank improvement. Collectors should expect a long-lived flow for
  unsettled tracks; cancellation works as usual.
- Cross-source alignment: when the other sources agree the chosen lyrics
  run early/late by a steady amount, the shift lands in
  `Lyrics.Synced.autoOffsetMs`. The service downgrades word timing it
  cannot trust on this track (wrong cut, made-up spread) to line level, or
  replaces it with another source's trusted word timing.
- Caching is in-memory per instance: settled answers keyed by video id,
  duration (seconds), enabled sources, `preferWordSynced` and chosen
  source; per-source answers are reused across calls. In-flight lookups
  finish in the background and are reused by the next ask.
- Failures surface as `null` (one-shot) or `Result.failure` (`everySource`);
  diagnostics go to the `SourceLogger` you supplied. Cancellation of the
  caller propagates normally.

## Models

`Lyrics` is a sealed interface with one `source: String` member:

- `Lyrics.Synced(lines, source, parts = [], recordingMs = 0, autoOffsetMs = 0)`
  - `lines: List<LyricLine>`, `parts: List<SongPart>` (verse/chorus spans),
  - `recordingMs`: length of the recording the source timed to (0 = unstated),
  - `autoOffsetMs`: shift to add to playback position (see `lyricsOffset`).
- `Lyrics.Plain(text, source)`

`LyricLine(startMs, endMs, text, words, wordSynced, voice = VOICE_LEAD,
background = null, rtl = null)`: `words: List<LyricWord>` is exact when
`wordSynced`, else spread across the line; `voice` is `VOICE_LEAD` (0),
`VOICE_SECOND` (1) or `VOICE_TOGETHER` (2); `background` is backing-vowel
text shown under the line; `rtl` is the source-stated direction when given.

`LyricWord(text, startMs, endMs)`, `SongPart(name, startMs, endMs)`,
`LyricGap(afterIndex, startMs, endMs)`.

Helpers on models:

```kotlin
lines.activeIndex(positionMs)          // line playing now, -1 before the first
lines.instrumentalGaps(minMs = 5_000)  // sung-stops vs next-line gaps
line.sungUntilMs()                     // last word end, else line end
readsRightToLeft(line)                 // stated rtl, else first directional char
lyricsOffset(manualMs, lyrics)         // manual per-song offset, else autoOffsetMs, else 0
```

### Persisting

```kotlin
val stored: String? = lyrics?.let(LyricsJson::encode)
val back: Lyrics? = stored?.let(LyricsJson::decode)
```

`LyricsJson` ignores unknown fields on decode, so lyrics stored by another
build still load. It is plain `String` in/out, and where you keep it (with
downloaded audio, a database, …) is the app's business.

## Helpers beyond lookup

```kotlin
// Parse LRC (incl. enhanced <mm:ss.xx> word tags) and estimate word timing.
val lines: List<LyricLine> = LrcParser.parse(lrc, durationMs)
val words: List<LyricWord> = LrcParser.spreadWords(text, startMs, endMs)

// Latin-letter reading of non-Latin lines (Android 10+ ICU; needs no network).
if (Romanizer.available) {
    val romanized: List<String?> = Romanizer.lines(texts) // null = already Latin/can't
    val one: String? = Romanizer.romanize(text)
}

// Romaji for Japanese lines with kanji, via Google Translate batches.
// Instance holds the HTTP client and an in-memory cache of read songs.
val readings = JapaneseReadings(Http(sharedOkHttpClient))
val romaji: List<String?>? = readings.lines(texts) // null overall when nothing fetched
val wanted: Boolean = JapaneseReadings.wanted(texts) // companion: kana + han present?

// The title/artist cleanup every catalogue provider searches with.
val cleaned = TrackNameCleaner.clean(title, artist) // Cleaned(title, artist)
```

## Custom providers

```kotlin
val mine = object : LyricsProvider {
    override val id = "mine"
    override suspend fun lyrics(query: LyricsQuery): Lyrics? =
        myApi.lyrics(query.title, query.artist, query.durationMs)
}

val service = LyricsService(
    config = {
        LyricsConfig(
            sources = listOf(SourceToggle("mine"), SourceToggle(LyricsSources.LRCLIB)),
            customProviders = listOf(mine),
        )
    },
    http = Http(client),
)
```

Custom ids join normal ordering/enabling, appear in `everySource`, and can
be a `chosenSourceId`. An id in `sources` with no matching provider in
`customProviders` is ignored.

## Captions

```kotlin
interface CaptionProvider {
    suspend fun captions(videoId: String, durationMs: Long): Lyrics?
}
```

Wire an implementation into the `LyricsService` constructor to enable the
`youtube_captions` source (still gated by `isYouTubeId`). `:youtube`
supplies `YoutubeCaptions` for this slot.

## Shared HTTP (`:net`)

`Http(client)` wraps your `OkHttpClient` (same pool, DNS and interceptors).
It offers two bounded helpers sharing spacing, retry and coalescing:
`suspend fun text(url, headers = emptyMap(), limit = 1_048_576)` for text
bodies and `suspend fun bytes(...)` for binary ones (cover images);
`text()` decodes from `bytes()`. Non-success statuses throw typed
`HttpException(code, url, retryAfterMs)` (an `IOException` subtype).
Polite-rate hosts are spaced per host (configurable via the `spacingMs`
constructor map; defaults: MusicBrainz 1100ms, iTunes 3100ms).
