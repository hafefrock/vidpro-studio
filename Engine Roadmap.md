# Vidpro Studio — Engine & Add-on Roadmap

Dokumen ini mencatat rencana pengembangan **Pusat Engine (Tab Me -> Engine & Add-on)** agar aplikasi utama tetap ringan saat pertama kali dipasang, sementara fitur berat atau runtime tambahan bisa diunduh secara mandiri oleh pengguna langsung dari Pengaturan (melalui GitHub Releases / repositori proyek).

---

## Arsitektur Distribusi (Non-Play Store / GitHub Releases)

Ada dua jalur unduhan opsional yang akan didukung oleh **Engine Hub**:

1. **Pack Web / Data (`.zip`, `.wasm`, `.js`, `.onnx`, `.tflite`)**
   - Diunduh langsung dengan *progress bar* di dalam aplikasi dan diekstrak ke penyimpanan internal aplikasi (dengan verifikasi hash SHA-256).
   - Aktif otomatis tanpa memunculkan dialog *Install APK* Android.
2. **Add-on Native (Companion APK terpisah di GitHub Releases)**
   - Untuk engine C++/native berukuran besar (seperti browser engine atau FFmpeg native penuh).
   - Diunduh dengan *progress bar* di dalam aplikasi, lalu dipasang melalui dialog instalasi standar Android agar proses & memorinya terisolasi aman dari aplikasi utama.

---

## A. Engine untuk Video Editor (Kualitas & Format Pro)

- **FFmpeg Engine *(Add-on APK / Native Lib)***
  - Impor & ekspor format video/audio tambahan (`.mkv`, `.webm`, `.flv`, `.av1`, GIF palette tajam).
  - Fitur lanjutan: kompresi bitrate presisi, stabilisasi video, *frame interpolation* (slow-motion halus), dan ekstraksi audio FLAC/MP3.
- **Libass Subtitle Engine *(Native / WASM)***
  - Dukungan render subtitle berformat `.ass` / `.ssa` (gaya anime, karaoke, dan posisi teks kompleks).
- **Lottie / Rive Runtime *(Pack Ringan)***
  - Memutar stiker & template animasi vektor beresolusi tak terbatas di timeline Video Editor.
- **GLSL Shader & LUT Cinema Pack *(Pack Aset Data)***
  - Koleksi efek GPU tambahan: CRT/VHS retro, glitch reaktif audio, film grain, cel-shading, dan *color grading* sinematik.

---

## B. Engine untuk Gameplay Studio (Format Game Lebih Luas)

- **GeckoView Browser Engine *(Companion APK Add-on)***
  - Engine browser Mozilla mandiri sebagai alternatif Android System WebView untuk game WebGL/Unity/Godot berat.
- **Ruffle Engine *(`.wasm` ~5 MB)***
  - Memutar dan merekam game serta animasi Flash lawas (`.swf`) langsung dengan Virtual Gamepad.
- **EmulatorJS / Libretro Core *(`.wasm` / Add-on)***
  - Menjalankan & merekam game retro (NES, SNES, GBA, Sega, PS1, PSP) menggunakan Virtual Gamepad + Analog dan fitur penanda Momen Highlight.
- **DOSBox / ScummVM *(`.wasm`)***
  - Menjalankan game PC klasik DOS langsung di kanvas Gameplay Studio.
- **Godot `.pck` / Love2D `.love` Runner *(Companion APK)***
  - Memuat file proyek game mentah secara langsung tanpa harus di-export ke HTML terlebih dahulu.

---

## C. Engine untuk Code Studio & Character Studio (3D, Fisika & Animasi)

- **3D & Game JS Offline Pack *(`Three.js`, `GLTFLoader`, `Phaser`, `PixiJS`, `GSAP`)***
  - Menyajikan library populer secara lokal agar proyek Code Studio dan game HTML yang biasanya memanggil CDN berjalan **100% offline**.
- **Physics Engine Pack *(`Rapier.wasm`, `Matter.js`, `Cannon-es`)***
  - Simulasi fisika nyata (gravitasi, pantulan, tabrakan, dan *ragdoll*) untuk animasi serta prototipe game.
- **3D Anime Avatar & Bone Engine *(`three-vrm` + `.glb` Mixer)***
  - Mengimpor model karakter 3D `.vrm` / `.glb` ke Character Studio dan menganimasikan tulangnya lewat Auto-Rigger.
- **Spine / DragonBones 2D Skeletal Pack *(`.js`)***
  - Animasi karakter 2D berbasis deformasi mesh halus untuk gerakan kain, rambut, dan karakter bergaya RPG.

---

## D. Engine AI & Agent Lokal (Offline HP & Bridge PC/Laptop)

Agar ukuran installer tetap kecil, sistem AI lokal memisahkan **Runtime Engine** (mesin eksekutor), **Model Pack** (berkas bobot AI `.gguf`/`.task`/`.onnx`), dan **Jalur Bridge PC (Wi-Fi/LAN)**.

### D.1. Khusus HP (Android — Ringan, Hemat RAM & Tanpa Python)

- **Runtime Engine Add-on:**
  - **`llama.cpp` *(Add-on Native APK / JNI)*:** Mendukung model `.gguf` terkuantisasi (`Q4_K_M`, `Q4_0`) dengan akselerasi ARM NEON / OpenCL / Vulkan GPU serta **GBNF Grammar** agar model kecil tidak salah format saat menghasilkan JSON *storyboard* atau blok HTML5.
  - **MediaPipe LLM / `LiteRT` *(Add-on Engine)*:** Memakai format `.task` / `.litertlm` yang dioptimalkan untuk NPU/GPU Snapdragon, Dimensity, dan Tensor.
- **Model Pack LLM Lokal untuk HP (Opsional Sesuai RAM):**
  - **Kelas Ringan — RAM 4–6 GB *(~500 MB – 1,1 GB)*:** `Qwen2.5-Coder-1.5B-Instruct`, `Qwen3-1.7B`, `Gemma 3 1B`, `SmolLM2-1.7B` (chat cepat, revisi JSON ringan, snippet HTML sederhana).
  - **Kelas Menengah/Tinggi — RAM 8–12 GB+ *(~1,8 – 2,8 GB)*:** `Qwen2.5-Coder-3B`, `Qwen3-4B`, `Gemma 3 4B`, `Phi-4-mini (3.8B)` (titik ideal untuk **Agent Antigravity Offline** pembuat game HTML5 utuh & storyboard multi-scene).
- **Agent Lokal di HP:**
  - **Agent Antigravity Offline *(In-App State Machine Kotlin)*:** Berjalan native di dalam aplikasi (`Rencana -> Generate -> Validasi JSON/HTML -> Handoff ke Studio`) menggunakan `llama.cpp` / `LiteRT` tanpa runtime server eksternal yang boros baterai.
- **AI Spesialis Media Offline (Non-LLM):**
  - **Whisper.cpp / Sherpa-ONNX *(Model `.onnx` / `.bin`)*:** **Auto-Subtitle / Auto-Caption Offline** langsung menjadi klip teks di timeline Video Editor + **Auto-Cut Silence** untuk rekaman gameplay.
  - **Piper / Sherpa-ONNX TTS *(Pack Suara AI Offline)*:** Dubbing narasi suara AI dengan intonasi lebih natural untuk AI Director tanpa membutuhkan kuota internet.
  - **MediaPipe Vision Pack *(`.tflite` / `.task`)*:** **Video Background Matting** (hapus latar tanpa *green screen*) dan **VTuber Face & Pose Mocap** lewat kamera depan.
  - **RNNoise / DeepFilterNet *(Audio Denoiser)*:** Membersihkan noise kipas/angin pada rekaman mikrofon komentar gameplay dan voiceover.
  - **ONNX Image/Frame Upscaler *(Real-ESRGAN Mobile)*:** Mempertajam gambar thumbnail, foto snapshot gameplay, atau aset karakter beresolusi rendah.

### D.2. Khusus Komputer / PC / Laptop (Powerhouse & Companion LAN Bridge)

- **Runtime & Server Lokal PC *(Endpoint OpenAI-Compatible)*:**
  - **Ollama**, **LM Studio**, atau **`llama-server` (`llama.cpp`):** Menjalankan LLM kelas desktop di PC/laptop. Lewat fitur **"AI Lokal PC (Wi-Fi/LAN)"** di Pengaturan AI, aplikasi HP cukup menembak IP lokal PC (mis. `http://192.168.x.x:11434`)—**0 MB beban model di HP**, tapi mendapat kecerdasan AI PC.
  - **Companion Media Server PC:** `Faster-Whisper` (auto-caption akurasi tinggi), `Kokoro-TTS` / `F5-TTS` (dubbing sangat natural), dan `ComfyUI` API lokal (generate background, tekstur, atau *sprite* langsung ke **My Assets**).
- **Model AI Lokal yang Cocok untuk PC/Laptop:**
  - **Laptop Menengah *(RAM 16 GB / VRAM 6–8 GB)*:** `Qwen2.5-Coder-7B`, `Qwen3-8B`, `Gemma 3 12B (Q4)`, `DeepSeek-R1-Distill-Qwen-7B` (kuat untuk game Three.js/Phaser & logika storyboard kompleks).
  - **PC / Laptop High-End *(VRAM 12–24 GB+ / Apple Silicon 24 GB+)*:** `Qwen3-30B-A3B` *(MoE, cepat & setara model besar)*, `Qwen2.5-Coder-32B`, `Gemma 3 27B` (coding otonom mendekati model cloud besar).
- **Agent Lokal di PC/Laptop:**
  - **Agent Antigravity Desktop / Tool & MCP Bridge *(gaya OpenCode, Goose, Cline, Aider)*:** Dapat memanipulasi proyek multi-file (TypeScript + Vite + Three.js + Godot), menjalankan CLI (`FFmpeg`, `Blender`, compiler), menguji hasil build otomatis, lalu mengirim paket siap pakai (`.zip` game atau `.mp4`) ke aplikasi.

---

## E. Ide Engine untuk Fitur Baru Masa Depan

- **Studio Gambar & Animasi Frame-by-Frame *(ala FlipaClip)***
  - Engine kanvas *brush* bertekanan, *onion skinning*, dan *flood fill* cepat yang hasilnya bisa diekspor sebagai stiker/karakter ke Video Editor.
- **Music & BGM Studio *(Oboe Audio + FluidSynth SoundFont)***
  - Pembuat beat, efek suara 8-bit game, dan musik latar internal langsung ke My Assets.
- **Komik / Manga Dubbing Maker *(`PdfRenderer`/CBZ + OCR)***
  - Deteksi panel & balon teks komik/dokumen otomatis lalu diubah menjadi video cerita bersuara.
- **Live Stream & Multi-Cam Studio *(`CameraX` Dual-Cam + WebRTC/RTMP)***
  - Perekaman kamera ganda dan *live streaming* dengan overlay HUD langsung dari Code Studio.

---

## Rencana Tahapan Implementasi

1. **Tahap 1 — Placeholder Menu di Tab Me** *(Selesai)*: Menyediakan entry **Engine & Add-on** dan halaman kosong yang siap menampung modul nanti.
2. **Tahap 2 — Engine Hub Manifest & Downloader**: Membaca daftar engine (JSON) dari GitHub Releases, menampilkan ukuran/status, unduh ber-progress bar dengan verifikasi SHA-256, serta fitur hapus/kelola penyimpanan.
3. **Tahap 3 — Bridge AI Lokal PC & Pack Ringan Pertama**: Menambahkan konektor endpoint **AI Lokal PC (Ollama / LM Studio via LAN)** di Pengaturan AI serta menghubungkan pack ringan bernilai tinggi (*Offline 3D/Game JS Pack* dan *Ruffle `.wasm`*).
4. **Tahap 4 — Runtime & Model AI Offline HP**: Menyediakan add-on `llama.cpp` / `LiteRT` + pengelola unduhan model `.gguf` sesuai kapasitas RAM HP untuk **Agent Antigravity Offline** dan modul **Whisper/Piper TTS** offline.

