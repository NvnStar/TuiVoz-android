# Contributing to TuiVoz for Android

## Report a problem

Search existing issues first. For a new report, include the app version or source revision, Android version, whether you were browsing as a guest, and the shortest steps that show the problem. Describe what you expected and what happened instead. For layout problems, include the window size, orientation and font scale.

Use sample content and remove names, private messages, server addresses and sign-in details. Avoid attaching raw logs, settings exports or network captures. Follow [Security](SECURITY.md) for anything that might expose data or affect account safety.

For a feature request, describe the task you are trying to complete and where the current experience gets in the way. Discuss changes to the API, storage or sign-in flow before starting a large implementation.

## Prepare a change

Submit only work you have the right to contribute under [GPL-3.0-only](LICENSE). Identify any third-party material and its license in the pull request.

1. Follow [Development](docs/development.md) to set up JDK 17 and the Android SDK. Build from the repository root with the Gradle wrapper.
2. Keep the change focused. Match the existing Vietnamese UI labels and add a regression test for behavior changes. Use synthetic users, posts and media in fixtures and screenshots.
3. Review the [architecture](docs/architecture.md) when changing server selection, sessions, caches or drafts. Check that switching accounts and returning with Back preserve the correct user's data.
4. Check the origin and reuse terms of any new code, artwork or dependency. Include the relevant attribution in [third-party notices](THIRD_PARTY_NOTICES.md).

## Verify and describe the change

For Android changes, run the [local checks](docs/testing.md#local-checks-and-ci). For UI or navigation changes, also run the relevant [device tests](docs/testing.md#device-tests) on a disposable emulator. For documentation changes, check links and commands against the current project.

In the pull request, describe the problem, the change, how you tested it and any checks you could not run. Include a redacted screenshot for visible changes when it helps explain the result.
