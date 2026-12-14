# Progress

## Status

- Modules in code: `api`, `net`, `lyrics`, `songinfo`.
- Published on JitPack: `0.1.0` (api, net, lyrics) only.
- `0.1.1` in repo (`version` file), not yet tagged or published. Ships
  `songinfo` plus the lyrics stable `sourceId` retrofit. Release CI mirrors
  Legato (`.github/workflows/draft-release.yml` drafts a release whenever
  `version` changes on main, notes copied from the rolling
  `.github/RELEASE_TEMPLATE.md`). The 0.1.1 bump predates that workflow, so
  its draft needs one manual run (`workflow_dispatch`) or a hand-made draft;
  publishing the draft creates the tag.
- Overall: roughly 40% by effort. Foundation, publishing pipeline, lyrics,
  and songinfo are done. Artwork and the platform modules are the rest.

## Remaining modules

1. `artwork`: covers, artist photos, playback artwork.
2. Platform modules, YouTube first (see design decision below).
3. Optional, undecided: `subsonic`, `local`. Not counted.

## Design decision: platform modules, not a streams module

Agreed 2026-12-14, not yet folded into `plan.md`:

- Surfaces live service-agnostic in `api` (`browse/`, `audio/`, `video/`,
  plus existing `lyrics/` captions and `metadata/` credits slots).
- Each platform-coupled service gets its own impl module implementing
  whichever surfaces it can: `youtube` first, later e.g. `jiosaavn`,
  `soundcloud`. No single `streams` god-module: search, streams, captions,
  and credits of one service share one client/session/parser, and a split
  by surface would fork that state. Separate impl modules also keep heavy
  deps (NewPipe, Rhino, protobuf) only on consumers of that service.
- Leaf HTTP-API sources (individual lyrics APIs, Apple/MusicBrainz
  metadata) stay providers inside their surface module (`lyrics`,
  `songinfo`), not separate modules.
- Search safety rules, to settle in `api` before any platform impl:
  1. Every `BrowseItem`/`Track` carries stable `sourceId` + native id.
  2. Stream resolution dispatches on `sourceId`; a provider resolves only
     its own tracks, typed `SourceError` (`Unsupported`) otherwise. Router
     logic lives in `api` over the interfaces, no engine module.
  3. Browse continuation tokens are opaque, passed back to the issuing
     provider. Search results merge per source with attribution; dedupe
     within a source only.
  4. Providers register only for surfaces they support (search/metadata
     without playable streams is a valid partial provider).
- Naming `youtube` is free now (unpublished) and becomes breaking after
  first publish, so modules are decided by service axis now.
