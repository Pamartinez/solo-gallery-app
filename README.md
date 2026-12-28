# Solo Gallery (Android apps)

The source of my Android gallery apps, **Solo Photos** and **Solo Videos**, built with Kotlin and Jetpack Compose. Each app shows one kind of media only. The website is in the [solo-gallery](https://github.com/Pamartinez/solo-gallery) repo.

The Gradle project is named `Video-Image-Libraries`, and its modules are:

| App | Shows | Package | Play Store name (planned) |
|---|---|---|---|
| `image-library` | Images only | `com.imagelibrary` | Solo Photos |
| `video-library` | Videos only | `com.videolibrary` | Solo Videos |
| `gallery-transfer-library` | Uploads device media to Dropbox | `com.gallerytransferlibrary` | Not published |

Solo Photos and Solo Videos keep everything on the device. They have no accounts, analytics, ads or network calls.

## Features

- Folder (album) browsing in grid and list views
- Groups, which collect albums into nested collections
- Independent sort orders per view, plus drag-to-reorder
- Copy, move, rename and delete, with file conflict handling (keep both, replace, skip)
- Hide and unhide folders
- Search
- Backup and restore of settings and groups
- USB drive support through the Storage Access Framework
- Photos: zoomable carousel viewer. Videos: instant player with cached thumbnails and previews

## Project layout

```
common/                    Shared data layer, UI components, screens, USB, backup, Dropbox client
image-library/             Image gallery app (Solo Photos)
video-library/             Video gallery app (Solo Videos)
gallery-transfer-library/  Uploads device media to Dropbox (not published)
gallery-transfer-library/  Dropbox bulk and auto upload app
docs/                      Design notes and feature docs, by area
scripts/                   verify-consistency.ps1
apk/                       Latest debug APKs
```

Anything both galleries need goes in `common`. The image and video apps must behave the same for every shared operation. The only differences allowed are the media type, the viewer or player, and settings specific to one media type. Run the consistency check after changing either app:

```powershell
./scripts/verify-consistency.ps1
```

## Requirements

- Android Studio with JDK 17 or newer
- Android SDK 36 (min SDK 31, Android 12)
- AGP 9.2, Kotlin 2.2

## Build and install

```powershell
# Build
./gradlew :image-library:assembleDebug :video-library:assembleDebug

# Install on a connected device
./gradlew :image-library:installDebug :video-library:installDebug

# Unit tests (none written yet)
./gradlew test
```

Debug builds use an `.debug` package suffix, so they install alongside release builds.

## Versioning

The version lives in [`common/src/main/java/com/common/AppVersion.kt`](common/src/main/java/com/common/AppVersion.kt). It is shown as `VERSION.BUILD` (for example `1.4.35`) on every About screen.

- Bump `BUILD` before every install.
- On every push to `main`, reset `BUILD` to 0 and raise `VERSION` by 0.1.
- Keep `versionName` and the debug `versionNameSuffix` in all three `build.gradle.kts` files in sync with `AppVersion`.

The full contributor rules are in [`.github/copilot-instructions.md`](.github/copilot-instructions.md).

## Links

- Website, privacy policy and support: https://pamartinez.github.io/solo-gallery/
- Contact: Pablo Martinez, sologallery.apps@outlook.com
