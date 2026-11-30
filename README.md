<p align="center">
  <img src="docs/images/capcraft-512.png" alt="CapCraft's app icon" width="128">
</p>

<h1 align="center">CapCraft for Android</h1>

<p align="center">
  <b>CapCraft is an open-source pure-Kotlin &amp; Jetpack Compose mobile video editor for Android.</b><br>
  Multi-track timeline editing, filters, effects, transitions, text &amp; captions, audio mixing, and on-device MP4/GIF/photo export.
</p>

<p align="center">
  <img alt="Pure Kotlin" src="https://img.shields.io/badge/engine-Pure%20Kotlin-blue?style=flat&logo=kotlin&logoColor=white">
  <img alt="Kotlin and Jetpack Compose" src="https://img.shields.io/badge/UI-Kotlin%20%C2%B7%20Jetpack%20Compose-blue?style=flat">
  <img alt="Minimum: Android 10 (API 29)" src="https://img.shields.io/badge/min-Android%2010%20%28API%2029%29-blue?style=flat">
  <img alt="Target: Android 16 (API 36)" src="https://img.shields.io/badge/target-Android%2016%20%28API%2036%29-blue?style=flat">
  <img alt="License: AGPL-3.0-or-later" src="https://img.shields.io/badge/license-AGPL--3.0--or--later-blue?style=flat">
</p>

<p align="center">
  <a href="#editing">Editing</a> ·
  <a href="#filters-effects-and-transitions">Filters, effects &amp; transitions</a> ·
  <a href="#text-and-stickers">Text &amp; stickers</a> ·
  <a href="#captions-and-sound">Captions &amp; sound</a> ·
  <a href="#export-and-home">Export &amp; Home</a> ·
  <a href="#features">Features</a> ·
  <a href="#building">Building</a>
</p>

<br>

## Editing

- **Multi-track timeline**: Main video/photo track plus overlay, text, sticker, effect, filter, and audio tracks with pinch-to-zoom, trim handles, drag-reordering, split, duplicate, freeze frame, reverse, speed & curves, crop, mask, chroma key, and keyframes.
- **Zero-permission media import**: Selects photos and videos via Android Photo Picker (`PickVisualMedia`) and audio/subtitle files via the Storage Access Framework (`OpenDocument`).

## Filters, effects and transitions

- **Filters & color adjustments**: Lookup and tone filters, HSL, curves, color wheels, enhance, relight, and motion blur.
- **Video & body effects**: Motion, light, distort, retro, stylize, split, blur, and transition effects rendered natively on Android.

## Text and stickers

- **Text editor**: Templates, fonts, styles, outlines, glow, shadows, animations, bubbles, and text-to-speech.
- **Stickers, shapes & drawing**: Built-in shapes, labels, badges, doodles, and freehand drawing overlays.

## Captions and sound

- **Captions**: Manual caption entry, style templates, lyric/caption timing, and SRT/VTT import.
- **Audio tools**: Synthesized sound effects, voiceover recording, audio extraction, volume/fades, voice effects, noise reduction, beat markers, and voice isolation.

## Export and Home

- **Native Android export**: Encodes MP4 video (480p to 4K, 24–60 fps) using Android `MediaCodec` + `MediaMuxer`, animated GIF, and still-frame PNG/JPEG export with foreground notification progress and system share/gallery save.
- **Project workspace**: Recent projects with autosave, rename, duplicate, delete, collage, AutoCut, and cover editor.

## Features

| Area | Status |
|---|---|
| Projects from videos and photos, or shared to the app; autosave; rename, duplicate, delete | ✅ |
| Timeline: trim, move, split, delete, duplicate, replace, multi-select, undo and redo; pinch to zoom | ✅ |
| Speed and curves, freeze frame, reverse, volume and fades, crop, mask, chroma key, keyframes | ✅ |
| Overlays and layers with blend modes, opacity, transform and animations | ✅ |
| Filters, adjustments (HSL, curves, colour wheels), video effects, body effects and transitions | ✅ |
| Text: templates, fonts, styles, word art, bubbles, animations and text to speech | ✅ |
| Stickers, labels, shapes and drawing | ✅ |
| Captions, typed captions, caption templates and imported subtitles | ✅ |
| Sound effects, voiceover, extract audio, voice effects, noise reduction and isolate voice | ✅ |
| Cutout, background removal / chroma tools, aspect ratios, backgrounds, cover, AutoCut, collage | ✅ |
| Export at 480p to 4K, 24 to 60 fps, GIF and photo, saved to MediaStore and shared | ✅ |

## Building

This project is a standalone pure-Kotlin Android Gradle project (`minSdk 29`, `compileSdk 36`, `targetSdk 36`) with no native C/C++/Rust or external NDK toolchains required.

- Build debug APK:
  ```bash
  gradle :app:assembleDebug
  ```
- Run unit tests:
  ```bash
  gradle :app:testDebugUnitTest
  ```

## License

[AGPL-3.0-or-later](LICENSE). CapCraft for Android is not affiliated with, endorsed by or connected to ByteDance or CapCut.
