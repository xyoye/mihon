# Fork Changelog

This file records user-visible changes owned by the Fork. See the official Mihon release notes for upstream changes.

## Unreleased

### Added and improved

- Use an archive-box icon for cache management and a server icon for third-party content sources to distinguish storage and transfer entries.

- Add an extensible third-party content source framework with initial WebDAV support.
- Support a configurable chapter source order of local, cache, third-party instances, and plugin, including ordering multiple third-party instances.
- Support remote CBZ and image-directory reading from WebDAV; remote CBZ uses chunked HTTP Range reads with an initial-open budget.
- Provide source diagnostics from the chapter cloud button long press, covering local, third-party, cache, and plugin status with a temporary reader source override.
- Support generating CBZ files from local downloads or plugin chapters and synchronizing them to WebDAV; same-name content is skipped by default and publication uses staging plus an atomic move.
- Show the content source used by the current reader session in the chapter subtitle.
- Scan third-party sources whenever manga details opens and cache chapter matches, cancelling on exit; the toolbar cloud reports refreshing, failed, and complete states with cancellation, while chapter rows show match state and can open from third-party sources only.
- Support synchronizing selected chapters from manga details to one or more third-party instances, showing pending counts per instance and optionally overwriting synchronized content; all output uses CBZ.
- Add an independent third-party transfer queue, progress notifications, and task controls so uploads and downloads continue after leaving the screen.
- Allow the existing download button to prefer enabled third-party instances, fall back to plugin download after all remote attempts fail, and identify the instance in the existing queue; long-pressing an undownloaded chapter can explicitly choose third-party-only or plugin-only download, and queued third-party downloads support promotion through Download now.
- Fix remote CBZ reads still being limited by the initial-open timeout after a successful open, which could cause archive read failures during rapid paging.
- Allow deleting local downloads after synchronization according to actual chapter download state, or moving generated CBZ files for previously undownloaded chapters into the local download directory.
- Show synchronization targets compactly as pending count and source name; chapter cloud icons show loading while queued and progress while running, then update match state immediately on success; the transfer list hides successful, skipped, cancelled, and plugin-delegated tasks, while failed tasks can be retried or removed.
- Match third-party chapters in layers using current names, historical names, the App index, normalized names, and chapter semantics so chapters named differently by plugins can be reused across devices.
- Improve third-party source lists and editing with password visibility, on-demand password restoration, connection testing, and unsaved-change confirmation while preventing test password drafts from entering credential storage.
- Add dedicated reader cache settings with configurable disk capacity and page retention, connect plugin and third-party pages to one sliding-expiration cache, reuse content by logical manga and chapter identity, follow global source order, and support browsing, cache-only reading, and cleanup by manga, source, and chapter.
- Build cached manga details from dedicated components modeled after manga details cover, title, and chapter rows; expose the cover behind the toolbar with chapter sorting, show cached snapshots for author, description, status, and source, use Unknown author when absent, and support global title search and long-press copy; always show source tabs, limit horizontal paging to the chapter list while keeping metadata and tabs in the vertical scroll; provide library details or not-in-library state, read-only total cache size and last-read time, expandable description, cache-only reading, and batch deletion; toolbar deletion supports selecting sources, briefly reports released space, and returns to cache management after deleting the final cached chapter.
- Save cache slider values and apply policy when adjustment ends; confirm cleanup before shrinking below current usage and restore the previous capacity when cancelled; capacity eviction removes least-recently-used pages first while preserving indexes and covers when possible. Cache management name sorting follows library locale rules, cached chapters support name or cache-time sorting stored per manga, and large-screen details use side-by-side metadata and chapters.

- Refine third-party source editor grouping and alignment, place the enable switch at the top, keep password options beside the password field, and give connection testing an icon with actionable errors; show validation errors below their fields and stop silently correcting out-of-range timeouts.

- Consolidate third-party transfer queue state writes so cancellation and progress callbacks cannot overwrite each other; remove development-only legacy scan-cache migration and cache-only entry compatibility, and add localized source diagnostics, indeterminate progress for transfers without totals, and retained cache cover snapshots.

- Consolidate upstream integration points for third-party content sources and reader cache; release failed loaders and stop source fallback when initial chapter opening is cancelled so other sources are not tried after exit.

- Fix a possible native crash when rapidly paging and exiting local archive reading: release archive mappings after the final read stream closes, serialize stream reads and closes, stop reads after cancellation, and handle buffer offsets and lengths correctly.

### Added and improved

- Protect WebDAV passwords with Android Keystore; never write them to ordinary preferences or logs.
- Reuse Mihon download naming rules and accept historical chapter names and externally placed content.
- Never delete or overwrite published remote content automatically; same-name content is replaced only when the user explicitly
