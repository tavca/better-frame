# Building Better Frame

You need JDK 17 or newer and Android SDK 35.

```sh
./gradlew assembleDebug                 # both editions, in app/build/outputs/apk/<edition>/debug/
./gradlew testStandardDebugUnitTest     # unit + Robolectric tests, writes screenshots to app/build/screenshots
./gradlew testBackbuttonDebugUnitTest   # the same for the back button edition, with the tests of its button
./gradlew lintStandardDebug lintBackbuttonDebug
./gradlew assembleRelease               # signed with keystore.properties if present, else the debug key
```

There are two editions with the same package name and signing key, so one installs over the other:

- **standard**, for phones, tablets and TVs.
- **backbutton**, for picture frames without navigation buttons, adds the floating Back/Home button. That is an accessibility service (declared in `app/src/backbutton`), and
  Play Protect blocks downloaded apps that have one.

Library versions are pinned to the last releases that support Android 5.0 (API 21); see `gradle/libs.versions.toml`.

To sign release builds, create a `keystore.properties` file (ignored by git) with `storeFile`, `storePassword`,
`keyAlias` and `keyPassword`.

## How it stays fast

- Photos are decoded, rotated (EXIF) and scaled to the screen **once, while syncing**. A tiny blurred copy is stored next to each one for the background.
- The slideshow uses plain Android Views, not Compose. It holds two image layers, reuses bitmap memory (`inBitmap`), and only animates view properties on hardware layers.
- Low-RAM devices decode in RGB_565 and skip Ken Burns.
- The video player only exists while a video is shown.
- Show counts are written in batches, so the database is not queried again on every slide.

## The built-in updater

The updater reads the newest release from a GitHub-style "latest release" API. It takes the `.apk` asset of its own
edition (`…-backbutton.apk`, or the one without that ending), checks its
size, SHA-256 (where the server gives one), package name, version code and signing key, and installs it with Android's
`PackageInstaller`. Configure it in `gradle.properties` or with `-P` on the command line:

```properties
# false removes the updater, its permissions and its settings
betterframe.selfUpdate=true
# GitHub: https://api.github.com/repos/<owner>/<repo>/releases/latest
# Forgejo/Gitea: https://<host>/api/v1/repos/<owner>/<repo>/releases/latest
betterframe.updateUrl=https://api.github.com/repos/tavca/better-frame/releases/latest
```

Google Play does not allow apps to install updates themselves, so store builds must use `-Pbetterframe.selfUpdate=false`.

## Releasing

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts`, and write `docs/release-notes/<version>.md`.
2. Push a tag `v<versionName>`.

`.github/workflows/release.yml` then checks the tag, runs the tests and lint, builds both APKs and publishes them with their
`.sha256` files. It needs the repository secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`. The key must stay the
same for every release: Android refuses an update signed with another key.

## README screenshots

The screenshots are rendered by a test, with your own photos in one subfolder per album:

```sh
./gradlew testStandardDebugUnitTest --tests '*ReadmeScreenshots*' -PdemoPhotos=/path/to/photos
```

`dashboard.webp` and `launcher.webp` are the pages in `docs/examples`, captured in a desktop browser at 960×600
(the launcher with made-up apps).
