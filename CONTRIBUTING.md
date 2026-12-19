# Contributing to MihonX

Thank you for contributing to MihonX.

## Before starting

- Use this repository for MihonX behavior and Fork-owned features. Changes intended for Mihon itself should be proposed to the
  [upstream project](https://github.com/mihonapp/mihon).
- Search existing issues before opening a report or feature request.
- Discuss major behavior or architecture changes before implementation.
- Read [`AGENTS.md`](AGENTS.md), the [Fork development guide](docs/fork-development.md), and the
  [Fork maintenance plan](docs/fork-maintenance.md).

Contributors should be familiar with Kotlin, Android development, Android Studio, and device or emulator testing.

## Development requirements

- Keep Fork-owned behavior under the Fork namespace and minimize changes to upstream files.
- Use English for project documentation, commit messages, and new Fork-owned comments.
- Add both English baseline and Simplified Chinese resources for user-facing Fork strings.
- Keep commits focused and independently buildable.
- Update both Fork changelogs when a change is user-visible.
- Run `./gradlew check` and affected tests before requesting review. Document any known repository-level failure that prevents the
  full check from completing.
- Verify behavior and UI changes on a device or emulator.

Do not include credentials, signing material, private service addresses, or user data in commits, logs, screenshots, or test
fixtures.

## Pull requests

Describe the user-visible outcome, important design decisions, upstream integration points, and verification performed. Keep
unrelated formatting, renaming, file moves, and cleanup out of the change. Open pull requests against the `mihonx` branch.

By contributing, you agree to follow the [Code of Conduct](CODE_OF_CONDUCT.md) and license your contribution under this
repository's [Apache License 2.0](LICENSE).
