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

- `:net` absorbs polite-rate flakiness: one retry on 429/503 through the spacing timer, honoring `Retry-After`.
- `:youtube` ships complete: `po_token.html` and consumer rules inside the AAR, Ktor no longer forced on consumers.

### Features

- `:net`: `Http` gains `maxAttempts` (default 1, previous behavior). Set 2 to absorb MusicBrainz 503s in one place.

### Fixes

- `:youtube`: PoToken generation no longer depends on the consumer shipping `po_token.html` in its own assets.
- `:youtube`: minified consumers no longer need hand-written keep rules for NewPipe/Rhino/InnerTubeX/Ktor/protobuf; they ship in the AAR.

### Improvements

- `:youtube`: Ktor is implementation-only; no public signature leaks it, so it no longer lands on every consumer's classpath.

### Docs

- Browse guide shows the complete InnerTubeX/PoToken wiring.

### Internal

- `:net`: spacing stamp now guarantees the full gap (loop until due, +1ms for truncation).

**Commit**:
```
<commit>
```

**Full Changelog**: https://github.com/grayguava/sourcegato/compare/<previous>...<tag>
