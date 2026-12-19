<div align="center">

# MihonX

### More sources for reading, clearer control over your cache

[English](README.md) · [简体中文](README.zh-CN.md)

[![Release](https://img.shields.io/github/v/release/xyoye/mihonx?label=release&labelColor=06599d&color=043b69)](https://github.com/xyoye/mihonx/releases)
[![Build](https://img.shields.io/github/actions/workflow/status/xyoye/mihonx/build.yml?label=build&labelColor=27303D)](https://github.com/xyoye/mihonx/actions/workflows/build.yml)
[![License: Apache-2.0](https://img.shields.io/github/license/xyoye/mihonx?labelColor=27303D&color=0877d2)](LICENSE)

</div>

## About

MihonX is an independent fork of [Mihon](https://github.com/mihonapp/mihon). It retains Mihon's manga reader and library
experience while adding remote chapter storage, source-aware reading, and visual reader-cache management. MihonX is intended to
follow each stable Mihon release; the current upstream baseline and integration policy are recorded in the
[Fork maintenance guide](docs/fork-maintenance.md).

MihonX is not affiliated with the Mihon project or any content provider. The application does not include or host content.

The Fork-specific features in MihonX are designed, implemented, and verified by the project author in collaboration with
[OpenAI Codex](https://openai.com/codex/).

## Download

MihonX is distributed only through the [MihonX Releases](https://github.com/xyoye/mihonx/releases) page.

MihonX requires Android 8.0 or later. Release builds use the independent package `com.xyoye.mihon` and do not replace official
Mihon installations. Signature and release identity details are documented in
[MihonX identity and release builds](docs/mihonx-identity.md).

## Major differences from Mihon

- **WebDAV content source:** use WebDAV chapters in addition to Mihon's native content sources.
- **Multi-source reading and synchronization:** read, download, and synchronize chapters across available content sources.
- **Unified reader cache:** share and configure cached content across plugin and third-party reading.
- **Visual cache management:** browse, read, and manage cached manga and chapters in a dedicated interface.
- **Library cloud state:** view and filter the synchronization state of library manga.
- **Independent application identity:** distribute MihonX independently from official Mihon.

MihonX otherwise retains Mihon's core reading, library, tracking, theme, update, and backup capabilities.

## Documentation

- [Fork changelog](CHANGELOG-fork.md) · [中文版](CHANGELOG-fork.zh-CN.md)
- [Fork development guide](docs/fork-development.md)
- [Upstream integration and maintenance](docs/fork-maintenance.md)
- [Application identity and release builds](docs/mihonx-identity.md)
- [Historical plans and verification records](docs/history/README.md)

## Building

Build a debug APK with:

```bash
./gradlew :app:assembleDebug
```

Release builds require the Fork signing configuration described in
[MihonX identity and release builds](docs/mihonx-identity.md). A release build without that configuration remains unsigned.

## Contributing

Issues and pull requests for MihonX should be opened in this repository. Discuss major behavior or architecture changes before
implementation. Changes intended for the upstream project should follow Mihon's
[contribution guide](https://github.com/mihonapp/mihon/blob/main/CONTRIBUTING.md) instead.

## Credits and license

MihonX is built on the work of the [Mihon Open Source Project](https://github.com/mihonapp/mihon) and its contributors.

Copyright © 2015 Javier Tomás<br>
Copyright © 2024 Mihon Open Source Project

Licensed under the [Apache License 2.0](LICENSE).
