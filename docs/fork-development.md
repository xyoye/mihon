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
