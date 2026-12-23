# Legal note

sourcegato is a GPL-3.0 library (see [LICENSE](LICENSE)). This note
records, in plain language, what the library does at runtime and the
posture the project takes toward the services it talks to. It is not
legal advice and creates no rights beyond the GPL.

## What the library does

At runtime, sourcegato modules fetch data from public web endpoints of
third-party services and return parsed models to the consuming app:
search/browse results, lyrics, artwork, credits, stream URLs, and
(read-only) playlist/link metadata from Spotify, Apple Music and TIDAL.
See [Third-party notices](THIRD_PARTY_NOTICES.md) for the full list.

In concrete terms, some of these integrations read **public web pages
and public APIs as a browser client would** — including endpoints not
published as developer APIs (for example YouTube's InnerTube player and
browse endpoints, Spotify's playlist embed page and its
Pathfinder query, the Apple Music page's embedded server data, and
TIDAL's embed player). Where a service offers an official public API
(iTunes Search, Deezer, MusicBrainz), the library uses that instead.

## Posture

- **No affiliation.** sourcegato is not affiliated with, endorsed by, or
  sponsored by YouTube, Google, Apple, Spotify, TIDAL, Deezer, or any
  other named service. Trademarks are used only to identify where
  answers come from.
- **No credentials, no bypass.** The library stores no platform
  passwords or API keys of its own, does not defeat paywalls,
  subscriptions or DRM, and does not mint accounts. Where a call needs
  a session (for example a signed-in YouTube cookie), the consuming app
  supplies it and owns that session.
- **Public data only.** Playlist/link imports read publicly visible
  playlists; logged-in library access is out of scope.
- **Polite by construction.** Requests go through one injected HTTP
  client with per-host spacing, in-flight coalescing and bounded
  retries. The library does not ship scraping fleets, IP rotation, or
  CAPTCHA-solving.
- **Metadata, not media hosting.** sourcegato does not host, proxy or
  re-serve audio, lyrics or artwork. It returns metadata and URLs;
  what a consuming app does with them (playback, caching, display) is
  the app's responsibility and its own terms analysis.
- **Addons are user-configured.** The `:addons` module is a generic
  client for a documented HTTP protocol. Which servers a user connects
  is the user's choice; sourcegato bundles no addon server and no
  catalogue of servers.

## Terms-of-service risk, stated plainly

Reading public pages and unofficial endpoints can conflict with a
service's terms of service even when no law is broken, and terms
change without notice. That risk is real for anyone building on this
library, and it cannot be designed away: the alternative (only
official APIs, only with developer keys) would remove most of what the
library exists to do.

If you are a rights holder or service operator with a concern, open an
issue describing the specific endpoint or behaviour. The project will
evaluate it in good faith and, where warranted, change or remove the
integration. Nothing here is intended to infringe anyone's rights; the
goal is interoperability tooling for free-software music clients, and
the library removes features when that goal and a rightsholder's
legitimate demands conflict.

## Copyrighted material

Lyrics, artwork and recordings belong to their respective owners.
sourcegato fetches them at runtime at the consuming app's request and
does not distribute a corpus of them. License compliance for bundled
code is recorded in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
