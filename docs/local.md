# Local guide

Audio files on the device, read from MediaStore as `Track`s owned by
`LocalSources.LOCAL` (`"local"`). Package roots:
`com.grayguava.sourcegato.api.local` (id constant) and
`com.grayguava.sourcegato.local` (the library).

## Dependency

```kotlin
repositories {
    google()
    mavenCentral()
    maven("https://jitpack.io")
}

implementation("com.github.grayguava.sourcegato:local:0.10.0")
```

`:api` arrives transitively through `:local`.

## Usage

```kotlin
val library = LocalLibrary(context)

val tracks: List<Track> = library.tracks() // ordered by title, case-insensitive
val uri: Uri = library.uriFor(track)       // or library.contentUri(track.nativeId)
```

Rows map as follows: `nativeId` is the raw MediaStore id (so `Track.ref`
is `local:<id>`), a null or `"<unknown>"` artist reads as
`"Unknown artist"`, `durationText` is `m:ss` with unbounded minutes,
`albumName` is the album column, `albumId` stays null, and
`thumbnailUrl` is the album-art content Uri for the row's album id.

Reading the library needs the consumer's audio permission. A
`SecurityException` from the query propagates: permission prompts and
their UX stay the consumer's.
