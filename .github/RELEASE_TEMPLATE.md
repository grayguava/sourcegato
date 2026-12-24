<!--
This file is the draft of the next release, not a blank form. Add the line as
work lands, in developer language (see "Release notes" in docs/building.md).
The draft-release workflow copies this file into the draft GitHub release,
replacing <commit>, <previous> and <tag>. After a release is published,
reset this file to this empty skeleton before new work lands.
Sections with nothing to say are deleted, not left empty.
-->

## What's new

### Features

- `:artwork`: `AnimatedCovers` now caches per source (hits to an optional `cacheFile`, misses in memory), `AnimatedCover.posterUrl` from the clip's preview frame, and shared `AppleCover`/`AppleWebToken` injection across `CoverService` and `AnimatedCovers` so the strict iTunes match runs once per song.

**Commit**:
```
<commit>
```

**Full Changelog**: https://github.com/grayguava/sourcegato/compare/<previous>...<tag>
