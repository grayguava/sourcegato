# Addons guide

User-configured HTTP audio addons, spoken over the documented
[BitChord add-on protocol](https://bitchord.kushagrasingh.in/docs).
Package roots: `com.grayguava.sourcegato.api.addons` (models) and
`com.grayguava.sourcegato.addons` (clients). `:addons` is a pure
Kotlin/JVM module over the shared `net.Http`.

## What an addon is

An addon is an ordinary HTTPS server that exposes three JSON GET
endpoints:

- `GET /manifest.json` — who it is, what it can do, which quality
  options and switches it declares
- `GET /search?q=...` — catalogue rows matching a query
- `GET /stream/{id}` — a playable media URL (or DASH manifest) for one row

Nothing is installed and no addon code ever runs in your app. You hold a
list of addon base URLs the user pasted in, ask each server questions
over HTTP, and play the media URL it returns. sourcegato does not bundle
any addon server and ships no catalogue of its own: which servers exist
is entirely the user's configuration, like a radio preset list.

Start from the playback problem this solves: a track you already have
(for example from YouTube Music browse) may also exist as FLAC on an
addon server. The addon client finds and resolves that copy; your
player integration decides whether to use it.

## Dependency

```kotlin
repositories {
    google()
    mavenCentral()
    maven("https://jitpack.io")
}

implementation("com.github.grayguava.sourcegato:addons:0.15.0")
```

`:api` and `:net` arrive transitively through `:addons`.

## The split of responsibilities

`:addons` is the supply side only:

- It talks the wire protocol: manifest fetch/parse, quality-tier
  negotiation, search and stream calls, response caching, and typed
  failures.
- It fans a search out over your ordered source list and reports each
  source's candidates (or why it contributed nothing).
- It returns format metadata exactly as the addon **declared** it.

Your app keeps everything about trust and presentation:

- The settings UI and persistence: which URLs exist, their order,
  enablement, and per-source quality picks.
- Deciding a candidate is the same recording as the playing track
  (title/artist/album/duration matching).
- Verifying a stream really is lossless: probing its header bytes,
  reading the real bit depth/sample rate/duration, and choosing a
  decoder. A declared `flac` is a claim until the bytes agree.
- Honouring manifest switches such as `allowDownloads` and
  `checkValidLossless`, and any mid-song swap behaviour in your player.

BitChord and OpenTune draw the line in the same place.

## Quickstart

Build one shared `Http`, keep your source list wherever you persist it,
and construct a catalog from the current list:

```kotlin
val http = Http(sharedOkHttpClient)

var configs = listOf(
    AddonSourceConfig("https://addon.example"),
    AddonSourceConfig("https://other.example", pickedQuality = "lossless"),
)
var catalog = AddonCatalog(http, configs)
```

A config is just data: a base URL (paste the root or its
`manifest.json` URL; the client normalizes both), whether it is enabled,
and optionally the user's pick for the addon's `quality` setting.
Rebuilding the catalog with a new list is how edits, reordering and
removals take effect; call `catalog.evict(baseUrl)` when a source is
removed or edited to forget its cached answers.

## Testing a source

Call `probe` when the user adds a source (and whenever you want a health
check). It never throws:

```kotlin
when (val result = catalog.probe(config)) {
    is AddonProbeResult.Healthy ->
        showManifest(result.manifest) // name, resources, settings, switches
    is AddonProbeResult.Rejected ->
        showError("Not a usable addon: ${result.reason}")
    is AddonProbeResult.Unavailable ->
        showError("Could not reach it right now: ${result.reason}")
}
```

`Rejected` means the URL answered but is not a working addon (access
refused, or neither a manifest nor a search endpoint answers).
`Unavailable` means it could not be reached or is busy (timeout, 429,
5xx) and is worth asking again later.

A server that never published a manifest still works: the endpoints are
the addon, the manifest only describes it. When there is no usable
manifest, the client probes `/search` and synthesises one from the host
name, so `probe()` reports `Healthy` for manifestless servers too.
Search and stream also keep working when the manifest alone is briefly
unreachable.

## Searching and resolving

`searchAll` asks every enabled source in list order. One source being
down never blocks another: failures come back per source.

```kotlin
val outcomes = catalog.searchAll("title artist", AddonQualityTier.LOSSLESS)
for (outcome in outcomes) {
    if (outcome.error != null) {
        log("${outcome.config.baseUrl}: ${outcome.error}")
        continue
    }
    for (candidate in outcome.candidates) {
        // Pair the candidate with outcome.config before handing it to
        // your matcher: candidates do not carry their source.
    }
}
```

Once your matcher has chosen a candidate (and you know which config it
came from), resolve its stream:

```kotlin
val stream = catalog.stream(config, candidate.id, AddonQualityTier.LOSSLESS)
when {
    stream.error != null -> report(stream.error)
    stream.url != null -> play(stream.url)            // progressive file
    stream.manifestUrl != null -> playDash(stream.manifestUrl)
    else -> report("Addon returned nothing playable")
}
```

`stream` throws `AddonNotFoundException` when the addon no longer holds
that id, `AddonRejectedException` for refused/invalid answers and
`AddonUnavailableException` for transient failures. Refuse
`stream.format.encrypted` renditions unless your player can handle them.

If `/stream` has nothing playable, the catalog falls back to the
search row's own `streamURL` when the row published one. Packaged
answers (HLS/DASH) arrive as `stream.manifestUrl` with
`stream.transport`/`format.transport` set, not in `stream.url`.

## Quality tiers and manifest settings

Asking for a tier (`LOSSLESS`, `HIGH`, `LOW`) is translated into the
manifest's `quality` setting: your per-source pick when it matches a
declared option, otherwise the option whose value or label best matches
the tier, otherwise the first option. Every other declared setting is
sent with its manifest default. That is the whole negotiation — the
addon decides what the values mean.

Two manifest switches matter to app behaviour:

- `allowDownloads`: when false, use the addon for playback only, never
  for saved files.
- `checkValidLossless`: when true, the addon only wants to serve
  listeners whose output can actually carry lossless audio. The module
  exposes the flag; checking the connected output is the app's job.

## Declared metadata is not verification

`DeclaredFormat` (codec, sample rate, bit depth, kbps) is copied from
the addon's answer. `DeclaredFormat.isLossless` only reports whether
the *declared codec name* is a lossless one. Before labelling anything
lossless to the user, check the bytes yourself: probe the start of the
file, parse its real header metadata, and compare duration with the
recording you matched. Addons in the wild have been known to label
transcodes as FLAC.

## Limitations

- BitChord's hardware attestation (`bitchordAuth`) is not implemented.
  Addons requiring it answer like any refused source, which `probe()`
  reports as `Rejected`.
- The module makes no playback, download, matching or output decisions.
  It also does not execute addon code: addons are JSON over HTTPS, and
  manifest fields this guide does not model are ignored.
