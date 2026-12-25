# Third-party notices

The Android project's [GPL-3.0-only license](LICENSE) covers its original code and documentation. Each third-party component retains its own license. Neither these notices nor the project license grant permission to use third-party branding.

## Android libraries

The [version catalog](gradle/libs.versions.toml) and [app module](app/build.gradle.kts) identify direct dependencies and their uses. The following library families use the [Apache License, Version 2.0](docs/licenses/Apache-2.0.txt):

| Component | Use in the Android app |
| --- | --- |
| [AndroidX](https://developer.android.com/jetpack/androidx), including Jetpack Compose, Material 3, Activity, Navigation, Lifecycle, Core and Browser | Interface, navigation, Android integration and browser tabs |
| [Compose Multiplatform](https://github.com/JetBrains/compose-multiplatform) and JetBrains AndroidX lifecycle modules | Shared Compose and lifecycle dependencies |
| [Material Design Icons](https://github.com/google/material-design-icons) | Interface icons supplied through Compose |
| AndroidX Room, DataStore and Security Crypto | Local database, preferences and session storage |
| [Kotlin](https://github.com/JetBrains/kotlin), [kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines) and [kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization) | Runtime, asynchronous work and JSON |
| [OkHttp](https://github.com/square/okhttp) and [Okio](https://github.com/square/okio) | HTTP and I/O |
| [Coil](https://github.com/coil-kt/coil) and [Accompanist Drawable Painter](https://github.com/google/accompanist) | Image loading and rendering |
| [AppAuth for Android](https://github.com/openid/AppAuth-Android) | Browser-based authorization |
| [Tink](https://github.com/tink-crypto/tink-java), [Gson](https://github.com/google/gson), [Guava ListenableFuture](https://github.com/google/guava), [JetBrains annotations](https://github.com/JetBrains/java-annotations) and [JSpecify](https://github.com/jspecify/jspecify) | Supporting libraries and annotations |

DataStore Preferences also uses a repackaged [Protocol Buffers](https://github.com/protocolbuffers/protobuf) runtime. The [DataStore artifact metadata](https://dl.google.com/dl/android/maven2/androidx/datastore/datastore-preferences-external-protobuf/1.1.7/datastore-preferences-external-protobuf-1.1.7.pom) identifies its [BSD 3-Clause license](docs/licenses/protobuf.txt).

## Theme, artwork and forum content

- The optional dark theme uses colors from [Catppuccin Mocha](https://catppuccin.com/palette/). Copyright (c) 2021 Catppuccin. See the [MIT license](docs/licenses/catppuccin.txt).
- The [launcher and forum mark](app/src/main/res/drawable/ic_voz_mark.xml) and [setup icon](app/src/main/res/drawable/ic_tuivoz.xml) share the first vector path of the [VOZ artwork in the TuiVoz web project](https://github.com/TuiVibe/TuiVoz/blob/e17b68a7ac99995b74b7901d5eadc4d9bcb49e0b/public/assets/img/voz-lockup.svg). The web project declares [GPL version 3](https://github.com/TuiVibe/TuiVoz/blob/e17b68a7ac99995b74b7901d5eadc4d9bcb49e0b/LICENSE). Permission to use the mark must be established separately.
- Forum names, posts, avatars, reactions and linked media belong to their respective rights holders. The Android client is independent of voz.vn.

## Build and test tools

The [Gradle wrapper](https://github.com/gradle/gradle/tree/v8.14.3/gradle/wrapper) carries the Apache License, Version 2.0. [JUnit 4](https://github.com/junit-team/junit4/blob/r4.13.2/LICENSE-junit.txt) uses the Eclipse Public License 1.0. AndroidX Test, Compose testing tools and OkHttp MockWebServer use Apache 2.0.

Before distributing an APK, [review the resolved dependencies](docs/development.md#third-party-components) and include the applicable license and attribution files for that build.
