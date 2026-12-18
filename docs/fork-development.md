# Fork Development Plan

## Goals

Fork development must satisfy all of the following:

1. New features are easy to identify and maintain.
2. Changes to upstream code remain small and explicit.
3. Future upstream release integration does not mix version upgrades with unrelated refactoring.

## Code placement order

When adding a feature, choose the implementation location in this order:

1. Reuse an upstream interface when it accurately expresses the required behavior.
2. Put Fork-owned behavior in the nearest existing module under the Fork namespace.
3. Add a small, explicit integration point to upstream code.
4. Create an independent Gradle module only when the boundary is stable or the size justifies the build configuration cost.

Do not create speculative abstractions for visual isolation. Isolation must genuinely reduce ownership ambiguity or merge
conflicts.

## Code ownership

- New packages use the unified Fork namespace.
- New Android resources use a Fork-specific prefix.
- Keep Fork build configuration centralized instead of scattering conditional checks across source files.
- Prefer composition, interfaces, dependency injection, and navigation entry points over copying complete upstream classes.
- Preserve source, copyright, and license information when copying or adapting external code.
- Do not move or rename upstream files unless the feature requires it.

## Development language

- Fork documentation, design notes, test records, delivery summaries, commit messages, and Fork-owned code comments use
  English.
- Do not translate untouched upstream comments or create unrelated diff solely for language consistency.
- Class, method, property, and complex-logic comment scope and format follow
  `/Users/ye/.agents/skills/xyoye-code-standards/references/comments.md`.
- Comments explain business reasons, design decisions, and hidden constraints; they do not merely restate the code and do
  not contain unconfirmed assumptions.

## Product internationalization

English development materials do not mean the product supports only English. User-facing strings must follow the existing
internationalization workflow:

- Put user-facing strings in the existing `i18n` resources rather than hard-coding Chinese in Kotlin, Java, or layouts.
- Put the English baseline in `i18n/src/commonMain/moko-resources/base/strings.xml`.
- Put the Simplified Chinese translation in `i18n/src/commonMain/moko-resources/zh-rCN/strings.xml`.
- Every new Fork feature must provide both resources and preserve fallback for other languages.
- Follow upstream resource organization when changing an existing upstream string.

## Application identity

Before releasing the Fork, verify the Mihon contribution requirements for identity isolation:

- Change the application name and icon.
- Use a Fork-owned `applicationId`.
- Replace or disable the official updater.
- Replace or disable official analytics and crash reporting.
- Use Fork-owned signing and release infrastructure.

Keep identity changes separate from feature behavior because branding and build files are frequent upstream conflict points.

## Feature workflow

For each feature:

1. Create `feature/<name>` from the current `develop`.
2. Identify upstream files that must be changed before coding.
3. Design the smallest practical integration surface.
4. Implement Fork-owned behavior independently.
5. Add tests near the owned logic.
6. Run `./gradlew check`.
7. Test behavior and UI changes on a device or emulator.
8. Update both Fork changelogs when the change is user-visible.
9. Merge the focused, verified feature into `develop`.

## Commit boundaries

Clear boundaries reduce upstream integration cost:

- Keep application identity changes separate from feature behavior.
- Split complex module wiring and feature logic when both can be independently understood.
- Keep generated files and dependency changes with the feature that requires them.
- Do not mix opportunistic formatting, renaming, or cleanup into a feature commit.
- Put non-obvious Fork constraints in the commit body or the relevant documentation.

## Project foundation checklist

- [x] Fork maintenance and upstream integration rules are documented.
- [x] English development language, bilingual Fork changelogs, and product internationalization are documented.
- [ ] Configure the official repository as the `upstream` remote.
- [x] Isolate application identity with the MihonX package, fixed release signature, and disabled official updater and telemetry.
- [x] Establish the Fork package namespace and Android resource prefix.
- [x] Create the Fork changelogs with the first user-facing Fork feature.
- [ ] Configure CI checks for `develop`, feature pull requests, and Fork releases.
- [ ] Define Fork release tag naming and signing procedures.

- [x] Establish Fork maintenance and development rules.
- [x] Establish English development collaboration while preserving product internationalization.
- [ ] Configure the official repository as the `upstream` remote.
- [ ] Complete application identity isolation.
- [ ] Define the Fork package namespace and Android resource prefix.
- [ ] Create `CHANGELOG-fork.md` with the first user-facing Fork change.
- [ ] Configure CI checks for `develop`, feature pull requests, and Fork release builds.
- [ ] Define Fork release tag naming and signing procedures.

## Current Fork integration boundaries

Third-party content sources and reader cache implementations are concentrated under `app/src/main/java/com/xyoye/mihon/`.
Upstream screens continue to own native layout, navigation lifecycle, and reader image presentation. The following points
connect Fork behavior:

| Upstream integration point | Fork implementation | Boundary constraints |
| --- | --- | --- |
| Library item flow, badges, and visibility lifecycle | `LibrarySyncCoordinator`, `LibrarySyncRefresher`, `LibrarySyncPreferences`, `LibrarySyncUi` | Scan the complete library when entering it; preserve upstream pull-to-refresh behavior; allow one refresh round at a time and scan at most two manga concurrently; retain failed records; stop an instance after authentication failure or two consecutive network failures and retry it in the next round. |
| `MangaViewModel` | `MangaThirdPartyCoordinator` | Scans, upload confirmations, and download projections belong to the coordinator and are destroyed with the detail screen. |
| Manga detail layouts and chapter rows | `ThirdPartyMangaUiState`, `ThirdPartyMangaActions`, `ThirdPartyChapterUi` | Use shared state and action objects; keep synchronization and diagnostic dialogs in the Fork package; coverage is independent of list filtering. |
| `ReaderActivity`, `ReaderViewModel`, `ChapterLoader` | `ReaderSourceRequest`, `ReaderContentBridge`, `CachedReaderSession` | Carry source constraints through the reader session; allow fallback only for the default entry; explicit sources never switch silently and cancellation never triggers fallback. |
| Pager and webtoon holders | `ReaderPageLoadBridge` | Share task cancellation and cache observation; decode only committed off-screen pages and prioritize remote reads from the visible page. |
| Upstream `ChapterCache` | `ReaderCacheAccess` | Keep the upstream class as the existing call entry while the cache protocol and implementation remain in the Fork package. |
| Download queue | `ThirdPartyDownloadQueueProjection`, `ThirdPartyDownloadQueueSection` | Project only unfinished third-party downloads; the independent transfer screen owns uploads and complete records. |
| More, Settings, and settings routes | `ForkSettingsEntry` | Centralize entry names, icons, and destinations while upstream owns navigation lifecycle. |
| Cache slider | `ReaderCacheSliderItem` | Reuse upstream slider visuals; Fork handles commit-on-release and capacity reduction confirmation without expanding shared settings APIs. |
| `ArchiveReader` and `ArchiveInputStream` | `ArchiveReadLifetime` in `core/archive` | Reject new streams after archive closure, retain map leases for existing streams, and serialize reads and closes on one native handle. |

| Upstream integration point | Fork implementation | Boundary constraints |
| --- | --- | --- |
| `MangaViewModel` | `MangaThirdPartyCoordinator` | Scans, upload confirmation state, and download projections belong to the coordinator, whose scope ends with the detail screen. |
| Manga detail phone and large-screen layouts and chapter rows | `ThirdPartyMangaUiState`, `ThirdPartyMangaActions`, `ThirdPartyChapterUi` | Use shared state and action objects; keep synchronization and diagnostic dialogs in the Fork package. |
| `ReaderActivity`, `ReaderViewModel`, `ChapterLoader` | `ReaderSourceRequest`, `ReaderContentBridge`, `CachedReaderSession` | Carry source constraints through the reader session; the default entry may fall back after initial-open failure, explicit sources never switch silently, and cancellation never triggers fallback. |
| Pager and webtoon holders | `ReaderPageLoadBridge` | Share task cancellation and cache observation; decode only committed off-screen pages and prioritize remote reads from the visible page. |
| Upstream `ChapterCache` | `ReaderCacheAccess` | Keep the upstream class as the existing call entry while the cache protocol and implementation remain in the Fork package. |
| Download queue | `ThirdPartyDownloadQueueProjection`, `ThirdPartyDownloadQueueSection` | Project only unfinished third-party downloads; the independent transfer screen continues to manage uploads and complete records. |
| More, Settings, and settings routes | `ForkSettingsEntry` | Centralize entry names, icons, and destinations while upstream still owns navigation lifecycle. |
| Cache slider | `ReaderCacheSliderItem` | Reuse upstream slider visuals; Fork handles commit-on-release and capacity reduction confirmation without expanding shared settings APIs. |
| `ArchiveReader` and `ArchiveInputStream` | `ArchiveReadLifetime` in `core/archive` | Reject new streams after archive closure while existing streams retain mapping leases; return leases only after native streams are released, and serialize reads and closes on the same handle. |

Application identity, versioning, and release signing are documented in [MihonX identity and release builds](mihonx-identity.md).
