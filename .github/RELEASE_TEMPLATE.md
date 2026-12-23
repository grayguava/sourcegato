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

- `:net`: `Http.bytes(url, headers, limit)`, a binary twin of `text()` that shares spacing, retry and coalescing. `text()` now decodes from it.
- `:links`/`:api`: `ImportedPlaylist.totalTracks` holds the source's stated track count, so an import that only got an embedded prefix says so instead of looking complete. Apple playlist covers are now requested at 1200px.

> [!NOTE]
> TIDAL imports stop at 50 tracks. `totalTracks` is filled from the main page when available. Apple embeds complete lists. TIDAL's remaining tracks sit behind its token-gated API. To complete them a developer could mint a token the way the web player does (client-credentials grant, or harvesting it PoToken-style from a WebView) or supply their own TIDAL developer credential. We left both out: borrowing TIDAL's first-party token impersonates their client, and the maintainers are not willing to carry that takedown risk alone.

**Commit**:
```
<commit>
```

**Full Changelog**: https://github.com/grayguava/sourcegato/compare/<previous>...<tag>
