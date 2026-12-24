# Sourcegato

[![CI](https://shieldcn.dev/github/grayguava/sourcegato/ci.svg?variant=secondary&split=true)](https://github.com/grayguava/sourcegato/actions)
[![License](https://shieldcn.dev/github/grayguava/sourcegato/license.svg?variant=secondary&split=true)](https://github.com/grayguava/sourcegato/blob/main/LICENSE)
[![JitPack](https://shieldcn.dev/github/grayguava/sourcegato/release.svg?variant=secondary&split=true)](https://jitpack.io/#com.github.grayguava.sourcegato/sourcegato)

One-stop provider layer for FOSS music streaming apps: lyrics, artwork, artist
images, song info, streams, and more, behind sourcegato-owned models and
interfaces. The client never talks to a provider directly, even when an
upstream library sits behind the boundary as a dependency. YouTube and
YouTube Music are the priority today; other providers can join or leave
over time without breaking the contracts.

Built for [Legato](https://github.com/grayguava/legato) first and usable standalone by any music client. Modules
are consumed separately: depend on exactly the modules you use, with no
aggregator artifact.

| Module | What |
|---|---|
| `:api` | Contracts and models. Pure Kotlin/JVM, no Android deps. |
| `:net` | `Http`, wrapping the host app's own injected `OkHttpClient`. |
| `:lyrics` | Synced/plain lyrics from nine sources, with vetting and cross-source timing correction. |
| `:songinfo` | Credits and metadata from Apple Music and MusicBrainz, with per-field source ids. |
| `:artwork` | Album covers, artist photos, and playback art, with per-result source ids. |
| `:youtube` | YouTube/YouTube Music browse and streams (search, pages, account, audio/video resolution). |
| `:links` | Shared song links (Deezer, UniTune) resolved to title/artist. |
| `:addons` | User-configured HTTP audio addons (manifest/search/stream clients). |

## Supported sources

| Module | Supported sources |
|---|---|
| Lyrics | lrc.red; Paxsenix (Apple Music); LRCLIB; LyricsPlus; Better Lyrics; SimpMusic; KuGou; NetEase; Unison; YouTube captions (via `:youtube`) |
| Song info | Apple Music (iTunes Search API); MusicBrainz; YouTube Music (via `:youtube`) |
| Artwork | Apple Music; Deezer; Cover Art Archive (through MusicBrainz); YouTube Music (via `:youtube`) |
| YouTube | YouTube Music browse, audio/video streams, captions |
| Links | Deezer; UniTune |
| Addons | BitChord-protocol addon servers (user-configured) |

## Quick start

Add JitPack, then depend on the modules you use. `:api` and `:net` arrive
transitively. Setup and API details live in the guides below.

```kotlin
repositories {
    google()
    mavenCentral()
    maven("https://jitpack.io")
}

implementation("com.github.grayguava.sourcegato:lyrics:0.15.0")
implementation("com.github.grayguava.sourcegato:songinfo:0.15.0")
implementation("com.github.grayguava.sourcegato:artwork:0.15.0")
implementation("com.github.grayguava.sourcegato:youtube:0.15.0")
implementation("com.github.grayguava.sourcegato:links:0.15.0")
implementation("com.github.grayguava.sourcegato:addons:0.15.0")
```

## Documentation

- [Lyrics guide](docs/lyrics.md): config, source ids, lookup APIs, models,
  helpers, custom providers, captions.
- [Songinfo guide](docs/songinfo.md): credits and metadata lookup, merged
  fields, and which provider supplied each field.
- [Artwork guide](docs/artwork.md): cover lookup, artist photos, `artworkAt`
  sizing, playback art, custom providers.
- [Browse and streams guide](docs/browse.md): `Track`, browse surfaces,
  stream resolution and routing, wiring `:youtube`.
- [Links guide](docs/links.md): shared song links resolved via Deezer/UniTune.
- [Addons guide](docs/addons.md): user-configured HTTP audio addons, supplied clients.
- [Building and publishing](docs/building.md): requirements, tests,
  JitPack release process, module rules.
- [Changelog](CHANGELOG.md) · [Third-party notices](THIRD_PARTY_NOTICES.md)

## What this is not

- Not a player or playback engine; no queue, downloads UI or persistence.
- Not a UI toolkit.
- Not a networking framework: one injected HTTP client.
- Not an everything-in-one artifact: modules are consumed separately.

## License

[![GNU GPLv3 Image](https://www.gnu.org/graphics/gplv3-127x51.png)](https://www.gnu.org/licenses/gpl-3.0.en.html)

Provider services are accessed over their public web endpoints at runtime;
see [Third party notices](THIRD_PARTY_NOTICES.md). No affiliation with, or
endorsement by, any provider.

## Disclaimer

sourcegato is an independent open-source project. It is not affiliated
with, endorsed by, or sponsored by any service it names. All service
names and trademarks belong to their respective owners. Users are
responsible for complying with applicable terms of service and law.
