# Fork Changelog

This file records user-visible changes owned by the Fork. See the official Mihon release notes for upstream changes.

## Unreleased

### Added and improved

- Protect WebDAV passwords with Android Keystore; never write them to ordinary preferences or logs.
- Reuse Mihon download naming rules and accept historical chapter names and externally placed content.
- Never delete or overwrite published remote content automatically; same-name content is replaced only when the user explicitly
  enables overwrite.
