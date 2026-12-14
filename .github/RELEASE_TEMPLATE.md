<!--
This file is the draft of the next release, not a blank form. Add a line as
work lands, in consumer language (see "Release notes" in docs/building.md).
The draft-release workflow copies this file into the draft GitHub release,
replacing <commit>, <previous> and <tag>. After a release is published,
reset this file to the empty skeleton before new work lands.
Sections with nothing to say are deleted, not left empty.
-->

Adds `:songinfo` (credits and metadata from Apple Music and MusicBrainz), and gives every `:lyrics` result a stable `sourceId` alongside its display name.

```kotlin
implementation("com.github.grayguava.sourcegato:songinfo:0.1.1")
```

### Added

- `:songinfo`: credits and metadata behind `SongInfoService`, with per-field stable source ids on `SongInfo` (`albumSourceId`, `releaseDateSourceId`, `playsSourceId`, `creditsSourceId`, `lengthSourceId`) and failed providers listed by id in `SongInfo.failed`. YouTube credits arrive with the future youtube platform module behind the same provider interface, as `youtubeProvider`.

### Changed

- `:lyrics`: `Lyrics` results now carry a stable `sourceId` alongside the display `source` string, stamped by the service with the id it asked. Serialized lyrics gain the field; older stored lyrics still decode, with the mapped default filling it in.

### Internal

- `:lyrics`: repo builds now compile against SDK 37 by default (an OkHttp 5.5 Android artifact requirement). JitPack publishing still passes compileSdk 36, so the published artifact is unchanged.

**Commit**:
```
<commit>
```

**Full Changelog**: https://github.com/grayguava/sourcegato/compare/<previous>...<tag>
