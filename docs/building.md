# Building and publishing

## Requirements

- JDK 17 (the toolchain everything targets; running on a newer JDK is fine).
- Android SDK with platform 37 for `:lyrics`, `:artwork`, `:local` and
  `:youtube` locally (`compileSdk 37` is required by OkHttp 5.5's Android artifact,
  so consumers also compile against SDK 37 or later). JitPack publishes with
  `-PsourcegatoCompileSdk=36` because its image ships the Android 37.0
  preview platform layout that AGP 8.10.1 cannot resolve by target name,
  and the first tagged build failed on exactly that. The module uses no
  APIs above 36, so the published AAR is unaffected.
- Gradle wrapper 8.11.1, Kotlin 2.4.10, AGP 8.10.1, pinned in
  `gradle/wrapper/` and the root `build.gradle.kts`; no global Gradle needed.

## Build and test

```sh
./gradlew :api:test :net:test :songinfo:test :links:test \
          :lyrics:testDebugUnitTest :artwork:testDebugUnitTest :youtube:testDebugUnitTest \
          :local:testDebugUnitTest
./gradlew :api:compileKotlin :net:compileKotlin
./gradlew :lyrics:assembleRelease
```

Tests never touch the network: provider answers are inline response bodies
plus recorded fixtures under `lyrics/src/test/resources/`, parsed offline.
Romanizer/Japanese-readings tests run under Robolectric.

To try the artifacts from another project without publishing:

```sh
./gradlew :api:publishReleasePublicationToMavenLocal \
          :net:publishReleasePublicationToMavenLocal \
          :lyrics:publishReleasePublicationToMavenLocal \
          :songinfo:publishReleasePublicationToMavenLocal \
          :artwork:publishReleasePublicationToMavenLocal \
          :youtube:publishReleasePublicationToMavenLocal \
          :local:publishReleasePublicationToMavenLocal \
          :links:publishReleasePublicationToMavenLocal
```

then depend on `com.github.grayguava.sourcegato:lyrics:0.10.0` with
`mavenLocal()` first in your repositories.

## Module rules

- `:api` is pure Kotlin/JVM (coroutines + serialization only, no Android
  deps); `:net`, `:songinfo` and `:links` are pure Kotlin/JVM + OkHttp. Only
  `:lyrics`, `:artwork`, `:local` and `:youtube` are Android libraries (minSdk 26):
  `Romanizer` uses `android.icu`, the artist-photo pin store wraps
  `SharedPreferences`, `:local` reads MediaStore, and `:youtube` carries
  the WebView PoToken path.
- `explicitApi()` is on everywhere: new public declarations must say so.
- No `com.grayguava.legato` import anywhere; no mutable-state `object` in
  `:api` or the service layer. Providers are internal; consumers see
  `LyricsService` and the `api` contracts only.
- Coordinates: group `com.github.grayguava.sourcegato`, artifactIds are the
  clean module names (`api`, `net`, `lyrics`, `songinfo`, `artwork`, `youtube`,
  `local`, `links`). One master
  version covers
  the whole project: the root `version` file. Every module inherits it
  and publishes `project.version`, and the release tag carries the same
  number. A fix in any module bumps that one file and retags every
  artifact together.

## Versioning

One master version for all modules (root `version` file). SemVer:

- **Minor bump** for a new module or any public API change in any module
  (new surface, new field, new provider slot, signature change).
- **Patch bump** for slight changes and fixes that do not touch the public
  API (bug fixes, internal refactors, build fixes).

Example: lyrics-only fix on `0.9.0` ships as `0.9.1`; adding a module or an
`api` surface ships as `0.10.0`. Tags are never moved; a failed JitPack build
is sidestepped by bumping, never by retargeting.

## Publishing a release (JitPack)

1. Bump the version (above), update `CHANGELOG.md`, commit. Release notes
   themselves live in `.github/RELEASE_TEMPLATE.md`, not per commit: add a
   line there as user-facing work lands, so notes are written from what
   shipped instead of remembered at release time.
2. Push `main` to `github.com/grayguava/sourcegato`. The `Draft release`
   workflow runs on any change to the `version` file: `preflight` (parse
   the version, refuse an existing tag), then `test` (the unit suites
   via `.github/actions/android-setup`), then `draft` (notes copied from
   `.github/RELEASE_TEMPLATE.md` by `.github/scripts/release/draft-release.sh`
   with `<commit>`, `<previous>` and `<tag>` substituted). A red test suite
   leaves no draft. To backfill a draft by hand, run the workflow from the
   Actions tab (`workflow_dispatch`, tag input optional).
3. Review the draft, then publish it. Publishing creates the tag at the
   draft's target commit; that is the tag JitPack builds. Never move a
   tag, and do not retarget a published draft. After publishing, reset
   `.github/RELEASE_TEMPLATE.md` to its empty skeleton and promote the
   `CHANGELOG.md` `[Unreleased]` section to the shipped version.
4. Watch the JitPack build for the tag (`jitpack.yml` runs the
   `publishReleasePublicationToMavenLocal` tasks on `openjdk17`).
5. Verify from a clean project with only `google()`, `mavenCentral()` and
   `maven("https://jitpack.io")`: depend on
   `com.github.grayguava.sourcegato:lyrics:<tag>` and compile a
   `LyricsService` call. The POMs must carry `api`+`net` transitively.
   This check is the release gate.

Consumers pin exact versions; no `+`, no branch dependencies. `0.x` while
the API settles.

## Release notes

`.github/RELEASE_TEMPLATE.md` is the draft of the next release, not a blank
form. Add the line as work lands, so the notes are written from what was
actually shipped instead of remembered later. The workflow copies the file
into the draft as it stands, replacing `<commit>`, `<previous>` and `<tag>`.

Sections, in this order, only when non-empty: Highlights (two or three
lines a developer would repeat: the thing worth upgrading for, not a
second list of the changes below), Features, Fixes, Improvements, Docs,
Internal. Every bullet starts with the module in backticks, then what
changed for the consumer: the surface, not the class. The commit and the
diff hold the detail. New artifact in this release: include its JitPack
coordinate snippet.

**Internal** comes last: build changes, refactors, and dependency bumps
that never reach a consumer get a line there too, so a release records the
machinery it shipped with. Keep consumer-facing changes out of it. No em
dashes or en dashes.

`CHANGELOG.md` is the durable mirror. Promote its `[Unreleased]` section to
the shipped version when the draft is published; the GitHub release page
holds the same text as `.github/RELEASE_TEMPLATE.md` had it.

## Consuming from Legato (later, slow migration)

Legato consumes sourcegato per module, pinned by tag. Migration order:
composite-build it first (`includeBuild("../sourcegato")` in Legato's
`settings.gradle.kts`, wired only for that module), then switch to the
pinned tagged artifact once its phase exits on device. Unmigrated code
stays in Legato until its phase comes.
