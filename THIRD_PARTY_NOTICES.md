# Third-party notices

sourcegato is GPL-3.0. At runtime the modules talk to public web
services; the names below are trademarks of their owners, used here only
to identify where answers come from. sourcegato is not affiliated with
or endorsed by any of them. See [LEGAL.md](LEGAL.md) for the project's
stated posture toward these services.

## Services accessed over the network at runtime

- [YouTube](https://www.youtube.com) (InnerTube player and browse)
- [YouTube Music](https://music.youtube.com) (InnerTube player and browse)
- [Apple Music](https://music.apple.com) / iTunes Search API, and
  [MusicBrainz](https://musicbrainz.org) including
  [Cover Art Archive](https://coverartarchive.org) cover art
- [Deezer](https://developers.deezer.com) public catalogue API (ISRC
  identification and covers)
- [UniTune](https://unitune.art) link conversion API (api.unitune.art)
- [LRCLIB](https://lrclib.net)
- [lrc.red](https://lrc.red); BiniLyrics (recording identification for
  lrc.red)
- Apple Music web player/catalogue, via Paxsenix
  ([lyrics.paxsenix.org](https://lyrics.paxsenix.org))
- LyricsPlus community servers (behind the YouLyPlus extension)
- Better Lyrics ([lyrics-api.boidu.dev](https://lyrics-api.boidu.dev))
  and Unison ([unison.betterlyrics.org](https://unison.betterlyrics.org))
- SimpMusic lyrics API
- [KuGou](https://www.kugou.com) lyrics service
- [NetEase Cloud Music](https://music.163.com) web endpoints
- [Google Translate](https://translate.google.com) (JapaneseReadings
  romaji batches)

Some providers' request formats follow public clients/integrations,
credited in the source file concerned. The `:addons` client implements
the documented [BitChord add-on protocol](https://bitchord.kushagrasingh.in/docs).

## Libraries

### Apache-2.0

- [OkHttp](https://github.com/square/okhttp) 5.5.1 (Square), the HTTP
  client injected by the host app
- [Kotlin](https://kotlinlang.org),
  [kotlinx-coroutines](https://github.com/Kotlin/kotlinx.coroutines)
  1.11.0,
  [kotlinx-serialization](https://github.com/Kotlin/kotlinx.serialization)
  1.12.0 (JetBrains)
- [Ktor](https://ktor.io) client 3.6.2 (JetBrains), inside `:youtube` only
- [AndroidX Core](https://developer.android.com/jetpack/androidx/releases/core)
  1.18.0 (Google)
- [JSR305](https://github.com/findbugsproject/jsr305) 3.0.2 (FindBugs)

### GPL-3.0

- [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor)
  v0.27.1 (TeamNewPipe), bundled into `:youtube` with its `Utils`
  classes removed
- [InnerTubeX](https://github.com/MetrolistGroup/innertubex)
  (`innertubex-android` v0.13.2, MetrolistGroup), used by `:youtube` as
  an alternate stream extractor

### BSD-3-Clause

- [Protocol Buffers](https://protobuf.dev) Java Lite 4.36.2 (Google), a
  NewPipeExtractor dependency declared by `:youtube`

### MPL-2.0

- [Mozilla Rhino](https://github.com/mozilla/rhino) 1.8.1 /
  rhino-engine (Mozilla), NewPipeExtractor dependencies declared by
  `:youtube`

### MIT

- [nanojson](https://github.com/TeamNewPipe/nanojson) (TeamNewPipe fork
  at `e9d656d`), a NewPipeExtractor dependency declared by `:youtube`

### Tests only

- [JUnit](https://github.com/junit-team/junit4) 4.13.2 (EPL-1.0),
  [Robolectric](https://robolectric.org) 4.18.1 (MIT),
  [AndroidX Test](https://developer.android.com/jetpack/androidx/releases/test)
  1.7.0 (Apache-2.0)
