# Fork Integration Boundary Verification

> Historical record: this report captures one completed verification round and is not a current test specification.

Verification date: 2026/12/18. Upstream baseline: `v0.21.3`.

## Scope

Manga-detail third-party scanning and actions, reader source selection, cache-only sessions, pager and webtoon scheduling,
cache access, download queue extensions, and settings metadata were consolidated in the Fork package. The shared settings
slider keeps the upstream interface, while cache settings use a Fork slider to commit on release. See the current
[Fork development guide](../fork-development.md) for stable ownership rules.

## Build and automated verification

JDK: `/Applications/Android Studio Rabbit 2026.2.2.app/Contents/jbr/Contents/Home`.

- `./gradlew :app:spotlessApply :app:testDebugUnitTest :app:assembleDebug`: passed; generated
  `app/build/outputs/apk/debug/app-arm64-v8a-debug.apk`.
- App unit tests: 183 passed, 0 failed, 0 skipped. Twelve new tests cover retry after scan cancellation, partial scan failure,
  source fallback on initial open, explicit source constraints, cancellation propagation, cache-only isolation, off-screen decoding,
  remote-read cancellation, and holder rebinding.
- `./gradlew check`: blocked by the existing `splash` missing-default-resource error at
  `presentation-core/src/main/res/values-night/colors.xml:3`; this resource was not changed.
- `git diff --check`: passed. Shared `SettingsItems.kt` remains identical to the upstream baseline.

## Device verification

Device: ADB `192.168.2.2:5555`; package `app.mihon.dev`; arm64 debug build.

The configured third-party service was unavailable, so remote I/O used a temporary local WebDAV service through ADB reverse.
The test content included a six-page CBZ and image directory. No test files were published to the original third-party service.

| Path | Result |
| --- | --- |
| Manga-detail scan and cloud menu | Success and failure states worked; synchronization dialog opened in phone and temporary large-screen two-pane layouts. |
| Synchronization | A local chapter was published through staging, MOVE, and index writing; the generated CBZ contained 21 entries and passed ZIP integrity checks. A second dialog showed zero pending and one synchronized chapter. |
| Remote reading | CBZ Range requests and image-directory reads succeeded; pager changes, webtoon scrolling, and exit showed no crash. |
| Third-party download | A chapter selected from the third-party download menu was written successfully; the test download was then removed through the app. |
| Cache-only reading | After removing the WebDAV reverse channel, the cached chapter opened from cache management and showed the cache source; adjacent chapter navigation retained the selected source. |
| Cache slider | Capacity changed from 1 GiB to 3 GiB and the overview updated after release; it was then restored to 1 GiB. |
| Navigation and queues | Cache management was reachable from More and Settings; download and transfer queues showed empty states after tasks ended. |

Before testing, the device's startup chapter-cache cleanup was temporarily disabled and source configuration and cache were backed
up. After testing, files were restored and compared; source configuration and encrypted credential hashes matched, display size
and rotation settings were restored, and startup cleanup returned to its original value.

## Verification boundaries

Local WebDAV verification does not cover every NAS authentication, network, or server implementation. Rapid cancellation,
source-failure fallback, and holder reuse are covered by unit tests; long-running network pressure and every Android version were
not tested. This change does not alter database structures, preference keys, or cache formats and adds no development-version
migration logic.

## Later archive lifecycle finding

At 16:08:01 on 2026/12/18, a local archive reader produced a native crash. The log showed a `libarchive`
`archive_read_data` crash about five milliseconds after a webtoon exited and chapter cleanup started, recorded as `SIGSEGV`.
Code inspection found that `ArchiveReader.close()` unmapped memory without waiting for open image streams, creating a read/cleanup
race. The archive implementation matched the upstream baseline and was not reproduced proactively during the first investigation.

Earlier smoke tests and JVM tests did not cover immediate exit during JNI archive reads, so those passing results do not validate
this scenario. The independent fix and device JNI regression results are documented in [Archive lifecycle fix verification](archive-reader-lifecycle-fix.md).
