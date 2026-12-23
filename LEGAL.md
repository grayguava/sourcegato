# Legal note

sourcegato is a GPL-3.0 library (see [LICENSE](LICENSE)). This note
records, in plain language, what the library does at runtime and the
posture the project takes toward the services it talks to. It is not
legal advice and creates no rights beyond the GPL.

## What the library does

At runtime, sourcegato modules request data from third-party services and return parsed models to the consuming app: search and browse results, lyrics, artwork, credits, stream URLs, and read-only playlist and link metadata from Spotify, Apple Music and TIDAL. See [Third-party notices](THIRD_PARTY_NOTICES.md) for the full list.

Some integrations use official public APIs; others use web endpoints that are not published as developer APIs.

## Posture

- **No affiliation.** sourcegato is not affiliated with, endorsed by, or sponsored by any service it names. Trademarks are used only to identify sources.
- **Credentials.** The library ships no platform passwords or API keys and does not create accounts. Where a call needs a session (for example a signed-in YouTube cookie), the consuming app supplies it and is responsible for it.
- **Playlist imports.** Imports read publicly visible playlists only; importing from a logged-in library is out of scope.
- **No media hosting.** sourcegato does not host, proxy or re-serve audio, lyrics or artwork. It returns metadata and URLs, and the consuming app is responsible for how it uses them.
- **Addons are user-configured.** The `:addons` module is a generic client for a documented HTTP protocol. Users choose which servers to connect; sourcegato bundles no addon server or server list.

## Third-party terms

Some integrations use undocumented endpoints. Anyone using this library is responsible for complying with applicable law and the terms of each service.

Rights holders and service operators can open an issue identifying the specific endpoint or behaviour, and it will be reviewed.

## Copyrighted material

Lyrics, artwork and recordings belong to their respective owners. sourcegato fetches them at runtime at the consuming app's request and does not distribute a corpus of them. License compliance for bundled code is recorded in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
