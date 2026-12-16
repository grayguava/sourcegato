<!--
This file is the draft of the next release, not a blank form. Add a line as
work lands, in consumer language (see "Release notes" in docs/building.md).
The draft-release workflow copies this file into the draft GitHub release,
replacing <commit>, <previous> and <tag>. After a release is published,
reset this file to the empty skeleton before new work lands.
Sections with nothing to say are deleted, not left empty.
-->

Platform contracts for the youtube phase: `Track`, browse, and audio/video stream surfaces in `:api`, with routing by source id. Implementations follow in the next slices.

### Added

- `:api`: `Track` plus `browse`/`audio`/`video` packages (`BrowseProvider`, `AudioSource`, `VideoSource`, `StreamInfo`, `StreamRouter`). Every result carries its platform's stable source id; continuations are opaque.

**Commit**:
```
<commit>
```

**Full Changelog**: https://github.com/grayguava/sourcegato/compare/<previous>...<tag>
