<!--
This file is the draft of the next release, not a blank form. Add a line as
work lands, in consumer language (see "Release notes" in docs/building.md).
The draft-release workflow copies this file into the draft GitHub release,
replacing <commit>, <previous> and <tag>. After a release is published,
reset this file to the empty skeleton before new work lands.
Sections with nothing to say are deleted, not left empty.
-->

YouTube browse is live: `Innertube` client + `YoutubeBrowse` implementing the `api/browse` surface (search, home, artist/playlist pages, account). Streams follow.

```kotlin
implementation("com.github.grayguava.sourcegato:youtube:0.8.0")
```

### Added

- `:youtube`: `YoutubeBrowse` (`BrowseProvider`) over the `Innertube` instance client. Continuations are opaque and kind-namespaced. Failures surface as typed `SourceException`/`SourceError`.

**Commit**:
```
<commit>
```

**Full Changelog**: https://github.com/grayguava/sourcegato/compare/<previous>...<tag>
