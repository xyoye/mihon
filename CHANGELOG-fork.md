# Fork Changelog

This file records user-visible changes owned by the Fork. See the official Mihon release notes for upstream changes.

## Unreleased

### Added and improved

- Improved library cloud-state refresh with merged scan snapshots, concurrent upload retention, incremental directory matching,
  batched cache writes, and immediate upload confirmation. Sources with authentication failures stop for the current round;
  sources with repeated network or service failures are retried when returning to the library.
- Added compact theme-colored third-party synchronization badges to library covers and manga-detail toolbars. Partial badges show
  actual synchronized chapter coverage; three-state include/exclude filters and badge visibility are persistent.
- Renamed the release application to MihonX, isolated release and debug package IDs, added an independent release signature,
  updated the launcher ring color, exposed branch and upstream-baseline links, and disabled official updates and telemetry.
- Added archive-box and server icons for cache management and third-party content sources.
- Added an extensible third-party content source framework with WebDAV support.
- Added configurable ordering for local, cache, third-party, and plugin chapter sources, including multiple third-party instances.
- Added remote CBZ and image-folder reading through WebDAV HTTP Range requests with an initial-open budget.
- Added chapter source diagnostics, temporary source selection, and reader source labels.
- Added synchronization of local downloads, complete reader caches, and plugin chapters to WebDAV with staging and atomic publish.
- Added manga-detail scanning and cached chapter matches, cloud refresh states, cancellation, and third-party-only chapter opening.
- Added multi-chapter synchronization to one or more third-party instances with pending counts, overwrite selection, and CBZ output.
- Added an independent transfer queue, progress notifications, and task controls that continue after leaving the page.
- Added third-party-first downloads with plugin fallback, explicit source selection for long-press downloads, and queue promotion.
- Fixed remote CBZ reads that could fail after initial opening because the initial-open timeout remained active.
- Added optional deletion of local downloads after synchronization and migration of generated CBZ files to local downloads.
- Improved synchronization target summaries, chapter cloud progress, immediate match-state updates, and terminal-task handling.
- Added layered chapter matching using current names, historical names, app indexes, normalized names, and semantic chapter keys.
- Improved third-party source editing with password visibility, on-demand password display, connection tests, unsaved-change
  confirmation, and validation feedback.
- Added an independent reader-cache settings page with configurable capacity and retention time, shared plugin/third-party cache,
  source-order-aware reads, manga/source/chapter management, cache-only reading, and cleanup.
- Added cached manga detail pages with cover snapshots, source tabs, chapter sorting, cache-only reading, batch deletion, and
  source-specific cleanup.
- Improved cache sliders, LRU eviction, source retention, large-screen layouts, and cache cover retention.
- Consolidated transfer state writes, removed obsolete development migration paths, localized source diagnostics, handled unknown
  transfer totals, and retained cached cover snapshots.
- Consolidated third-party and reader-cache upstream integration points and stopped source fallback when a reader session is cancelled.
- Fixed a native crash caused by racing local archive reads with cleanup by introducing archive read leases and serialized stream close.

### Security and compatibility

- Protect WebDAV passwords with Android Keystore; never write them to ordinary preferences or logs.
- Reuse Mihon download naming rules and accept historical chapter names and externally placed content.
- Never delete or overwrite published remote content automatically; same-name content is replaced only when the user explicitly
  enables overwrite.
