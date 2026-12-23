# ClipForge notes
Android app (Kotlin, Compose). Modules: app, core/ui, core/data, feature/{library,recorder,editor,creator}.
Build: Gradle 8.9, JDK 17, `gradle :app:assembleDebug`. No wrapper jar in this project.
## Status
**Build: PASSING (CI, 2026-12-23).** Verified via GitHub Actions run 51260871964.
Fixed so the debug build passes:
- `feature/creator` was missing `import androidx.compose.runtime.saveable.rememberSaveable` in CreatorHub.kt and CreatorTools.kt (22 + 74 compile errors).
- `feature/creator` was missing `import androidx.compose.foundation.gestures.scrollBy` in CreatorTools.kt (Unresolved reference 'scrollBy').
No features removed; only missing imports added.
## Pending
1. Test the built debug APK on a real phone (recording, editor, creator flows).
2. Facecam, screenshots, show touches, reverse, green screen, blur/censor, noise reduction,
   GIF export, video compressor, auto captions, picture-in-picture, Hindi creator text.
Note: each CI debug build has a new signing key, so uninstall the old APK before installing a new one.
