<!--
This file is the draft of the next release, not a blank form. Add a line as
work lands, in consumer language (see "Release notes" in docs/building.md).
The draft-release workflow copies this file into the draft GitHub release,
replacing <commit>, <previous> and <tag>. After a release is published,
reset this file to the empty skeleton before new work lands.
Sections with nothing to say are deleted, not left empty.
-->

New `:youtube` module: Innertube parsing (browse pages, captions, watch-page credits) behind the `api` models. Fetching and streams follow in the next slices.

```kotlin
implementation("com.github.grayguava.sourcegato:youtube:0.7.0")
```

### Added

- `:youtube`: `InnertubeParser`, `Captions`, and `WatchPage` — pure payload-to-model parsing for search/home/artist/playlist/library pages, caption bodies, and song credits. `spreadWords` moved to `api/lyrics` so caption parsing shares it without an impl-module dependency.

### Changed

- `:api`: `HomeShelf.personal` and `UserPlaylist.subtitle` added; `UserPlaylist` simplified (derived `browseId`).

**Commit**:
```
<commit>
```

**Full Changelog**: https://github.com/grayguava/sourcegato/compare/<previous>...<tag>
