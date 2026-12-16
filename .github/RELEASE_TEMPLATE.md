<!--
This file is the draft of the next release, not a blank form. Add a line as
work lands, in consumer language (see "Release notes" in docs/building.md).
The draft-release workflow copies this file into the draft GitHub release,
replacing <commit>, <previous> and <tag>. After a release is published,
reset this file to the empty skeleton before new work lands.
Sections with nothing to say are deleted, not left empty.
-->

Live service config: change source order or enablement in settings and the next lookup sees it, caches retained. Song-info gains a consumer-owned order config.

### Added

- `:api`: `SongInfoConfig`, so song-info merge priority is consumer-owned like the other services (default order unchanged).

### Changed

- All services take `config: () -> XConfig`, queried on every lookup. Migrate: `config = LyricsConfig(...)` becomes `config = { LyricsConfig(...) }` (or `configValue = LyricsConfig(...)` to keep a frozen value).
- `:songinfo`: `SongInfoService` order/enablement is now first-class via `SongInfoConfig` instead of hardcoded.

**Commit**:
```
<commit>
```

**Full Changelog**: https://github.com/grayguava/sourcegato/compare/<previous>...<tag>
