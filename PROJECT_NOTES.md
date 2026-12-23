# ClipForge notes
Android app (Kotlin, Compose). Modules: app, core/ui, core/data, feature/{library,recorder,editor,creator}.
Build: Gradle 8.9, JDK 17, `gradle :app:assembleDebug`. No wrapper jar in this project.

## Status
Never confirmed to build or run on a device.
Recently fixed: creator strings, Create tab, missing R imports, TextInputDialog visibility.

## Pending
1. Make the debug build pass, then test recording on a phone.
2. Facecam, screenshots, show touches, reverse, green screen, blur/censor, noise reduction,
   GIF export, video compressor, auto captions, picture-in-picture, Hindi creator text.

Note: each CI debug build has a new signing key, so uninstall the old APK before installing a new one.
