<!--
This file is the draft of the next release, not a blank form. Add the line as
work lands, in developer language (see "Release notes" in docs/building.md).
The draft-release workflow copies this file into the draft GitHub release.
After a release is published, reset this file to this empty skeleton
before new work lands.
Sections with nothing to say are deleted, not left empty.
-->

## What's new

### Features

- `:artwork`: Apple animated covers now resolve through a scored amp-api catalogue search (no duration or album needed, compilations rejected), `AnimatedCovers` re-verifies every provider answer against the request before accepting it, and the on-disk cache keeps transport + poster. `TrackNameCleaner` also strips pipe suffixes.
- `:artwork`: artist headers gain the wide 16:9 clip (`ArtistArt.wideVideoUrl`) and an optional evidence-title guard against same-named wrong artists.

### Fixes

- `:artwork`: `AnimatedCovers` no longer takes an `appleCover` constructor argument; the shared strict-match instance is no longer needed there. `CoverService` still accepts it for stills.
