<!--
This file is the draft of the next release, not a blank form. Add a line as
work lands, in consumer language (see "Release notes" in docs/building.md).
The draft-release workflow copies this file into the draft GitHub release,
replacing <commit>, <previous> and <tag>. After a release is published,
reset this file to the empty skeleton before new work lands.
Sections with nothing to say are deleted, not left empty.
-->

Adds `:artwork`: album covers, artist photos, and playback art, with a stable source id on every result. Artist header art is reachable through `CoverService` (bundled Apple art by default).

```kotlin
implementation("com.github.grayguava.sourcegato:artwork:0.3.0")
```

### Added

- `:artwork`: `CoverService` over Apple Music, Deezer, and the Cover Art Archive (through MusicBrainz), with consumer-owned source order and a per-source cache. The YouTube Music slot stands in the order as the "keep your own cover" marker until the youtube platform module fills it. `CoverService.artistArt()` / `cachedArtistArt()` expose Apple header art (hero photo or looping clip, with its background colour) through an `artistArtProvider` slot. The day-pinned photo store, `PlaybackArtwork`, and `artworkAt` host sizing ship alongside.

### Changed

- `:net`: per-host request spacing (musicbrainz.org at least 1100ms apart, itunes.apple.com at least 3100ms) now also covers artwork lookups, since the artwork providers share the same `Http` instance.

**Commit**:
```
<commit>
```

**Full Changelog**: https://github.com/grayguava/sourcegato/compare/<previous>...<tag>
