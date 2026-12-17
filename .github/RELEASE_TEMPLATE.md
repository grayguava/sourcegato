<!--
This file is the draft of the next release, not a blank form. Add the line as
work lands, in developer language (see "Release notes" in docs/building.md).
The draft-release workflow copies this file into the draft GitHub release,
replacing <commit>, <previous> and <tag>. After a release is published,
reset this file to this empty skeleton before new work lands.
Sections with nothing to say are deleted, not left empty.
-->

## What's new

### Highlights

- `:youtube` playback is correct for generic consumers: full `StreamInfo` (headers, expiry, length, loudness), resolver throws only `SourceException`, `StreamResolver.create` wires InnerTubeX/PoToken internally.
- `:api` browse gaps closed additively: `homePage`, `shelfItems`, `trackMenu`, playlist subtitle/thumbnail.
- `:net`: retry defaults on (2 attempts), identical concurrent GETs coalesce.

### Features

- `:api`: `BrowseProvider.homePage()`, `shelfItems(browseId, params)`, `trackMenu(track)` with non-breaking defaults; `PlaylistPage.subtitle`/`thumbnailUrl`; `TrackMenu`.
- `:youtube`: `StreamResolver.resolveStream`; `StreamResolver.create(http, innertube, context, logger)` factory; `urlExpiresAtMs`/`urlContentLength`.

### Fixes

- `:youtube`: `StreamInfo` now carries headers/expiry/contentLength/loudnessDb/codec (was url/mime/bitrate only, with a silent kbps=0 fallback on served-map miss).
- `:youtube`: resolver public surface throws only `SourceException`; mapping moved in from the facade.
- `:net`: spacing stamp no longer lands 1ms short of the polite gap.

### Improvements

- `:net`: `maxAttempts` default 2 (was 1); identical concurrent GETs coalesce onto one fetch.

### Docs

- Browse guide wiring snippet fixed (undefined variable, missing InnerTubeX/PoToken assembly now shown via `create`).

### Internal

**Commit**:
```
<commit>
```

**Full Changelog**: https://github.com/grayguava/sourcegato/compare/<previous>...<tag>
