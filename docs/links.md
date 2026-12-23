# Links guide

Song links from other services, read for the title and artist they name,
so your app can find the same song in its own catalogue. Package roots:
`com.grayguava.sourcegato.api.links` (the resolved-link model) and
`com.grayguava.sourcegato.links` (the client). `:links` is a pure
Kotlin/JVM module over the shared `net.Http`.

This module answers one question — "what song is this link?" — it does
not play, download or convert anything. Typical uses: paste detection
in a search box, handling a shared-music-link intent, or enriching a
message that contains a link.

## Dependency

```kotlin
repositories {
    google()
    mavenCentral()
    maven("https://jitpack.io")
}

implementation("com.github.grayguava.sourcegato:links:0.14.1")
```

`:api` and `:net` arrive transitively through `:links`.

## Finding a link in text

`linkIn` extracts the first recognisable music-services URL from
arbitrary text (a share message, clipboard contents, chat text):

```kotlin
val links = MusicLinks(http) // userAgent defaults to sourcegato's

val url = links.linkIn(sharedText)      // String?, first match only
val song: ResolvedLink? = url?.let { links.resolve(it) }
```

Recognised hosts: Apple Music (`music.apple.com`, `itunes.apple.com`),
Deezer (`deezer.com`, `deezer.page.link`, `link.deezer.com`), Tidal,
Amazon Music (any `music.amazon.*` host), SoundCloud, the
song.link/album.link family (including odesli.co and unitune.art),
Pandora and Napster. A leading `www.` is ignored. Anything else —
including YouTube links — answers null.

## Resolving a link

`resolve(url)` returns `ResolvedLink(title, artist)`, or null. It tries
the following sources in order and falls through on any failure
(cancellation aside):

1. **Deezer** — Deezer track URLs are read from Deezer's own catalogue
   (`deezer.com/track/<id>`, with or without a locale prefix).
2. **Apple Music direct** — Apple links never need a third party:
   - iTunes lookup by the song id (the `i` query parameter, else the
     trailing numeric path segment) in the link's storefront;
   - failing that, the page's `og:title` ("<title> by <artist> on Apple
     Music"), fetched as a desktop browser;
   - failing that, an iTunes search for the URL slug, accepted only on
     an exact normalized-title match — this rescues links whose id has
     gone stale while the slug stayed correct.
3. **UniTune** — everything else goes to the UniTune conversion API,
   which answers with the entity the link named.

Mind the latency profile: Deezer and Apple steps are single quick
requests, but UniTune is a third-party hosted API that can be slow to
wake (tens of seconds) or unreachable entirely, in which case links
that need it answer null after that wait. Do resolution off the main
thread with a loading state, and treat null as "unknown song", never as
an error worth surfacing raw.

## The Deezer client on its own

`Deezer` is a small reusable client for Deezer's public catalogue (no
key needed), independent of link resolution:

```kotlin
val deezer = Deezer(http)
val found: List<DeezerTrack> = deezer.search("daft punk harder better", limit = 5)
val one: DeezerTrack? = deezer.track(found.first().id)
```

`DeezerTrack` carries `id`, `title`, `artist`, `durationS`, `isrc` and
`coverUrl` (the 1000px `cover_xl` when the catalogue states one).
Search answers an empty list and single-track lookups answer null when
Deezer cannot be asked, returns an error object, or does not know the
song — failures never throw out of these calls (cancellation aside).

## Spotify playlist import

`Spotify` reads a public Spotify playlist anonymously — no account, no
stored credentials — and returns its title, cover and track metadata:

```kotlin
val spotify = Spotify(http)
val playlist: ImportedPlaylist? = spotify.playlist(
    "https://open.spotify.com/playlist/1bHbbsIRcTrRQpzbE44QvP?si=...",
)
// also accepts a bare 22-char id and spotify:playlist:<id> URIs
playlist?.title       // "songs"
playlist?.coverUrl    // largest coverArt source, when stated
playlist?.totalTracks // source-stated count; may exceed tracks.size
playlist?.tracks      // ImportedTrack(title, artist, durationS)
```

How it reads the playlist: the embed page first (its embedded JSON
carries the first 100 tracks, cover and durations), then the web
player's own Pathfinder query with the anonymous session token the
embed page itself hands out, paging to the full count. A paging failure
keeps the embed tracks already read; total failure answers null
(cancellation aside).

Resolving those tracks to your own catalogue (search + matching +
language preference) and building the import UI are your app's work —
`:links` stays metadata-only, same boundary as `Deezer`.

## Apple Music playlist import

`ApplePlaylists` reads a public Apple Music playlist the same way:
title, cover and track metadata, anonymously, no account:

```kotlin
val apple = ApplePlaylists(http)
val playlist: ImportedPlaylist? = apple.playlist(
    "https://music.apple.com/in/playlist/future-hits/pl.a0214a4b459d4f79a991d1151e6f211f",
)
// bare pl.… ids work too (fetched from the US storefront)
```

It fetches the playlist page as given (contents are storefront-local)
and parses the embedded server data: header title and artwork template
(sized to 600×600), then the track lockups in order. The page embeds
its first tracks server-side (100 observed) — longer playlists return
the embedded prefix. The public iTunes lookup does not serve editorial
playlists, so unlike single-song resolution there is no lookup shortcut
here; when the page stops serving the shape, the import answers null.

Fragility note: the embed JSON shape and the hardcoded Pathfinder
persisted-query hash are Spotify web-player internals. When they
rotate, paging degrades to the first 100 tracks first, then the embed
parse fails to null. Fixture tests pin the current shape.

## Tidal playlist import

`TidalPlaylists` reads a public Tidal playlist the same way, from the
embed player page (`embed.tidal.com/playlists/<uuid>`) the main site's
oEmbed points at:

```kotlin
val tidal = TidalPlaylists(http)
val playlist: ImportedPlaylist? = tidal.playlist(
    "https://tidal.com/playlist/2a943025-3673-4599-b62b-12c9614c0c05",
)
// bare UUIDs and embed URLs work too
```

Same model, same rules: title and largest cover from the header,
tracks in order with `m:ss` durations converted to seconds. The embed
renders its first tracks server-side (50 observed). The main
`tidal.com/playlist/<uuid>` page itself is only a shell (title/cover in
`og:` tags), so tracks always come from the embed; the shell is only
read, best-effort, for its stated `numTracks` total. Unlike Spotify,
there is no anonymous paging past the prefix: the rest sits behind
TIDAL's own app token, and borrowing the web player's token (e.g.
harvesting it PoToken-style from a WebView) is deliberately not done —
it impersonates TIDAL's first-party client. A consumer with its own
TIDAL developer credential can page through the official API itself.

Every importer also reports `ImportedPlaylist.totalTracks` — the
source's stated count, when it states one (Spotify Pathfinder's
`totalCount`, Apple's header line, TIDAL's JSON-LD `numTracks`). When
it exceeds `tracks.size`, only the embedded prefix was readable; Apple
and TIDAL expose no anonymous paging past it (Apple's amp API needs a
MusicKit token), so the count is how truncation stays visible instead
of silent. Apple covers are templated at 1200px.

## Limits

- Resolution is title/artist only. There is no ISRC, duration or album
  in `ResolvedLink`; if your matching needs more, resolve identity
  through your own catalogue search afterwards (that is how the Apple
  slug search stays honest about near-misses). (`ImportedTrack` does
  carry `durationS` when the source states it.)
- A FLAC-looking answer from a third-party service proves nothing about
  the upstream master. `:links` reports identity, not audio quality.
