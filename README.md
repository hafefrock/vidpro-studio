<p align="center">
  <img src="docs/images/vidpro-512.png" alt="Vidpro studio app icon" width="128">
</p>

<h1 align="center">Vidpro studio for Android</h1>

<p align="center">
  <b>Vidpro studio is an open-source pure-Kotlin &amp; Jetpack Compose mobile video, 2D animation, and HTML motion studio for Android.</b><br>
  Multi-track timeline editing, filters, effects, transitions, 2D frame-by-frame &amp; rig animation, Code Studio with Auto-Rigging, AI Director, and on-device MP4/GIF/PNG export.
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
  <a href="#animation-and-code-studio">Animation &amp; Code Studio</a> ·
  <a href="#filters-effects-and-transitions">Filters, effects &amp; transitions</a> ·
  <a href="#text-and-stickers">Text &amp; stickers</a> ·
  <a href="#captions-and-sound">Captions &amp; sound</a> ·
  <a href="#export-and-assets">Export &amp; Assets</a> ·
  <a href="#building">Building</a> ·
  <a href="#license">License</a>
</p>

<br>

## Editing

- **Multi-track timeline**: Main video/photo track plus overlay, text, sticker, effect, filter, and audio tracks with pinch-to-zoom, trim handles, drag-reordering, split, duplicate, freeze frame, reverse, speed &amp; curves, crop, mask, chroma key, and keyframes.
- **Zero-permission media import**: Selects photos and videos via Android Photo Picker (`PickVisualMedia`) and audio/subtitle/HTML files via the Storage Access Framework (`OpenDocument`).

## Animation and Code Studio

- **2D Animation Studio**: Frame-by-frame drawing &amp; rigged 2D character animation with onion skinning, Bezier/Boomerang keyframe easing, rig baking, and MP4/GIF/PNG-ZIP export.
- **Code Studio &amp; Auto-Rigging**: Live WebView HTML/CSS/JS motion studio with deterministic `renderFrame(t, dur, p)` playback &amp; frame-accurate rendering. Includes **Local Auto-Rigging** (automatic body-part separation and joint pivots for Three.js 3D characters and labeled SVG/DOM characters with presets like *Napas*, *Jalan*, *Melambai*, *Jalan + Melambai*, and manual joint sliders) plus **AI-assisted rigging** via Gemini.
- **AI Director**: Optional Gemini-powered assistant for generating and revising animation JSON blueprints, storyboards, and character rigs.

## Filters, effects and transitions

- **Filters &amp; color adjustments**: Lookup and tone filters, HSL, curves, color wheels, enhance, relight, and motion blur.
- **Video &amp; body effects**: Motion, light, distort, retro, stylize, split, blur, and transition effects rendered natively on Android.

## Text and stickers

- **Text editor**: Templates, fonts, styles, outlines, glow, shadows, animations, bubbles, and text-to-speech.
- **Stickers, shapes &amp; drawing**: Built-in shapes, labels, badges, doodles, and freehand drawing overlays.

## Captions and sound

- **Captions**: Manual caption entry, style templates, lyric/caption timing, and SRT/VTT import.
- **Audio tools**: Synthesized sound effects, voiceover recording, audio extraction, volume/fades, voice effects, noise reduction, beat markers, and voice isolation.

## Export and Assets

- **Native Android export**: Encodes MP4 video (480p to 4K, 24–60 fps) using Android `MediaCodec` + `MediaMuxer`, animated GIF (including transparent alpha GIF from Code Studio &amp; Animation), and still-frame PNG/JPEG export saved to `Movies/Vidpro studio`, `Pictures/Vidpro studio`, and `Download/Vidpro studio`.
- **My Assets Vault**: Local storage and ZIP import/export for generated animations, stickers, audio, and HTML characters.

## Features

| Area | Status |
|---|---|
| Projects from videos and photos, or shared to the app; autosave; rename, duplicate, delete | ✅ |
| Timeline: trim, move, split, delete, duplicate, replace, multi-select, undo and redo; pinch to zoom | ✅ |
| Speed and curves, freeze frame, reverse, volume and fades, crop, mask, chroma key, keyframes | ✅ |
| 2D Animation Studio (frame-by-frame, 2D character rig, Bezier curves, baking) | ✅ |
| Code Studio (HTML/CSS/JS studio, Auto-Rigging 3D Three.js &amp; 2D SVG/DOM, AI Refactor) | ✅ |
| Overlays and layers with blend modes, opacity, transform and animations | ✅ |
| Filters, adjustments (HSL, curves, colour wheels), video effects, body effects and transitions | ✅ |
| Text: templates, fonts, styles, word art, bubbles, animations and text to speech | ✅ |
| Stickers, labels, shapes and drawing | ✅ |
| Captions, typed captions, caption templates and imported subtitles | ✅ |
| Sound effects, voiceover, extract audio, voice effects, noise reduction and isolate voice | ✅ |
| Cutout, background removal / chroma tools, aspect ratios, backgrounds, cover, AutoCut, collage | ✅ |
| Export at 480p to 4K, 24 to 60 fps, GIF and photo, saved to MediaStore and shared | ✅ |

## Building

This project is a standalone pure-Kotlin Android Gradle project (`minSdk 29`, `compileSdk 36`, `targetSdk 36`) using Gradle `9.3.1` with no native C/C++/Rust or external NDK toolchains required.

- Build debug APK:
  ```bash
  gradle :app:assembleDebug
  ```
- Run unit tests:
  ```bash
  gradle :app:testDebugUnitTest
  ```
- Optional Gemini API key: Copy `.env.example` to `.env` (or configure your key inside the app settings / AI Studio Secrets panel) to enable AI Director and AI Auto-Rigging.

## License

Vidpro studio for Android is free software licensed under the **GNU Affero General Public License v3.0 or later** ([AGPL-3.0-or-later](LICENSE)).

- See [LICENSE](LICENSE) for the full GNU AGPL v3 license text.
- See [NOTICE](NOTICE) for copyright, modification history (modified and extended from CapCraft for Android &amp; Concat), and Android library attributions.
- See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for upstream engine and third-party component notices.

Vidpro studio is not affiliated with, endorsed by, or connected to ByteDance or CapCut.
