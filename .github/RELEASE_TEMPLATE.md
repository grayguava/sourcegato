<!--
This file is the draft of the next release, not a blank form. Add a line as
work lands, in consumer language (see "Release notes" in docs/building.md).
The draft-release workflow copies this file into the draft GitHub release,
replacing <commit>, <previous> and <tag>. After a release is published,
reset this file to the empty skeleton before new work lands.
Sections with nothing to say are deleted, not left empty.
-->

YouTube streams are live: `YoutubeStreams` resolves audio/video behind `api/audio` + `api/video`, with NewPipe shipped stripped as its own artifact.

```kotlin
implementation("com.github.grayguava.sourcegato:youtube:0.9.0")
```

### Added

- `:youtube`: `YoutubeStreams` (`AudioSource`/`VideoSource`) over the resolver walk (player clients, InnerTubeX alternation, NewPipe failsafe, probed URLs), download ladder, and typed errors. NewPipeExtractor arrives as `youtube-newpipe` (Utils stripped, vendored patched copy in `:youtube`) so POMs resolve cleanly.

### Changed

- `:youtube`: resolver instance takes injected quality ceiling, loudness store, and stats callbacks; no app globals.

**Commit**:
```
<commit>
```

**Full Changelog**: https://github.com/grayguava/sourcegato/compare/<previous>...<tag>
