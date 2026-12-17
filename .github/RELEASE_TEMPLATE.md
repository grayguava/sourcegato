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

- One generic feed primitive: `feed`/`moreFeed` page any shelf-shaped browse id; the app composes and orders.
- `shelfItems` paging is no longer a dead end (`moreShelfItems`), and playlist pages expose `owned`/`privacy`.

### Features

- `:api`: `BrowseProvider.feed(browseId, params)`, `moreFeed(continuation)`, `moreShelfItems(continuation)` (non-breaking `Unsupported` defaults); `PlaylistPage.owned`/`privacy`; `VideoSource.videoPair` (default `Unsupported`); `StreamInfo.heightPx`/`widthPx`/`fps`.
- `:youtube`: `YoutubeBrowse.feed`/`moreFeed` with home fallback parsing, `charts(country)` convenience, `moreHome` accepting `feed:` and legacy `home:` tokens; muxed video ladder (`videoStream` ranks progressive formats by resolution/codec, dedicated probe, NewPipe fallback); `StreamResolver.resolveVideoStream`; `CookieStore` durable backing.

### Fixes

- `:youtube`: `shelfItems` continuation now has a consuming method (`moreShelfItems`).

### Improvements

- `:youtube`: `home()`/`homePage()` delegate to `feed("FEmusic_home")`; one paging implementation instead of two.
- `:artwork`: `everySource` emits in completion order (concurrent) instead of sequentially in config order.

### Docs

### Internal

**Commit**:
```
<commit>
```

**Full Changelog**: https://github.com/grayguava/sourcegato/compare/<previous>...<tag>
