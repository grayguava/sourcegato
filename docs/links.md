# Links guide

Song links from other services, read for the title and artist they name.
Package roots: `com.grayguava.sourcegato.api.links` (the resolved-link
model) and `com.grayguava.sourcegato.links` (the client). `:links` is a
pure Kotlin/JVM module over the shared `net.Http`.

## Dependency

```kotlin
repositories {
    google()
    mavenCentral()
    maven("https://jitpack.io")
}

implementation("com.github.grayguava.sourcegato:links:0.12.0")
```

`:api` and `:net` arrive transitively through `:links`.

## Usage

```kotlin
val links = MusicLinks(http) // userAgent defaults to sourcegato's

val url = links.linkIn(sharedText)      // first recognisable music link, or null
val song: ResolvedLink? = url?.let { links.resolve(it) }
```

`linkIn` accepts Apple Music, Deezer, Tidal, Amazon Music, SoundCloud,
song.link/album.link and other universal-link hosts, Pandora and Napster.
`resolve` tries, in order: Deezer track URLs from Deezer's own
catalogue, Apple Music links resolved directly from Apple (iTunes
lookup, then the page title, then a slug-matched search), and UniTune
for everything else. Any failure falls through to the next step and
answers null. UniTune is a third-party hosted API; while it is
unreachable or timing out, links that need it answer null.

The Deezer client is usable on its own:

```kotlin
val deezer = Deezer(http)
val found: List<DeezerTrack> = deezer.search("daft punk harder better", limit = 5)
val one: DeezerTrack? = deezer.track(found.first().id) // id, title, artist, durationS, isrc, coverUrl
```

Search answers empty and single-track lookups answer null when Deezer
cannot be asked or does not know the song.
