# MihonX Identity and Release Builds

This document records the stable application identity and release requirements for MihonX. Point-in-time build and device
results belong in release notes or historical verification records.

## Application identity

| Item | Configuration |
| --- | --- |
| Release application name | MihonX |
| Release package | `com.xyoye.mihon` |
| Debug application name | MihonX Dev |
| Debug package | `com.xyoye.mihon.dev` |
| First Fork version | `0.21.3-xyoye.1`, Android `versionCode = 1` |
| Initial upstream baseline | Mihon `v0.21.3`, preference migration baseline `39` |
| Fork repository | `https://github.com/xyoye/mihonx` |

Identity constants are centralized in `gradle/build-logic/src/main/kotlin/com/xyoye/mihon/gradle/ForkIdentity.kt`. The upstream
source namespace remains unchanged; release and debug packages use independent application IDs and data directories. Moving data
between Mihon, MihonX, and development builds requires the normal backup and restore flow.

## Versioning and upstream migration

Android `VERSION_CODE` increments independently for every MihonX release. `REVISION` supplies the Fork revision in the displayed
version name.

The release tag matches the version name with a leading `v`, for example `v0.21.3-xyoye.1`. Tags are immutable release
identifiers and are never reused.

`UPSTREAM_VERSION_CODE` is maintained separately for upstream preference migrations. Never replace it with the number of MihonX
releases, because doing so could run an upstream migration too early or repeat it during a later upgrade.

When integrating an upstream release, update `UPSTREAM_VERSION_NAME`, `UPSTREAM_VERSION_CODE`, and the baseline in
[`fork-maintenance.md`](fork-maintenance.md) together. Continue the MihonX Android version sequence independently.

## Release signing

Release builds use the fixed `mihonxRelease` signing configuration. Debug builds continue to use the standard Android debug key.
If no release signing configuration is available, release builds remain unsigned and never fall back to a debug key.

Local signing uses two ignored files:

- `.signing/mihonx-release.p12`: the MihonX release private key.
- `mihonx-signing.properties`: key path, alias, and passwords.

Back up both files securely. Never commit private keys or passwords. Every continuously upgradeable release of
`com.xyoye.mihon` must use the same key.

The release certificate SHA-256 fingerprint is
`3cf15127646a9da6372535db404fcedb66ac6ad54ed2135a4191ff4b1e3f2dac`.

Other machines may copy `mihonx-signing.properties.example` and provide the same private key. CI may instead use
`MIHONX_SIGNING_STORE_FILE`, `MIHONX_SIGNING_STORE_PASSWORD`, `MIHONX_SIGNING_KEY_ALIAS`, and
`MIHONX_SIGNING_KEY_PASSWORD`.

## Distribution, updates, telemetry, and project links

GitHub Releases is the only supported MihonX distribution channel. MihonX disables the official Mihon updater, telemetry, and
Crashlytics mapping uploads. About and release links point to the Fork repository while the upstream baseline remains visible
and attributed to Mihon.

Before introducing a MihonX updater, verify version comparison, ABI artifact selection, release signing consistency, and rollback
behavior, then enable it through the centralized Fork build configuration.

## Local builds

Build a debug APK:

```bash
./gradlew :app:assembleDebug
```

Build signed release APKs after configuring the release key:

```bash
./gradlew :app:assembleRelease
```

The 64-bit output is `app/build/outputs/apk/release/app-arm64-v8a-release.apk`. Verify its package, ABI, and signing certificate
before distribution.
