<div align="center">

# MihonX

### 让阅读拥有更多来源，让缓存管理清晰可控

[English](README.md) · [简体中文](README.zh-CN.md)

[![Release](https://img.shields.io/github/v/release/xyoye/mihonx?label=release&labelColor=06599d&color=043b69)](https://github.com/xyoye/mihonx/releases)
[![Build](https://img.shields.io/github/actions/workflow/status/xyoye/mihonx/build.yml?label=build&labelColor=27303D)](https://github.com/xyoye/mihonx/actions/workflows/build.yml)
[![License: Apache-2.0](https://img.shields.io/github/license/xyoye/mihonx?labelColor=27303D&color=0877d2)](LICENSE)

</div>

## 项目说明

MihonX 是 [Mihon](https://github.com/mihonapp/mihon) 的独立分支。在保留 Mihon 漫画阅读与书架体验的基础上，
增加远端章节存储、多来源阅读和可视化阅读缓存管理。MihonX 计划跟随 Mihon 的每个正式 Release 更新；
当前上游基线和集成规则记录在 [Fork 维护指南](docs/fork-maintenance.md)中。

MihonX 与 Mihon 项目及任何内容提供方均无从属关系，应用本身不提供或托管内容。

MihonX 的 Fork 功能由项目作者与 [OpenAI Codex](https://openai.com/codex/) 协作完成设计、实现和验证。

## 下载

MihonX 仅通过 [MihonX Releases](https://github.com/xyoye/mihonx/releases) 页面发布。

MihonX 要求 Android 8.0 或更高版本。正式包使用独立包名 `com.xyoye.mihon`，不会覆盖官方 Mihon。
签名和应用身份信息见 [MihonX 应用身份与发布构建](docs/mihonx-identity.md)。

## 相比 Mihon 的主要变化

- **WebDAV 内容源：**在 Mihon 原生内容源之外使用 WebDAV 章节。
- **多来源阅读与同步：**在不同内容源之间阅读、下载和同步章节。
- **统一阅读缓存：**插件源和第三方源共用可配置的阅读缓存。
- **可视化缓存管理：**通过独立页面查看、阅读和管理漫画缓存。
- **书架云状态：**查看并筛选书架漫画的同步状态。
- **独立应用身份：**MihonX 与官方 Mihon 独立安装和发布。

除此之外，MihonX 保留 Mihon 的核心阅读、书架、追踪、主题、更新和备份能力。

## 文档

- [Fork 中文变更记录](CHANGELOG-fork.zh-CN.md) · [English](CHANGELOG-fork.md)
- [Fork 开发指南](docs/fork-development.md)
- [上游集成与维护](docs/fork-maintenance.md)
- [应用身份与发布构建](docs/mihonx-identity.md)
- [历史计划与验证记录](docs/history/README.md)

## 构建

使用以下命令构建调试包：

```bash
./gradlew :app:assembleDebug
```

正式构建需要按照 [MihonX 应用身份与发布构建](docs/mihonx-identity.md)配置 Fork 签名；未配置时只会生成未签名产物。

## 参与开发

MihonX 的问题和 Pull Request 应提交到本仓库。涉及主要行为或架构的修改，请先讨论设计。
如果修改目标是上游 Mihon，请遵循 Mihon 的
[贡献指南](https://github.com/mihonapp/mihon/blob/main/CONTRIBUTING.md)。

## 致谢与许可

MihonX 基于 [Mihon Open Source Project](https://github.com/mihonapp/mihon) 及其贡献者的工作构建。

Copyright © 2015 Javier Tomás<br>
Copyright © 2024 Mihon Open Source Project

本项目使用 [Apache License 2.0](LICENSE) 许可。
