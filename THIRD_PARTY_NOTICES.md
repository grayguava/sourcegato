# Third-party notices

sourcegato is GPL-3.0. At runtime the lyrics module talks to public web
services; the names below are trademarks of their owners, used here only to
identify where answers come from. sourcegato is not affiliated with or
endorsed by any of them.

## Lyrics services (accessed over the network at runtime)

- LRCLIB: lrclib.net
- lrc.red; BiniLyrics (recording identification for lrc.red)
- Deezer public catalogue API (ISRC identification)
- Apple Music web player/catalogue, via Paxsenix (lyrics.paxsenix.org)
- LyricsPlus community servers (behind the YouLyPlus extension)
- Better Lyrics (lyrics-api.boidu.dev) and Unison (unison.betterlyrics.org)
- SimpMusic lyrics API
- KuGou lyrics service
- NetEase Cloud Music web endpoints
- Google Translate (JapaneseReadings romaji batches)

Some providers' request formats follow public clients/integrations, credited
in the source file concerned.

## Libraries (Apache-2.0)

- OkHttp (Square), the HTTP client injected by the host app
- Kotlin, kotlinx-coroutines, kotlinx-serialization (JetBrains)
- JUnit, Robolectric, AndroidX Test: tests only
