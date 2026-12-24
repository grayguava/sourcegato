<!--
This file is the draft of the next release, not a blank form. Add the line as
work lands, in developer language (see "Release notes" in docs/building.md).
The draft-release workflow copies this file into the draft GitHub release,
replacing <commit>, <previous> and <tag>. After a release is published,
reset this file to this empty skeleton before new work lands.
Sections with nothing to say are deleted, not left empty.
-->

## What's new

### Fixes

- `:youtube`: stream engine labels now name the engine that served the track (`Innertube walk`, `InnerTubeX`, `NewPipe`, plus the authenticated upgrade candidate) instead of calling the walk and InnerTubeX alike "YouTube Music". The NewPipe fallback also reports `NewPipe` through the engine callback instead of overwriting it afterwards.

**Commit**:
```
<commit>
```

**Full Changelog**: https://github.com/grayguava/sourcegato/compare/<previous>...<tag>
