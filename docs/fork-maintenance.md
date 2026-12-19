# Fork Maintenance Plan

This repository extends a stable Mihon release while keeping future upstream release integration practical. Upstream release
tags are the only supported integration sources. The upstream `main` branch may be inspected for research, but must not be
merged into `mihonx`.

## Current baseline

- Upstream repository: `mihonapp/mihon`
- Fork repository: `xyoye/mihonx`
- Fork integration and default branch: `mihonx`
- Current upstream baseline: `v0.21.3`
- Fork application: MihonX, release package `com.xyoye.mihon`; see [MihonX identity and release builds](mihonx-identity.md).

Update the baseline recorded here in the same change set as every upstream release upgrade.

## Upstream release cadence

MihonX is intended to evaluate and integrate every stable Mihon release. Only official release tags are integration sources;
`upstream/main` remains read-only research and is never merged into the Fork.

## Fork release tags

Every published MihonX version is identified by an annotated tag in the form
`v<upstream-version>-xyoye.<revision>`, matching the Android version name with a leading `v`. For example, version
`0.21.3-xyoye.1` uses tag `v0.21.3-xyoye.1`.

Create release tags only from a verified stable commit. Never move, replace, or reuse a published tag. Android `VERSION_CODE`
continues increasing across upstream baselines; the Fork revision may restart at `1` after moving to a new upstream release.

## Remote repositories and branch roles

Use `origin` for the Fork and `upstream` for the official repository:

```bash
git remote add upstream git@github.com:mihonapp/mihon.git
git fetch upstream --prune --tags
```

| Branch or reference | Role |
| --- | --- |
| `upstream` release tags | Immutable upstream integration points |
| `upstream/main` | Read-only research; never an integration source |
| `mihonx` | Long-lived Fork integration and default branch |
| `feature/<name>` | One Fork feature or focused change |
| `upgrade/<tag>` | Temporary upstream release integration branch |
| `release/<version>` | Optional stable Fork release branch |

Never commit Fork changes directly on an upstream tracking branch or move an upstream tag.

## Integrating an upstream release

For a current baseline `v0.21.3` and target `v0.21.4`:

1. Confirm that `mihonx` is clean.
2. Fetch the latest upstream commits and tags.
3. Confirm that the target release descends from the current baseline.
4. Create an upgrade branch from `mihonx`.
5. Merge the target tag with an explicit merge commit.
6. Resolve conflicts by ownership without mixing unrelated cleanup.
7. Run all required verification.
8. Update the baseline recorded in this document.
9. Merge the verified upgrade branch into `mihonx`.

```bash
git fetch upstream --prune --tags
git merge-base --is-ancestor v0.21.3 v0.21.4
git switch -c upgrade/v0.21.4 mihonx
git merge --no-ff v0.21.4
./gradlew check
```

A zero exit status from the ancestry check means the merge can follow this process. A non-zero status means the histories
have diverged; create a branch from the new tag and plan a controlled replay instead of forcing the merge.

When skipping several releases, merge only the newest target tag after confirming ancestry because its history already includes
the intermediate releases.

## Conflict principles

Resolve conflicts according to ownership:

- Preserve upstream behavior by default unless an explicit Fork requirement needs to override it.
- Reconnect Fork behavior through the smallest practical integration point.
- If one Fork area repeatedly conflicts, use the upgrade to identify a boundary and move independent logic out of upstream files.
- Do not mix optional refactoring into conflict resolution.
- Check database migrations, backup formats, preference keys, dependency injection, and navigation separately because mistakes
  in these areas can damage data or prevent startup.

The current baseline does not contain an upstream `AGENTS.md`. If a future release introduces one, keep its rules and append
these Fork-specific rules; keep the detailed process in `docs/`.

## Verification requirements

After all applicable checks:

- Run `./gradlew check`.
- Run unit tests for affected modules.
- Build a release APK.
- Regress Fork behavior on a device or emulator.
- Smoke-test upstream behavior touched by conflicts.
- Check migration and backup/restore flows when database structures change.
- Confirm that application identity, update services, analytics, and crash reporting still point to Fork infrastructure or are disabled.

Delivery notes must list unverified devices, Android versions, feature paths, and external services.

## Rollback and traceability

- Keep each Fork commit focused and independently buildable.
- Use English for Fork commit messages, with commands, paths, code identifiers, and technical terms preserved as needed.
- Do not rewrite shared or published upgrade history.
- Use release tag names that cannot be confused with official Mihon releases.
- Record the corresponding upstream tag in Fork release notes.
