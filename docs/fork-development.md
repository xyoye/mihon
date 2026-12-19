# Fork Development Guide

This document records stable development boundaries for MihonX. Product behavior belongs in the README and Fork changelogs;
temporary implementation plans and point-in-time verification reports belong in [`docs/history/`](history/README.md).

## Goals

Fork development should keep new behavior identifiable, keep upstream modifications small, and preserve a practical path for
integrating future Mihon release tags.

## Major Fork areas

MihonX currently extends Mihon in four major areas:

- **WebDAV content source:** remote chapter discovery, reading, synchronization, and downloads through WebDAV.
- **Multi-source reading and cache:** ordered loading across local downloads, reader cache, third-party sources, and plugins, with
  a shared disk cache and visual management by manga, source, and chapter.
- **Library synchronization state:** remote coverage refresh, badges, and filters without importing remote-only manga into the
  local library.
- **Independent application identity:** Fork-owned package names, versioning, signing, release links, and update and telemetry
  policy.

The [Fork changelog](../CHANGELOG-fork.md) is the canonical summary of user-visible behavior. Do not turn this guide into an
exhaustive list of screens, classes, retry thresholds, or completed test cases.

## Ownership and integration boundaries

- Put Fork-owned behavior under the `com.xyoye.mihon` namespace whenever practical.
- Keep upstream screens responsible for their existing layout, navigation, and lifecycle. Connect Fork behavior through small
  state, action, navigation, or loading interfaces.
- Keep source protocols, transfer queues, matching rules, cache policy, and Fork configuration in Fork-owned code.
- Reuse upstream interfaces when they already express the required behavior; do not copy complete upstream screens merely to
  make ownership visually separate.
- Create a separate Gradle module only when the boundary is stable or the implementation is large enough to justify additional
  build configuration.
- Keep Fork build identity and release configuration centralized.
- Prefix new Android and i18n resources with the Fork prefix to reduce collisions during upstream integration.
- Preserve source attribution, copyright, and license information when adapting external code.

Detailed behavior should be enforced by focused tests near the owned implementation. Non-obvious integration constraints may be
documented beside the relevant code or in a dedicated current architecture document when they cannot be expressed clearly by
tests.

## Development language and internationalization

Fork documentation, design notes, test records, delivery summaries, commit messages, and Fork-owned comments use English. Do not
translate untouched upstream comments solely for consistency.

Development language does not limit product languages. User-facing text must use the existing i18n resources:

- Put the English baseline in `i18n/src/commonMain/moko-resources/base/strings.xml`.
- Put the Simplified Chinese translation in `i18n/src/commonMain/moko-resources/zh-rCN/strings.xml`.
- Preserve upstream fallback and translation behavior for other languages.

## Feature workflow

For each focused feature or behavior change:

1. Start from the current Fork integration branch.
2. Identify the smallest set of upstream integration points before implementation.
3. Keep owned logic in the Fork namespace and add focused tests.
4. Avoid unrelated formatting, renaming, file moves, or cleanup.
5. Run `./gradlew check` and the affected module tests.
6. Verify behavior and UI changes on a device or emulator.
7. Update both Fork changelogs when behavior is user-visible.
8. Keep commits focused and independently buildable.

Application identity changes, upstream upgrades, and feature behavior should remain separate whenever they can be verified
independently.

## Related documents

- [Fork maintenance plan](fork-maintenance.md): upstream release integration, conflict handling, and release verification.
- [MihonX identity and release builds](mihonx-identity.md): package identity, versioning, and signing.
- [Historical records](history/README.md): completed plans and point-in-time verification reports that are not current product
  specifications.
