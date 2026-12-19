# Archive Lifecycle Fix Verification

> Historical record: this report captures the investigation and verification performed for the original fix.

Date: 2026/12/18. Device: ADB `192.168.2.2:5555`, Android 13, arm64.

## Cause and implementation

When a webtoon read an archive image in the background, chapter cleanup called `munmap` while a `libarchive` read could still
access the address. The input stream's close flag also did not share a lock with native reads, so handle safety was not guaranteed.

- Add `ArchiveReadLifetime` in the Fork package. Each stream holds a lease from native-handle initialization through release;
  closing an archive rejects new leases, and the map is unmapped once after the last lease returns. Archive closure does not wait
  on the UI thread.
- Serialize `ArchiveInputStream` reads, traversal, and close operations under one lock. After close, report the I/O error required
  by the input-stream contract; stop the next read after interruption and return the lease when construction fails.
- Preserve buffer offsets and lengths and handle zero-length reads and EOF correctly.
- Ignore invalid load tasks scheduled after archive or EPUB cleanup.

## Automated verification

JDK: `/Applications/Android Studio Rabbit 2026.2.2.app/Contents/jbr/Contents/Home`.

- `./gradlew :core:archive:spotlessApply :app:spotlessApply :core:archive:testDebugUnitTest :core:archive:assembleDebugAndroidTest :app:testDebugUnitTest :app:assembleDebug`: passed.
- JVM tests: 5 archive-lease tests and 183 app tests, 188 total, with no failures or skips.
- Installed `core/archive/build/outputs/apk/androidTest/debug/archive-debug-androidTest.apk` and ran the archive lifecycle
  instrumentation test: 7 tests passed.
- JNI coverage includes reading after archive close, cleanup during traversal, competing image streams, same-stream read/close
  races, interruption, buffer boundaries, and missing-entry lookup.
- `./gradlew check`: still blocked by the existing splash missing-default-resource error at
  `presentation-core/src/main/res/values-night/colors.xml:3`.

## In-app regression

Installed the fixed `app-arm64-v8a-debug.apk` and used the local test manga and `mihon-large-animated-webp-test` chapter involved
in the crash. After ten rounds of rapid scrolling and immediate exit, the process remained alive with no new native fatal signal
or Java fatal exception. Chapter cleanup occurred repeatedly, including selections of pages 9 and 10, and the test archive left no
remaining `mmap` entries.

Startup chapter-cache cleanup was temporarily disabled and restored afterward. Existing reader cache and third-party source
configuration were not cleared or changed. The test APK was uninstalled after verification.

EPUB was not read independently on a device; its shared archive resource lifecycle is covered by the core tests. Other archive
formats and Android versions were not covered in this round.
