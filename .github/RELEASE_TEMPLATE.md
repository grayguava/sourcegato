<!--
This file is the draft of the next release, not a blank form. Add a line as
work lands, in consumer language (see "Release notes" in docs/building.md).
The draft-release workflow copies this file into the draft GitHub release,
replacing <commit>, <previous> and <tag>. After a release is published,
reset this file to the empty skeleton before new work lands.
Sections with nothing to say are deleted, not left empty.
-->

Spacing for polite-rate catalogues now lives in `Http`, so every caller sharing one instance is covered by one timer.

### Changed

- `:net`: `Http` spaces request starts per host (musicbrainz.org at least 1100ms apart, itunes.apple.com at least 3100ms; all other hosts unspaced), so a host app's own lookups to those catalogues can share the same instance as the bundled providers without bursting past the shops' limits.

**Commit**:
```
<commit>
```

**Full Changelog**: https://github.com/grayguava/sourcegato/compare/<previous>...<tag>
