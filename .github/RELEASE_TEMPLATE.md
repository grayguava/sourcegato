<!--
This file is the draft of the next release, not a blank form. Add a line as
work lands, in consumer language (see "Release notes" in docs/building.md).
The draft-release workflow copies this file into the draft GitHub release,
replacing <commit>, <previous> and <tag>. After a release is published,
reset this file to the empty skeleton before new work lands.
Sections with nothing to say are deleted, not left empty.
-->

Typed HTTP errors and a configurable spacing map in `:net`, plus two `:artwork` contract cleanups.

### Added

- `:net`: non-success statuses now throw typed `HttpException(code, url, retryAfterMs)` (an `IOException` subtype) with `Retry-After` parsed, so callers can tell rate-limited from gone without parsing messages. The per-host spacing map is a constructor parameter (defaults: MusicBrainz 1100ms, iTunes 3100ms).

### Changed

- `:artwork`: `ArtistArtProvider.cached()` is now on the interface (default null), so `CoverService.cachedArtistArt` no longer casts to the concrete Apple provider and custom providers report their own session answers.
- `:artwork`: `CoverRequest.existingUrl` removed (no bundled provider read it), along with the matching `coverFor(...)` convenience parameter. Migrate by dropping the argument.

**Commit**:
```
<commit>
```

**Full Changelog**: https://github.com/grayguava/sourcegato/compare/<previous>...<tag>
