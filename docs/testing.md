# Testing

Run these commands at the repository root with the [development toolchain](development.md).

## Local checks and CI

```sh
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug
```

The [Android workflow](../.github/workflows/android.yml) runs on pull requests, pushes to `main` and manual dispatch. Branch protection and release verification use three required checks:

- **secrets** verifies the Gitleaks download against its pinned SHA-256 and scans the history reachable from the checked-out commit with redacted output.
- **verify (build)** builds both debug APKs, runs the JVM tests and lint, and runs the offline release checks below.
- **verify (device)** requires both parallel `instrumentation` jobs to pass. AndroidJUnitRunner divides the suite between two API 36 Google APIs x86_64 emulators. Each uses the portrait size below, gesture navigation and 1× animator duration. Turning animations off can cause gesture tests to skip.

All Gradle jobs validate the wrapper and require [locked dependencies and verified checksums](development.md#updating-dependencies). They reuse cacheable build outputs and rerun the test tasks. Only the build job on pushes to `main` saves Gradle caches. Tagged releases still use a fresh Gradle home with caching disabled.

The jobs have read-only repository access and run without release credentials. The workflow checks SDK package revisions so a runner image change is visible. If a revision check fails, verify the new package and rerun the relevant tests before updating the pin.

Run the release verification tests with Python 3.10 or newer. They use synthetic archives and simulated GitHub responses. They do not sign an APK or contact GitHub.

```sh
python3 -EsB scripts/test_release.py
```

| Check | Report |
| --- | --- |
| JVM tests | `app/build/reports/tests/testDebugUnitTest/index.html` |
| Lint | `app/build/reports/lint-results-debug.html` |
| Instrumentation | `app/build/reports/androidTests/connected/debug/index.html` |

To run the API contract suite against MockWebServer without a live server:

```sh
./gradlew :app:testDebugUnitTest --tests 'vn.tuivoz.app.data.api.ApiContractTest'
```

For changes affecting shrinking, serialization or release configuration, also run `./gradlew :app:assembleRelease` with an HTTPS build origin. See [release signing](development.md#release-signing) before installing the result.

## Device tests

Use a disposable API 36+ emulator with gesture navigation enabled for predictive Back. **Run the suite before signing in manually.** Gradle may uninstall the app, clearing local drafts and sessions. If several devices are attached, set `ANDROID_SERIAL` to the intended emulator first.

```sh
adb devices
./gradlew :app:connectedDebugAndroidTest
```

For a CI failure, open the failed `instrumentation` job for the test log. To reproduce one shard, set `shardIndex` to its job number (`0` or `1`):

```sh
./gradlew --build-cache --dependency-verification=strict \
  -Pandroid.testInstrumentationRunnerArguments.numShards=2 \
  -Pandroid.testInstrumentationRunnerArguments.shardIndex=0 \
  :app:connectedDebugAndroidTest --rerun
```

The Compose suite lives in [app/src/androidTest](../app/src/androidTest/java/vn/tuivoz/app/). `ForumReadFixture` in `ForumExperienceTest.kt` wraps raw fixture data in a v1 envelope. For cache tests, attach a Room-backed read cache explicitly as in `MotionAndLoadingTest.kt`. Use synthetic identities, responses and media. Keep personal data out of fixtures, reports and screen captures.

For a reproducible baseline, use a portrait emulator at **320 × 640 px, 160 dpi, without a display cutout**. Record size, density and cutout when reporting failures:

- `readerHeaderReclaimsItsHeightAndReappearsMidList` expects a 56 dp header. A camera cutout can move the title below the obstruction and increase the measured height.
- `switchesTabsAndReturnsFromSettings` drags from the edge to mid-screen and back to cancel system Back. `rapidSettingsTapsPushOnceAndMotionSurvivesRecreation` needs enough content to scroll the Settings page.
- Use `TestViewport` for simulated phone and tablet sizes that may exceed the emulator window. It scales the layout to fit. Convert dp assertions to pixels with the tested node’s `layoutInfo.density`.

## Manual checks

- Start with a fresh install. Confirm the server suggestion, browse as a guest and check that leaving setup or submitting an invalid address is recoverable.
- Open a thread from a scrolled list. Cancel a Back gesture and then complete one. Confirm the scroll position, loaded pages and selected section survive. Repeat after resizing the window.
- Check the reader and composer with TalkBack, an external keyboard, large text, light and dark themes, reduced motion and the on-screen keyboard in landscape.
- Use a disposable account on a trusted test server for browser sign-in, server switching and [recovery from interrupted writes](configuration.md#recover-a-draft-or-attachment). Verify drafts remain with their original account and server.

## Measure startup and scrolling

Use the guest `perf` variant on a consistent device, server and list. It installs alongside debug. Avoid starting sign-in while both variants can handle the OAuth callback.

```sh
./gradlew :app:installPerf
adb shell am start -S -W -n vn.tuivoz.app.perf/vn.tuivoz.app.MainActivity
adb shell dumpsys gfxinfo vn.tuivoz.app.perf reset
```

After setup, repeat the cold start and record Android's launch timing separately from the time to usable content. Reset frame statistics immediately before the interaction, perform the same scroll gesture on each run and capture the results promptly:

```sh
adb shell dumpsys gfxinfo vn.tuivoz.app.perf framestats
```

Measure the first scroll and a repeat scroll separately. Record device, refresh rate, cache state, sample count and frame deadline misses. The frame history is bounded; use a system trace for longer interactions. Keep raw diagnostics local.
