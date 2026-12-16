<!--
This file is the draft of the next release, not a blank form. Add a line as
work lands, in consumer language (see "Release notes" in docs/building.md).
The draft-release workflow copies this file into the draft GitHub release,
replacing <commit>, <previous> and <tag>. After a release is published,
reset this file to the empty skeleton before new work lands.
Sections with nothing to say are deleted, not left empty.
-->

New `:youtube` module: YouTube/YouTube Music browse and streams behind `api`, with NewPipe bundled stripped into the AAR.

```kotlin
implementation("com.github.grayguava.sourcegato:youtube:0.6.0")
```

### Added

- `:api`: platform contracts (`Track`, `browse`, `audio`, `video`, `StreamRouter`).
- `:youtube`: Innertube parsing, client and browse (`YoutubeBrowse`), and stream resolution (`YoutubeStreams`: player-client walk, InnerTubeX alternation, NewPipe failsafe). NewPipeExtractor is bundled stripped (vendored patched `Utils`); no second artifact.

**Commit**:
```
<commit>
```

**Full Changelog**: https://github.com/grayguava/sourcegato/compare/<previous>...<tag>
