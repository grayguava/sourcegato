# sourcegato

[![JitPack](https://jitpack.io/v/grayguava/sourcegato.svg)](https://jitpack.io/#com.github.grayguava.sourcegato/sourcegato)

Reusable Android/Kotlin library that sits between a music client and the
providers that supply music data. The client talks to sourcegato-owned
models and interfaces, never to a provider directly.

Built for Legato first and usable standalone by any music client. Modules
are consumed separately: depend on exactly the modules you use, with no
aggregator artifact.

| Module | What |
|---|---|
| `:api` | Contracts and models. Pure Kotlin/JVM, no Android deps. |
| `:net` | `Http`, wrapping the host app's own injected `OkHttpClient`. |
| `:lyrics` | Synced/plain lyrics from nine sources, with vetting and cross-source timing correction. |
| `:songinfo` | Credits and metadata from Apple Music and MusicBrainz, with per-field source ids. |

## Supported sources

One dropdown per module. Planned modules are marked as planned, and the
YouTube-backed slots in the shipped lyrics and songinfo APIs light up
when the youtube module lands.

<details>
<summary>Lyrics</summary>

- lrc.red
- Paxsenix (Apple Music)
- LRCLIB
- LyricsPlus
- Better Lyrics
- SimpMusic
- KuGou
- NetEase
- Unison
- YouTube captions (planned)

</details>

<details>
<summary>Song info</summary>

- Apple Music (iTunes Search API)
- MusicBrainz
- YouTube Music (planned)

</details>

<details>
<summary>Artwork (planned)</summary>

- Apple
- Deezer
- Cover Art Archive
- YouTube Music

</details>

<details>
<summary>YouTube (planned)</summary>

- YouTube
- YouTube Music

</details>

## Lyrics

Add JitPack to your repositories, then depend on `:lyrics`. `:api` and
`:net` arrive transitively, so consumers normally add nothing else:

```kotlin
repositories {
    google()
    mavenCentral()
    maven("https://jitpack.io")
}

implementation("com.github.grayguava.sourcegato:lyrics:0.1.1")
```

Requirements: Android `minSdk 26`, compileSdk 37 or later (an OkHttp 5.5
requirement), Kotlin, and an `OkHttpClient` of your own to inject. Share
the client your player already uses instead of letting the library build a
second pool.

Create one service per process, inject your shared client, and set your
source order in the config:

```kotlin
val service = LyricsService(
    config = LyricsConfig(
        // Your order is the priority order; switch any source off here.
        sources = listOf(
            SourceToggle(LyricsSources.LRC_RED),
            SourceToggle(LyricsSources.LRCLIB),
            SourceToggle(LyricsSources.KUGOU, enabled = false),
        ),
        preferWordSynced = true, // keep looking past line-synced answers, or not
    ),
    http = Http(sharedOkHttpClient), // your client, never a second pool
    // logger = ...,            // optional SourceLogger sink
    // captionProvider = ...,   // optional; wired by the future youtube module
)

val lyrics: Lyrics? = service.lyricsFor(videoId, title, artist, durationMs)

// Best-so-far, then better ones as slow sources land (plain -> line -> word sync):
service.lyricsUpdates(videoId, title, artist, durationMs).collect { update -> /* show */ }

// Every source's answer, for a source-picker UI; a per-song pick is stored
// by the app and passed back as chosenSourceId.
service.everySource(videoId, title, artist, durationMs).collect { (sourceId, result) -> }

val stored = lyrics?.let(LyricsJson::encode) // unknown-key tolerant on decode
```

Answers are `Lyrics.Synced` (timed lines, per-word timing where the source
has it, duet voices, backing vocals, song parts, cross-source auto-offset)
or `Lyrics.Plain`. Bundled sources, in default order: lrc.red, Paxsenix
(Apple Music), LRCLIB, LyricsPlus, Better Lyrics, SimpMusic, KuGou,
NetEase, Unison. Video-id-based sources (SimpMusic, Unison, captions) are
skipped for `local:` ids. Helpers ship too: `LrcParser`, `Romanizer`,
`JapaneseReadings`, `instrumentalGaps`, `activeIndex`, `TrackNameCleaner`.

## Documentation

- [Lyrics guide](docs/lyrics.md): config, source ids, lookup APIs, models,
  helpers, custom providers, captions.
- [Songinfo guide](docs/songinfo.md): credits and metadata lookup, merged
  fields, and which provider supplied each field.
- [Building and publishing](docs/building.md): requirements, tests,
  JitPack release process, module rules.
- [Changelog](CHANGELOG.md) · [Third-party notices](THIRD_PARTY_NOTICES.md)

Status: `0.1.1` in preparation (adds `:songinfo`); `0.1.0` published on
JitPack with lyrics only.

## What this is not

- Not a player or playback engine; no queue, downloads UI or persistence.
- Not a UI toolkit.
- Not a networking framework: one injected HTTP client.
- Not an everything-in-one artifact: modules are consumed separately.

## License

[![GNU GPLv3 Image](https://www.gnu.org/graphics/gplv3-127x51.png)](https://www.gnu.org/licenses/gpl-3.0.en.html)

GPL-3.0 (see [LICENSE](LICENSE)). That is forced by the future `youtube` module's
NewPipeExtractor link, and it means sourcegato cannot be used in
closed-source apps. Provider services are accessed over their public web
endpoints at runtime; see [Third party notices](THIRD_PARTY_NOTICES.md). No affiliation with, or
endorsement by, any provider.
