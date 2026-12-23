# ClipForge notes
Android app (Kotlin, Compose). Modules: app, core/ui, core/data, feature/{library,recorder,editor,creator}.
Build: Gradle 8.9, JDK 17. Gradle wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.jar`) is included: `./gradlew :app:assembleDebug`.
## Status
**Build: PASSING (CI, 2026-12-23).** Verified via GitHub Actions run 51260871964.
Fixed so the debug build passes:
- `feature/creator` was missing `import androidx.compose.runtime.saveable.rememberSaveable` in CreatorHub.kt and CreatorTools.kt (22 + 74 compile errors).
- `feature/creator` was missing `import androidx.compose.foundation.gestures.scrollBy` in CreatorTools.kt (Unresolved reference 'scrollBy').
No features removed; only missing imports added.
## Pending device QA
1. Test the built APK on a real phone (Realme 9 Pro 5G target): recording, overlay privacy, facecam, editor effects, export engines, offline captions model availability, PiP, widget, QS tiles.
2. Offline auto captions need Android 13+ and an on-device speech model installed by the system; script auto-timing fallback works on every supported Android version.
Note: each CI debug build has a new signing key, so uninstall the old APK before installing a new one.

## Section 1 — Logo and splash (compile check: PASS)
- Added original vector "forge frame + play spark" mark: `core/ui/.../cf_logo_mark.xml` (full mark), `ic_launcher_foreground.xml`, and a dedicated monochrome adaptive-icon vector.
- Added `androidx.core:core-splashscreen:1.0.1` and `Theme.ClipForge.Starting` with dark/light splash backgrounds; `MainActivity` calls `installSplashScreen()`.
- Added reusable `BrandLogo` composable in `core:ui`. Bumped `versionName` to `0.2.0`.

## Section 2 — Hide controls from recordings (compile + new unit tests: PASS; phone check pending)
- Floating control bubble now uses `FLAG_SECURE` by default (toggleable). It is a normal non-secure display omission technique and does not paint a black rectangle into the app beneath it. Watermark and draw layer intentionally stay non-secure so they still appear in videos.
- Android 14+ default `SINGLE_APP` mode uses `MediaProjectionConfig.createConfigForUserChoice()` so the user can select "A single app" in Android's prompt (public API cannot force preselection); Full Screen uses `createConfigForDefaultDisplay()`. Android <14 falls back with a clear message.
- Added bubble Hide button, notification Hide/Show toggle (`ACTION_HIDE_CONTROLS` / `ACTION_SHOW_CONTROLS`) so hidden controls are always recoverable, and inactivity auto-fade (off/3/5/10s) to 24% opacity with drag clamping so the handle cannot be lost off-screen.
- Existing notification Pause/Marker/Replay/Stop retained with Stop moved earlier for collapsed visibility. Added separate `PauseTileService` QS tile for Pause/Resume while original tile remains Start/Stop.
- Fixed lazy coroutine start race in service session assignment, partial engine/writer cleanup on early failures, and stored auto-stop hook.
- Honest caveats documented in `rec_privacy_honest_note`: OEM FLAG_SECURE differences, intentional watermark/drawing, system Show taps, and pre-start consent UI. Needs Realme 9 Pro 5G device verification.

## Section 3 — Professional UI (compile check: PASS; device visual QA pending)
- New Material 3 light/dark color system, rounded surfaces, typography and max-960dp centered `CfScreen` content for large screens/tablets.
- Adaptive navigation: 5 destinations (Home, Record, Edit, Library, Create), bottom bar on compact screens and NavigationRail at >=600dp. Home dashboard adds hero brand card, live recording controls, quick tools, dismissible What's New card, storage snapshot and recent recordings.
- Redesigned recorder screen into status hero + grouped cards, with capture scope/privacy, auto-fade, facecam settings, noise reduction, auto-stop timer and game profiles UI.
- Library redesigned with byte summary, audio items/icons, Play in app (PiP callback from app module, avoiding library->editor coupling) and studio shortcuts; thumbnails bounded by bytes (6 MiB).
- Added `PlayerActivity` with real Android Picture-in-Picture (`supportsPictureInPicture=true`), open-source `LicensesScreen` and `WhatsNewScreen`, and brand logo on onboarding page 1. Added CAMERA permission and rationale UI for facecam.
- Creator hub links directly to the complete Video Studio (`VideoToolsHub.kt`) with 10 working tools and run/cancel/progress/retry/gallery/share/editor flows.

## Section 4 — Optimization & stability (compile + all unit tests: PASS; phone thermal/audio QA pending)
- Audio capture rewritten to non-blocking 20 ms scheduled mixing with independent `PcmSourceBuffer` ring buffers (a slow mic can no longer block game-audio reads), continuous sample-count PTS, clean EOS drain and `NoiseSuppressor` / `AcousticEchoCanceler` effects when device-supported. Audio pipeline failure now raises a visible warning while video continues instead of only logging.
- Fixed leaked `cf-proj-cb` HandlerThread and unregistered MediaProjection callback in `ScreenRecorderEngine`.
- Debounced `SettingsRepository` JSON/fsync writes by 150 ms and cancel stale writes on restore (slider drags no longer enqueue dozens of disk writes).
- Replay buffer byte cap lowered 96 MiB -> 48 MiB; writer queue capacity 900 -> 180 samples with existing keyframe resync and bitrate drop-pressure guard. Removed `largeHeap`. Added `onTrimMemory` thumbnail cache eviction and size-bounded thumbnail LruCache (6 MiB).
- Release build now enables R8 and resource shrinking with serialization keep rules. Added `FOREGROUND_SERVICE_CAMERA` manifest declaration for facecam.
- Added Gradle wrapper JAR/scripts for local builds and updated GitHub Actions to run `testDebugUnitTest` before `assembleDebug` (and `permissions: contents: read`).

## Section 5 — Features (compile + 92 unit tests + assembleDebug/assembleRelease: PASS; phone QA pending)
Implemented on real engines/framework APIs:
- Facecam: Camera2 non-secure draggable rounded overlay (size presets, double-tap front/back flip, mirror/orientation matrix, failure auto-removal so no dead black box is recorded). Requires Camera + overlay permission. Because Android single-app capture excludes overlays by design, facecam sessions automatically use full-screen capture with a notice. Device QA required for Camera2 preview orientation/layer capture.
- Screenshots: one-shot consent activity + foreground service (mediaProjection type), RGBA plane stride handling, PNG save to Library and public gallery, QS tile. Blocked during active recording with an explanation (use editor freeze-frame for recording frames).
- Show touches guide: live system `show_touches` status, Developer options launcher with fallback, copyable ADB command and explanation that Android's touch dot is captured in full-screen video.
- Video studio hub (in Create tab and Library shortcuts) with 10 working entries: Video compressor (Media3 Transformer), GIF export (pure Kotlin GIF89a RGB332/LZW writer, Pillow externally verified frames/colours), true Reverse video (reverse-timestamp frame decode + MediaCodec YUV420 input; silent audio), Blur/mosaic/solid censor (custom GLSL GL effect with position/size/strength), Chroma-key green screen (custom GLSL GL effect with key colour/tolerance and colour or image background), Audio extractor (lossless AAC M4A copy, MediaCodec WAV fallback), Noise reduction (90 Hz high-pass + smooth expander on export; mic NoiseSuppressor/AEC on recording), Offline captions (on-device SpeechRecognizer via EXTRA_AUDIO_SOURCE pipe, English/Hindi tags, produces captioned MP4 + SRT; Android 13+ and installed offline model required), Picture-in-Picture player launcher (internal PlayerActivity PiP + auto-PiP on Home while playing), Storage manager.
- Editor integrations: Censor and Green Screen tools with preview + export effects, Before/After preview toggle, Hindi quick text presets, offline auto-caption generation with progress/cancel/error mapping plus script auto-timing fallback, Audio noise reduction toggle, One-tap Shorts export (1080p 9:16, lifts captions above Shorts UI without mutating draft), Highlight project from recording markers (marker sidecar imported automatically; Flag toolbar button in Editor and Library menu shortcut).
- Game profiles (apply, save current, optional package launch, delete custom; defaults protected) and auto-stop timer (non-paused recorded minutes) integrated into recording service and UI.
- Home screen App Widget with Record/Open, Screenshot and conditional Stop actions, live phase status and explicit refresh updates from RecordingService.

## Section 6 — About and credits (lint + unit tests + debug/release build: PASS)
- Settings has an About card with the original brand logo (`BrandLogo`), app version (`0.2.0`), exact credit text `Developed by KaizenFF`, and YouTube handle `@kaizenff.official` linking to `https://www.youtube.com/@kaizenff.official` via external `ACTION_VIEW` (with a Snackbar fallback if no browser/handler is available).
- Includes a dedicated Open-source licenses screen (`LicensesScreen`) backed by `app/src/main/res/raw/oss_licenses.txt` (Apache 2.0 text plus Kotlin, kotlinx.coroutines/serialization, AndroidX, Jetpack Compose, Material, and Media3 notices; JUnit EPL note for test-only dependency). Verified `res/raw/oss_licenses.txt` survives release resource shrinking.
- Includes a clear privacy note (`settings_privacy_*` strings): no `INTERNET` permission is requested, recordings/edits stay local, offline captions use the device on-device recognizer, and feedback is sent only through a user-initiated share sheet. What’s New (`WhatsNewScreen`) and permissions status screens are reachable from both Home/Settings and top-bar actions.

## Section 7 — Support the developer (lint + unit tests + debug/release build: PASS)
- Clean, non-intrusive Support card in Settings with a QR image area. No popups, no nag dialogs, no locked or paid features.
- THE SINGLE FILE TO REPLACE WITH YOUR REAL QR CODE:
  `app/src/main/res/drawable-nodpi/support_qr.png`
  Replace that file (keep the exact name `support_qr.png` and PNG format) with your own QR image, then rebuild. The “Coming soon” text is drawn inside the placeholder image itself (not in a separate string overlay), so replacing the PNG removes “Coming soon” automatically with zero code or XML edits. Square images around 640x640 px look sharpest.

## Final verification performed (in sandbox, Android SDK 35, JDK 17)
- Static checks: zero duplicate resource names in any `values*` folder, zero `TODO`/`FIXME` markers in Kotlin sources, no `android.permission.INTERNET` in any manifest.
- `./gradle testDebugUnitTest :app:assembleDebug` (Gradle 8.9): BUILD SUCCESSFUL. **92 unit tests across 17 suites: 0 failures, 0 errors, 0 skipped** (covers original recorder/core/editor/library/creator/backup suites plus new GameProfile, SettingsRepository debounce, GIF LZW roundtrip/WAV/resampler/mixer/noise DSP, PcmSourceBuffer, HighlightPlanner/EffectSpecs, ReverseFrames YUV packing, CaptionTiming, StorageCleaner, HindiPreset tests).
- `./gradlew :app:lintDebug`: **BUILD SUCCESSFUL, 0 lint errors** (warnings only: newer dependency versions available and `mipmap-anydpi-v26` folder notice). Also passed `lintVitalRelease` during release assembly. Note: asynchronous preview/metadata loading still uses `produceState` in a few composables (Home, Creator designs/studio); keep the Compose/lint versions compatible when upgrading.
- `./gradle :app:assembleRelease`: **BUILD SUCCESSFUL** with R8 minification and resource shrinking enabled. Verified via `mapping.txt` and APK contents that kotlinx `$$serializer` classes, `Project`, `support_qr.png`, and `oss_licenses.txt` survive shrinking.
- APK sizes on final tree: debug APK = 24,637,084 bytes (23.50 MiB, unminified debug icons/symbols); release unsigned APK = 4,822,773 bytes (4.60 MiB, R8 + resource shrinking). Release is unsigned locally (signing config only applied in release signing setup / CI debug signing).
- GitHub Actions workflow (`.github/workflows/build.yml`) keeps Gradle 8.9 + JDK 17 setup, sets `permissions: contents: read`, runs `gradle testDebugUnitTest :app:assembleDebug --stacktrace`, and uploads `app-debug.apk` as `ClipForge-apk`.

## Honest limitations / NOT phone-verified (no physical phone or KVM emulator in build environment)
- Verified by compilation, unit tests, resource/manifest merge, R8 packaging and lint — **not** yet verified at runtime on the Realme 9 Pro 5G.
- `FLAG_SECURE` on the floating control bubble is designed to omit only that window from non-secure screen capture without painting a black box. Some OEM screen-recording paths (or Oppo/Realme ColorOS/realme UI capture services) may ignore `FLAG_SECURE` or capture the secure surface differently. Test on your Realme device. Watermark and draw-on-screen intentionally remain visible in recordings. Controls can also appear in: pre-recording system consent dialog, when you temporarily Show controls, if auto-fade alpha is still partially visible before Hide, or if OEM ignores `FLAG_SECURE`.
- Android public API cannot preselect “A single app” programmatically; `createConfigForUserChoice()` opens the system chooser where the user must pick “A single app”. Android <14 falls back to full-screen with an explanation.
- Facecam uses a Camera2 preview window; Android single-app capture excludes overlays, so facecam sessions force full-screen capture (user is told via Toast). Camera2 preview orientation/cropping and realme UI camera-layer capture need device verification. Reverse export is silent (video only, by design). GIF export is RGB332 palette-based. Custom GLSL effects (blur/mosaic/solid censor, chroma key) compile with Media3 `GlProgram` but shader runtime rendering must be confirmed on device. `OfflineCaptioner` requires Android 13+ and an on-device speech model; failure offers clear error + script timing fallback. Green screen image background and player PiP also need device QA.

## Recommended Realme 9 Pro 5G phone test sequence
1. Uninstall old CI build if signature differs (or build via GitHub Actions so the APK is signed consistently), install debug APK, launch and check logo splash, light/dark theme, 5-tab navigation and small-screen scrolling.
2. Record in Full Screen mode with overlay privacy ON, bubble auto-fade 5s, and watermark OFF; tap bubble Hide then restore from notification. Play the MP4 back and check whether the bubble is absent and whether any OEM control UI appears.
3. Record with Facecam ON (grant Camera permission when prompted): verify preview position, drag, double-tap front/back flip, and that facecam appears in full-screen video. Deny Camera permission and confirm recording still works without facecam and no crash occurs.
4. Test QS Start/Stop tile, separate Pause/Resume tile, notification Pause/Marker/Hide/Stop actions, Home screen widget buttons, auto-stop timer, and highlight Flag button during recording.
5. In Library open a recording -> menu “Highlights” to generate a highlight clip project; edit Censor (blur/mosaic/solid), Green screen (pick key colour + tolerance + background), Before/After toggle, Hindi text chips, Audio noise reduction switch, and One-tap Shorts export. Verify exported files in Library/Gallery.
6. In Create -> Video Studio test Compressor, GIF export (open the GIF externally), Reverse (confirm reversed motion, silent audio), Audio extractor (M4A/WAV plays), Audio noise reduction, and Screenshot tool + Screenshot QS tile. Confirm Storage manager delete operations only remove selected files.
7. Test Offline captions on Android 13+ with device offline: first check whether the system has an offline English/Hindi model; if unavailable, verify the error message is clear and script auto-timing produces an SRT/captioned MP4. Test script timing on Android 12 or below if available.
8. Open Settings -> verify version 0.2.0, “Developed by KaizenFF”, YouTube `@kaizenff.official` link, Open-source licenses screen, What’s New screen, Feedback share sheet, and Support card QR image. Replace `support_qr.png` with your real QR and rebuild once to confirm it displays crisply.
