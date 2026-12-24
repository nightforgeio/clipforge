# ClipForge

ClipForge is an offline-first Android screen recorder, video editor and creator toolkit (Kotlin, Jetpack Compose, Media3). Version `0.2.0` supports Android 8.0+ (API 26) and targets Android 15 (API 35).

## Features

- **Recorder**: screen capture with floating controls, facecam overlay, pause/resume, markers, screenshots, auto-stop timer and game profiles.
- **Editor**: timeline editing, filters, crop, text overlays, captions (script timing + Android 13+ offline speech), audio music/voiceover, fades, censor and green-screen effects, shortcuts for YouTube Shorts.
- **Creator tools**: thumbnail/banner/logo design editor, teleprompter, notes, scripts, titles, checklists, calendar reminders and upload-reminder notifications.
- **Video Studio**: compressor, GIF export, reverse video, audio extraction (M4A/WAV), noise reduction, caption export and picture-in-picture player.
- **Library**: browse recordings, exports and designs, save to the public gallery on Android 9 and older with the legacy storage permission, share and manage storage.
- **Backup/restore**: local JSON data backup with zip validation, size limits and restore rollback protection.

## Build

Requirements: JDK 17, Android SDK 35. The Gradle wrapper (Gradle 8.9) is included.

```bash
./gradlew testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Release builds enable R8 and resource shrinking. Signing is only configured when release keystore values are supplied (do not commit secrets):

- `.env`-style environment variables: `CF_KEYSTORE_PATH`, `CF_KEYSTORE_PASSWORD`, `CF_KEY_ALIAS`, `CF_KEY_PASSWORD`.
- Or a local (gitignored) `keystore.properties` with `storeFile`, `storePassword`, `keyAlias`, `keyPassword`.

Optional version override: `CF_VERSION_CODE` environment variable.

## Modules

- `app` — application entry point, navigation, settings, onboarding, home and library wiring.
- `core/ui` — shared Compose theme, strings (English + Hindi resources) and components.
- `core/data` — app graph, JSON persistence, settings, backup/restore, gallery export, GIF/audio utilities.
- `feature/recorder` — recording engine/service, overlay, facecam and screenshot flows.
- `feature/editor` — timeline logic, preview player, effect/export engines and storage manager.
- `feature/creator` — creator tools, design renderer and Video Studio hub.
- `feature/library` — media library UI and view model.

## Notes

- No `INTERNET` permission is requested. Files stay on-device.
- Offline auto-captions require Android 13+ and an installed offline speech model.
- The support QR image placeholder lives at `app/src/main/res/drawable-nodpi/support_qr.png`; replace it with a real QR image before publishing.
- Device QA (recording, overlay privacy, facecam, Media3 effects/export, PiP, widgets/QS tiles) is still required; local CI builds do not replace hardware testing.
- See `PROJECT_NOTES.md` for detailed implementation history and known limitations.
