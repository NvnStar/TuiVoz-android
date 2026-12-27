# TuiVoz for Android

TuiVoz is an unofficial Android client for the [voz.vn](https://voz.vn/) forums. It uses the [TuiVoz API v1](https://github.com/TuiVibe/TuiVoz) and a native Kotlin and Jetpack Compose interface in Vietnamese. It runs on Android 8.0 (API 26) and newer.

This independent project has no affiliation with or endorsement from voz.vn.

## What you can do

- Use the suggested server or [self-host your own TuiVoz server](https://github.com/TuiVibe/TuiVoz#deploy).
- View the thread list and a discussion side by side on wider screens.
- Tap a thread to open it or long-press to jump to its last page.
- Resume reading with **Đọc tiếp** or jump to the first unread post.
- Tap a link to open it or long-press to inspect or copy its address.
- Share a post as an image or link through Android’s share menu.
- Recover drafts saved on your device for each account and server.

## Install

1. Open [Releases](https://github.com/NvnStar/TuiVoz-android/releases) and choose a version. Betas are marked **Pre-release**.
2. Download **`TuiVoz-<tag>.apk`** for Android 8.0+. The `unsigned.apk` file is for build verification only.
3. [Verify the signed APK](docs/verification.md#check-the-download-and-signer) before installing it.

**Protect your drafts.** Debug and release builds share the package name `vn.tuivoz.app`. Android requires compatible signing certificates for updates. Uninstalling to switch builds deletes local drafts, and a settings export does not include them. Save important text separately first.

## First launch

On **Chọn máy chủ TuiVoz**, review the suggested server (`https://tuivoz.vercel.app`) or enter [your own deployment](https://github.com/TuiVibe/TuiVoz#deploy). The server handles your forum requests and sign-in exchange. Choose one you trust.

Tap **Tiếp tục** to check the server and browse as a guest. To sign in, open **Tài khoản → Đăng nhập với voz.vn** and follow the prompts in your browser. See [configuration and privacy](docs/configuration.md) for server changes, local history and data sharing.

## Build and run

Install JDK 17, Android SDK Platform 36 and Build Tools 35.0.0. Open the repository root in Android Studio and run **app**, or set `JAVA_HOME` and `ANDROID_HOME` and use the included Gradle wrapper:

```sh
./gradlew :app:assembleDebug
```

The APK is at `app/build/outputs/apk/debug/app-debug.apk`. With a device or emulator connected, `./gradlew :app:installDebug` installs it. On Windows use `gradlew.bat`.

## Guides

| Guide | Topics |
| --- | --- |
| [Configuration and privacy](docs/configuration.md) | Choosing a server, signing in, data sharing and recovering drafts |
| [Development](docs/development.md) | Toolchain, build variants, signing and third-party components |
| [Architecture](docs/architecture.md) | Source map, navigation, sessions, caching and write recovery |
| [Testing](docs/testing.md) | Local checks, device tests, CI and performance measurements |
| [APK verification](docs/verification.md) | Check the signer, build provenance and an independent rebuild |
| [Maintainer releases](docs/releasing.md) | Protected tags, local signing and publication approval |

See [Contributing](CONTRIBUTING.md) to report a bug or propose a change. For security concerns, follow the [private reporting instructions](SECURITY.md).

## License

The original code and documentation in TuiVoz for Android are licensed under the [GNU General Public License, version 3 only](LICENSE) (`GPL-3.0-only`). If you distribute an APK, you must make its corresponding source available under the GPL's terms.

Libraries, theme colors and artwork have their own terms. See [third-party notices](THIRD_PARTY_NOTICES.md). The project license grants no rights to the VOZ name or mark.
