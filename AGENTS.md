# Mihon Fork Project Rules

## Required context

- Before writing or reviewing code, comments, project documentation, or Git history, read
  `/Users/ye/.agents/skills/xyoye-code-standards/SKILL.md` and load only the referenced rules needed for the task.
- Before planning a feature or integrating an upstream release, read
  [`docs/fork-maintenance.md`](docs/fork-maintenance.md) and [`docs/fork-development.md`](docs/fork-development.md).
- Rules introduced by future upstream releases remain effective. When resolving the first conflict with an upstream
  `AGENTS.md`, keep the upstream rules and retain these Fork-specific rules as an additional layer.

## Development language

- Fork development collaboration uses English for project documentation, design notes, test records, delivery summaries,
  and Git commit messages.
- Commit message titles and bodies use English. Keep commands, paths, code identifiers, and technical terms without a
  precise English alternative unchanged.
- New comments use English. When modifying existing logic, update only comments directly related to the change.
- Do not translate or rewrite untouched upstream comments merely for language consistency.
- Comments must explain business reasons, design decisions, or non-obvious constraints rather than mechanically restating
  the code. Do not document assumptions that have not been confirmed.
- Upstream documentation keeps its original language unless it is Fork-owned or explicitly included in the task.

## Product internationalization

- The English development language does not change the product's internationalization requirements. Never hard-code
  user-facing Chinese text in Kotlin, Java, or layout files.
- User-facing strings continue to use the existing `i18n` resource system. Put the English baseline in
  `base/strings.xml` and Simplified Chinese translations in `zh-rCN/strings.xml`.
- Every new Fork feature must provide at least an English baseline and a Simplified Chinese translation while preserving
  the fallback and translation workflow for other languages.
- Do not remove or bypass upstream language resources or change the default fallback mechanism.

## Upstream integration

- Integrate only upstream release tags. Do not merge upstream `main` into the Fork development branch.
- Fetch tags from the official `mihonapp/mihon` remote and confirm that the target tag descends from the current upstream
  baseline before merging.
- If the ancestry check fails, stop and plan a new baseline migration instead of forcing the merge.
- Perform each upstream update on an `upgrade/<tag>` branch and merge it into `develop` only after verification.
- When skipping releases, merge only the newest target tag after confirming its ancestry; intermediate releases are already
  included in its history.

## Fork changes

- Put Fork-owned implementations in an independent package or module when practical.
- Keep modifications to upstream files small and limited to explicit integration points.
- Do not mix broad formatting, renaming, file moves, or unrelated cleanup into feature work.
- Prefix new resources with the Fork prefix to avoid collisions with upstream resources.
- Keep commits focused and independently buildable so they can be replayed, located, or reverted during upstream merges.
- Record user-visible Fork changes in `CHANGELOG-fork.md` and `CHANGELOG-fork.zh-CN.md`; do not modify the upstream
  changelog unless the task explicitly requires it.

## Verification

- Run `./gradlew check` before considering a code change complete.
- For behavior or UI changes, use a device or emulator to cover all affected paths and relevant boundary cases.
- Delivery summaries must list executed commands, observed results, and anything that could not be verified.
