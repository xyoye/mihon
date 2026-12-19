# Initial Third-Party Content Source Implementation Plan

> Historical record: this plan describes the initial implementation sequence and test environment. Current behavior is
> summarized in the [project README](../../README.md) and [Fork changelog](../../CHANGELOG-fork.md).

## Goals

The initial implementation adds a third-party content source framework to Mihon with WebDAV support:

1. Select readable chapter content according to a configurable global order of local, third-party instances, cache, and plugin.
2. Support remote CBZ files and image folders, including content placed by external tools under the agreed directory layout.
3. Diagnose chapter sources and temporarily select a source for one reading session.
4. Synchronize local downloads, complete reader caches, or plugin content to WebDAV.
5. Let the download action prefer configured third-party instances and fall back to the plugin after all remote candidates fail;
   show third-party scan state with a cloud icon on the manga detail page.
6. Keep Fork implementation in an independent namespace and limit upstream changes to small integration points.

## Initial product rules

- Add an independent Third-Party Content Sources entry to Settings.
- Each instance supports enable/disable, connection testing, timeout, and ordering.
- The initial global order is local, third-party instances, cache, and plugin.
- Long-pressing the chapter cloud button opens the diagnostic menu; chapter selection mode does not expose diagnostics.
- Diagnostics show the complete source chain grouped into native, third-party, and fallback sources.
- Available sources provide `Open once`; this choice is not persisted as a chapter override.
- Diagnostics handle one-chapter inspection and `Open once`; formal synchronization uses the multi-selection action bar.
- Multi-selected chapters synchronize through a dialog that shows pending counts per instance and selects the first instance
  with missing chapters by default.
- The reader toolbar shows the actual source label before the chapter name.
- Same-name remote content is skipped by default; the synchronization dialog can explicitly enable overwrite.
- The first phase never deletes remote content automatically; deletion is explicit.
- Remote CBZ streaming is disabled when the server does not support HTTP Range.
- Each third-party source uses a 10-second initial-open budget by default; after a timeout the next source is attempted and
  diagnostics are retained.

## Code ownership

- Fork Kotlin namespace: `com.xyoye.mihon`.
- Third-party implementation: `com.xyoye.mihon.thirdparty`.
- Fork Android and i18n resource prefix: `xyoye_`.
- Upstream files receive only the navigation, reader loading, chapter action-bar, and reader-toolbar integration points that
  are required.
- User-facing strings provide an English baseline and Simplified Chinese translation.

## Directory and metadata protocol

Each third-party source instance has its own root directory:

```text
third-party-root/
├── .mihon/
│   ├── protocol.json
│   ├── lookup/v1/
│   ├── manga/v1/
│   └── staging/
└── plugin-source-name (language)/
    └── manga-name/
        ├── chapter-name.cbz
        └── chapter-name/
            ├── 001.webp
            └── 002.webp
```

The first phase accepts names without hashes, historical CBZ names with a six-character hash suffix, and image folders.
`*_tmp`, `*.part`, and anything under `.mihon/staging/` are not complete chapters.

`.mihon/` is a disposable, rebuildable private index layer. It never stores the library, reading progress, credentials, or
device database IDs.

Scanning, reading, downloading, and synchronization deduplication share one matcher, in this order:

1. The current Mihon-generated canonical name.
2. Historical candidates from `getValidChapterDirNames()`.
3. The app-maintained `.mihon/manga/v1/<manga-directory-identity>.json` index.
4. A normalized name after removing `.cbz`, six-character hashes, width differences, and separator differences.
5. A semantic key derived from volume, chapter number, part, and chapter type.

Semantic matching preserves decimal chapter numbers and distinguishes upper/middle/lower parts, `Part`, extras, bonuses,
prologues, and epilogues. Volume is an exclusion condition only when both sides provide it. When one layer produces multiple
candidates, sort normalized and original full names stably and select the first; never depend on WebDAV response order,
timestamps, or size.

When synchronization finds a semantic equivalent, reuse the remote path. Without overwrite, skip it; with overwrite, replace the
selected CBZ. Image folders are never automatically deleted or replaced. Write the index only after an app upload or overwrite
succeeds. Scanning or reading files placed manually never builds an index or changes remote content. If index reading fails,
continue with name and semantic matching.

## Phases

### Phase 1: Models and configuration

- Define protocol-independent source, capability, health, and global-order models.
- Define chapter candidates, diagnostics, formats, and failure reasons.
- Store instance configuration in existing preferences; keep passwords in device secure storage rather than ordinary
  preferences or logs.
- Add unit tests for serialization, ordering, and defaults.

Acceptance: model, configuration, and ordering tests pass without UI or reader integration.

### Phase 2: WebDAV transfer and capability detection

- Implement authentication, `PROPFIND`, `HEAD`, Range, upload, `MOVE`, and ETag conditional updates.
- Report `PROPFIND`, Range, MOVE, ETag, and Unicode-path capabilities in connection tests.
- Distinguish missing resources, authentication failures, timeouts, server errors, and protocol incompatibility.
- Never log URL credentials, passwords, or Authorization headers.
- Test XML parsing, path encoding, status mapping, and capability detection.

Acceptance: a device can save a test WebDAV configuration and complete a connection test.

### Phase 3: Settings UI

- Add the Third-Party Content Sources entry.
- Implement WebDAV instance listing, creation, editing, connection testing, and enable state.
- Implement global source order and third-party instance order.
- Preserve phone and tablet two-pane settings navigation.

Acceptance: configure, test, reorder, leave, and restore the configuration on a device.

### Phase 4: Paths and remote content recognition

- Reuse upstream download-directory sanitization to generate expected paths.
- Accept manually placed CBZ files and image folders.
- Implement `.mihon/` protocol version, identity lookup, and manga/chapter location indexes.
- Without an index hit, probe only expected paths for the current library manga rather than scanning the whole remote root.
- Test Unicode, special characters, plugin migration aliases, and historical names.
- On each manga-detail entry, show local scan cache first, then refresh every enabled third-party instance; cancel the scan when
  leaving the page.
- List each manga directory once per instance and match chapter candidates in bulk; pull-to-refresh ignores the cache TTL.
- Match CBZ files only when their size is greater than zero; match image folders by directory existence.

Acceptance: the device recognizes chapter 47 of *Shizui* on test WebDAV, shows the synchronized cloud icon, and caches the match.

### Phase 5: Remote chapter reading

- Enumerate image folders with `PROPFIND Depth: 1` and sort images naturally.
- Use HTTP Range to read the ZIP tail, Zip64 locator, central directory, and target image entry in CBZ files.
- Support Store and Deflate; reject encrypted ZIPs, path traversal, and abnormal decompression ratios.
- Pin one source for a reading session. On failure, select a source for the whole chapter again rather than mixing pages.
- Record initial-open budgets, fallback, and diagnostics.

Acceptance: open chapter 47 of *Shizui* from test WebDAV and show the WebDAV instance label in the reader.

### Phase 6: Diagnostics and reader interaction

- Long-press the chapter cloud button to open diagnostics; remove diagnostics from the chapter-selection action bar.
- Show progress, existence, format, size, and failure reasons along the source chain.
- Allow `Open once` for available sources and `Sync here` for missing third-party sources.
- Show the actual source label before the chapter name and update it after fallback.
- Provide states for loading, timeout, authentication failure, corrupt content, and total source failure.
- Place the cloud icon to the left of the download icon; hide it without configured third-party sources and match the download
  icon opacity when no remote chapter is found.
- Cloud-button opening tries third-party instances in order and never falls back to local, cache, or plugin sources.

Acceptance: verify remote opening, plugin opening, and failure fallback for chapter 47 on a device.

### Phase 7: WebDAV synchronization

- Upload local content directly; fetch complete plugin content before generating the target format.
- Upload to staging or a temporary target, validate it, then publish with `MOVE`.
- Skip and record conflicts by default; allow explicit overwrite in the synchronization dialog.
- Use ETag and `If-Match` for metadata updates; reread, merge, and retry on 412.
- Record success, skip, and failure reasons without automatically deleting remote content.

Acceptance: synchronize a test chapter to WebDAV and diagnose and read the resulting content again.

### Phase 8: Transfer queue and download routing

- Use an independent persistent queue for synchronization and local downloads, restoring unfinished tasks after process restart.
- Add a Third-Party Transfer page with direction, instance, phase, progress, pause, cancel, retry, and cleanup controls.
- Provide a global `Download from third-party sources` switch and an instance-level `Allow as download source` switch; both
  default to enabled.
- Try third-party instances in order. If all fail or no candidate exists, enqueue a plugin download; user cancellation does not
  fall back.
- Project third-party downloads into the existing queue and distinguish them with a cloud icon and `Third-party · instance`.
- Enable `Delete local download after synchronization` only when selected chapters include local downloads, and delete only after
  every target succeeds or is already valid.
- Enable `Move to local downloads after synchronization` when selected chapters include content not present locally, reusing the
  generated CBZ and publishing it atomically.
- Use a foreground Worker and a dedicated notification channel with pause and cancel actions.

Acceptance: uploads and downloads continue after leaving the page, and pause, cancellation, fallback, and process restart follow
queue state rules.

### Phase 9: Verification and completion

- Maintain both `CHANGELOG-fork.md` and `CHANGELOG-fork.zh-CN.md` for Fork user-visible changes.
- Run affected unit tests and `./gradlew check`.
- Build and install a debug APK on `d661e835`.
- Cover settings, diagnostics, reading, synchronization, timeout, authentication failure, corruption, conflicts, and restart.
- Ensure test credentials never enter Git diffs, generated files, logs, or commit history.
- Keep each commit focused and use English commit messages.

Acceptance: the worktree is clean, every commit has a clear responsibility, and the branch is ready for review.

## Test environment

- Android device: `d661e835`.
- Application package: `app.mihon.dev`.
- Test WebDAV is accessible only from that device.
- Enter the WebDAV URL and credentials only on the device; never store them in the repository.
- Test manga: *Shizui*, with chapter 47 preloaded remotely.

## Verification matrix

| Scenario | Expected result |
| --- | --- |
| WebDAV supports Range | Connection test passes and CBZ streams remotely |
| WebDAV lacks Range | Diagnostics report the limitation and do not silently download the complete CBZ |
| Local and WebDAV both contain a chapter | The global order selects local first |
| Open WebDAV once from diagnostics | This session uses WebDAV and the reader shows the instance label |
| WebDAV exceeds the initial-open budget | The next source is attempted and timeout diagnostics remain |
| Local CBZ is malformed | The local candidate is marked unavailable without automatic replacement or deletion |
| Remote same-name file exists | Synchronization skips and records the result by default |
| Two devices update metadata concurrently | ETag conflict triggers reread and merge |
| Remote manga is not in the library | It is not scanned or imported into the library |
| Enabled third-party sources exist on detail entry | Cached matches appear first, then refresh; leaving cancels the scan |
| Cloud refresh toolbar button | Refreshes when idle, failed, or complete; cancels while refreshing |
| Manga-detail pull-to-refresh | Runs only native manga and chapter refresh and does not wait for source scan |
| Remote CBZ size is zero | Shows the ordinary cloud icon and is not marked synchronized |
| Chapter cloud button | Opens only third-party sources in order |
| Long-press chapter cloud button | Opens diagnostics for the full source chain |
| App restart | Configuration, ordering, and non-sensitive state restore correctly |
| Multi-chapter synchronization | Shows pending counts per instance, selects the first incomplete instance, and enters the transfer queue |
| Chapter is synchronizing | Cloud icon shows loading and becomes synchronized without manual scanning after success |
| Third-Party Transfer page | Completed or skipped tasks are hidden; failed, cancelled, and fallback tasks retain controls |
| Chapter is not locally downloaded | Reuse complete cache first, fetch missing pages from the plugin, and generate CBZ |
| Overwrite is enabled | All selected chapters enter the queue and same-name content is explicitly replaced through WebDAV MOVE |
| Move to local downloads | Publish remotely, atomically write the generated CBZ to the Mihon download directory, and refresh download state |
| Third-party download succeeds | Write to the local Mihon download directory and show the cloud icon and instance name |
| All third-party downloads fail | Enqueue a plugin download and retain failure diagnostics |
| User cancels a third-party download | End the task without falling back to plugin download |
| Delete local files after multi-target sync | Delete only when every target succeeds or is already valid; retain files after any failure |

## Commit plan

Keep the feature commits focused on models, WebDAV, settings, remote recognition, reading, diagnostics, synchronization,
transfer routing, and verification. If a phase cannot build independently, combine only adjacent commits with a direct dependency;
do not mix unrelated changes.

## Stop conditions

Stop the current phase instead of using an unsafe workaround when:

- WebDAV certificate or authentication requirements cannot be supported securely.
- The upstream reader cannot integrate remote content without copying a large portion of upstream code.
- The server lacks a capability required for safe publication and a fallback could corrupt content.
- Deleting or overwriting existing test WebDAV content lacks explicit authorization.
- An upstream database or backup format must change before migration and recovery are verified.
