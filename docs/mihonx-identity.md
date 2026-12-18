# MihonX Identity and Release Builds

## Application identity

| Item | Configuration |
| --- | --- |
| Release application name | MihonX |
| Release package | `com.xyoye.mihon` |
| Debug application name | MihonX Dev |
| Debug package | `com.xyoye.mihon.dev` |
| First branch version | `0.21.3-xyoye.1`, Android `versionCode = 1` |
| Upstream baseline | Mihon `v0.21.3`, preference migration baseline `39` |
| Fork repository | `https://github.com/xyoye/mihon` |

Identity constants are centralized in `gradle/build-logic/src/main/kotlin/com/xyoye/mihon/gradle/ForkIdentity.kt`. The upstream
source namespace is retained; the app layer overrides the existing `app_name` resource and launcher and Moko strings continue to
use the same resource identity.

The release icon changes only the original ring color from `#0058A0` to cyan-blue `#008BA3`; the debug ring uses light cyan
`#80DEEA`. Glyphs, paths, backgrounds, and monochrome layers remain unchanged. Release and official/debug packages install
separately with independent data. Restore library data through backup when needed; no development-version migration is provided.
Shared-storage access is granted separately and download-directory sharing depends on the selected directory.

## Versioning and upstream migration

`VERSION_CODE` controls Android installation upgrades and increments independently for each MihonX release. `REVISION` supplies
the version-name suffix.

`UPSTREAM_VERSION_CODE` is passed separately to the upstream preference migrator and remains in the existing
`last_version_code` preference. Never replace this baseline with the number of Fork releases, or an upstream migration could run
too early or replay during the first upgrade.

Update `UPSTREAM_VERSION_NAME`, `UPSTREAM_VERSION_CODE`, and the maintenance baseline together when integrating an upstream
release. Android `VERSION_CODE` remains independent.

## Release signing

Release builds use `mihonx-signing.properties` and the fixed `mihonxRelease` signing configuration. Debug builds use the standard
Android debug key. When a release key is unavailable, the release build remains unsigned rather than falling back to a debug key.

The local files are:

- `.signing/mihonx-release.p12`: MihonX release private key, RSA 4096.
- `mihonx-signing.properties`: key path, alias, and passwords.

Both files are ignored by Git and readable only by the current user. Back them up together; future upgrades with the same package
require the same private key. Never add the key or its passwords to the repository.

The current certificate SHA-256 fingerprint is
`3cf15127646a9da6372535db404fcedb66ac6ad54ed2135a4191ff4b1e3f2dac`. The fingerprint is public; the key and passwords are not.

Other machines can use `mihonx-signing.properties.example` with the same key. Relative paths resolve from the project root. CI
also supports `MIHONX_SIGNING_STORE_FILE`, `MIHONX_SIGNING_STORE_PASSWORD`, `MIHONX_SIGNING_KEY_ALIAS`, and
`MIHONX_SIGNING_KEY_PASSWORD`. Local configuration takes precedence. Without CI signing, artifacts cannot be distributed as
continuously upgradeable release packages.

CI uploads both signed and `-unsigned` APKs; unsigned artifacts are for checks only.

## Updates, telemetry, and project links

All distribution channels disable automatic updates, official telemetry, and Crashlytics mapping uploads. `-Pdist=ci` and
`-Pdist=github` do not enable them automatically. Direct or forced update checks report no update and do not access official
release services.

About shows the branch version, Fork repository, and upstream release baseline. The release link points to the Fork Releases page.
The upstream privacy policy remains explicitly attributed to the upstream project.

Before adding a custom updater, verify version comparison, artifact selection, and signing consistency, then change
`UPDATER_ENABLED`. The existing upstream third-party login callback protocol remains in use; no external OAuth client was
re-registered.

## Local build

```bash
JAVA_HOME='/Applications/Android Studio Rabbit 2026.2.2.app/Contents/jbr/Contents/Home' ./gradlew :app:assembleRelease
```

The 64-bit release APK is `app/build/outputs/apk/release/app-arm64-v8a-release.apk`.

## Verification

- Debug and release builds passed; the APK names are MihonX Dev and MihonX with packages `com.xyoye.mihon.dev` and
  `com.xyoye.mihon`.
- The release APK certificate matches the fixed local release key and differs from the debug certificate.
- 185 app tests and 5 archive-core JVM tests passed; forced and normal update checks did not call the remote release service.
- A release build generated with `-Pdist=github -Pinclude-telemetry=true -Penable-updater=true` still had updater and telemetry
  disabled.
- The release package was installed on Android 13 device `192.168.2.2:5555`; identity, version, repository, baseline, and hidden
  updater entry were correct. The test directory was `/storage/emulated/0/MihonX`, leaving the existing `app.mihon.dev` data intact.
- Full `./gradlew check` remains blocked by the existing splash missing-default-resource error at
  `presentation-core/src/main/res/values-night/colors.xml:3`. No remote CI release or external OAuth account was used.
