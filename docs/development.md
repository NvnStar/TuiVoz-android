# Development

## Set up the project

The [Gradle settings](../settings.gradle.kts) define one Android application module, `:app`. Open the directory containing `gradlew` in Android Studio. The Android build is self-contained; the web server runs separately.

| Requirement | Version |
| --- | --- |
| JDK and Gradle JVM | 17 |
| Android SDK Platform | 36 |
| Android SDK Build Tools | 35.0.0 |
| Gradle | 8.14.3, supplied by the wrapper |
| Device or emulator | API 26 or later; API 36+ for the full gesture suite |

Set `JAVA_HOME` to the JDK and `ANDROID_HOME` to the SDK. Install packages through Android Studio's SDK Manager or the command-line tools:

```sh
sdkmanager 'platform-tools' 'platforms;android-36' 'build-tools;35.0.0'
./gradlew --version
./gradlew :app:assembleDebug
```

Use `gradlew.bat` in Windows shells. The first build downloads Gradle and dependencies. Keep SDK paths in your environment or local `local.properties`. Versions and plugin aliases live in the [version catalog](../gradle/libs.versions.toml). When upgrading Gradle, update the wrapper files and the distribution checksum together using the [published checksums](https://gradle.org/release-checksums/).

## Choose a build variant

| Command | Application ID | Purpose |
| --- | --- | --- |
| `./gradlew :app:installDebug` | `vn.tuivoz.app` | Development, debug signing and emulator guest reads |
| `./gradlew :app:installPerf` | `vn.tuivoz.app.perf` | Non-debuggable, optimized build with debug signing for profiling |
| `./gradlew :app:assembleRelease` | `vn.tuivoz.app` | Optimized release APK with optional local signing |

`perf` and `release` require an HTTPS build origin. Both enable R8 and resource shrinking; review [the keep rules](../app/proguard-rules.pro) when changing serialization, reflection or persistence. APKs are written under `app/build/outputs/apk/<variant>/`.

Debug and release share an application ID. Android requires compatible signatures for an in-place update. Uninstalling to change signatures removes local app data, including drafts. Use separate devices or a disposable emulator for release checks.

## Release signing

The [app build script](../app/build.gradle.kts) checks for local signing settings when Gradle configures the project. Without them, `:app:assembleRelease` produces an unsigned APK. With valid settings, Gradle can sign the APK automatically. [Check the output](verification.md) before sharing it.

Use a separate development environment without signing credentials for unsigned builds. Keep private signing material outside the checkout, build logs and CI. A locally built APK has no official release status.

For an official release, follow the [maintainer procedure](releasing.md). Its signing step consumes the verified unsigned CI artifact directly and never runs Gradle.

## Updating dependencies

[Gradle locks](../app/gradle.lockfile) record the resolved versions on the app's compile and runtime classpaths, including test variants. [Verification metadata](../gradle/verification-metadata.xml) records SHA-256 checksums for dependencies, plugins, build tools and their metadata. Gradle checks these during normal builds. A failure can indicate a changed artifact, a missing platform-specific tool or an incomplete update.

For an intentional update, review the version change in the [catalog](../gradle/libs.versions.toml) first. Use a clean development environment without signing credentials and the default HTTPS origin so all variants are available. Start with an empty Gradle dependency cache: a warm cache can hide missing checksums for parent POMs and imported dependency constraints.

```sh
./gradlew :app:dependencies --write-locks --write-verification-metadata sha256
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug :app:assembleRelease --write-verification-metadata sha256
```

1. Review the lockfile diff, including transitive changes. Inspect any failed resolutions on the affected classpaths.
2. Compare every new checksum with the artifact from its official repository or the publisher's checksums. Gradle records what it downloads, so generation alone cannot establish trust. Investigate a changed checksum for an existing version before accepting it. Keep the platform-specific AAPT2 checksums for Linux, macOS and Windows in sync.
3. Rerun the [normal checks and device tests](testing.md) without either write flag, including a build with a fresh `GRADLE_USER_HOME`. Changes to instrumentation tooling may require reviewing additional device-test artifacts. Include the lockfile and verification changes in the same pull request as the update.

## Third-party components

The [version catalog](../gradle/libs.versions.toml) lists direct dependencies. Before distributing an APK, check the resolved runtime dependencies for the exact revision being built:

```sh
./gradlew :app:dependencies --configuration releaseRuntimeClasspath
```

Compare the artifacts and their bundled license and `NOTICE` files with the [third-party notices](../THIRD_PARTY_NOTICES.md). Include the applicable texts with the distribution. Confirm permission for artwork and branding separately.

See [configuration](configuration.md) for server overrides and [testing](testing.md) for checks to run before submitting changes.
