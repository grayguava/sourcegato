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

- `:links`: Apple Music links now resolve directly (iTunes lookup, page title, then slug search) before the UniTune fallback.

### Internal

- Gradle 9.9.4, Android Gradle Plugin 9.5.3, Kotlin 2.5.0.

> [!IMPORTANT]
> Non-Apple, non-Deezer links still resolve through UniTune, whose hosted API currently times out (about 60 seconds, then no match). Apple Music links now bypass it and resolve directly.

**Commit**:
```
<commit>
```

**Full Changelog**: https://github.com/grayguava/sourcegato/compare/<previous>...<tag>
