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

- `:links`: public Spotify playlist import (`Spotify.playlist`) — title, cover and track metadata read anonymously via the embed page and Pathfinder paging. New `ImportedPlaylist`/`ImportedTrack` models in `:api/links`.
- `:links`: Apple Music playlist import (`ApplePlaylists.playlist`) — title, cover and track metadata from the playlist page's embedded server data, same models.

**Commit**:
```
<commit>
```

**Full Changelog**: https://github.com/grayguava/sourcegato/compare/<previous>...<tag>
