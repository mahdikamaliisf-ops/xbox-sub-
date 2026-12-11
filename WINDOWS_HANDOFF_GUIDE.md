# XboxSub — Android-to-Windows Engineering Handoff Guide (for Antigravity)

> **Developer & Owner:** مهدی کمالی (Mahdi Kamali) — `mahdi.kamali.isf@gmail.com`  
> **Strict Branding Rule:** Never display any third-party AI builder/platform branding in UI, strings, logs, installer metadata, or About dialogs. Package ID `com.aistudio.xboxsub.tv` is used **strictly at the technical ADB/HTTP protocol layer** for 100% compatibility with the existing Android TV companion app (`XboxSub TV v2.2.0`, `versionCode = 4`, `protocolVersion = 1`) and must never be shown as a brand in the UI.

---

## 1. Ready-to-Use Assets Inside This Android Repository

Copy these exact assets directly into the Windows project (`XboxSub for Windows`) so visual identity, typography, and themes match 1-to-1 with Android:

### Logos & App Icons
- **Primary App Logo (PNG):** `app/src/main/res/drawable/app_logo.png`
- **High-Resolution Logo Artwork (JPG):** `app/src/main/res/drawable/xboxsub_logo_hd_1795891374808.jpg`
- **Square Icon Artwork (JPG, ideal for generating `.ico`):** `app/src/main/res/drawable/xboxsub_icon_1795618362894.jpg`

### Bundled Fonts (`app/src/main/res/font/`)
- `app/src/main/res/font/vazirmatn.ttf` — Main RTL Persian UI & subtitle font
- `app/src/main/res/font/space_grotesk.ttf` — Display/gaming headers
- `app/src/main/res/font/jetbrains_mono.ttf` — Technical IPs, ports, and diagnostic console

### Theme Background Art (`app/src/main/res/drawable/`)
- `bg_theme_xbox_halo.jpg` (`XBOX_NEON`)
- `bg_theme_gta_vi.jpg` (`GTA_VI`)
- `bg_theme_cyberpunk.jpg` (`CYBER_EDGE`)
- `bg_theme_crimson_myth.jpg` (`CRIMSON_MYTH`)
- `bg_theme_horizon_royal.jpg` (`HORIZON_ROYAL`)
- *(Note: `STEALTH_OLED` uses pure `#000000` background with zero background image)*

### Latest Android TV Companion APK (For Testing Only — DO NOT Bundle in Windows App!)
- `app/src/main/assets/XboxSub-TV.apk` (Version `2.2.0`, `versionCode = 4`)
- **Mandatory Windows Requirement:** Do **NOT** embed `XboxSub-TV.apk` inside the Windows executable or installer. Provide an **External APK File Picker + Drag-and-Drop box** in the Windows TV/ADB Hub so the user selects `XboxSub-TV.apk` from disk and the Windows app remembers its path and handles full ADB provisioning automatically.

---

## 2. Reference Source Code Map (Port Logic Directly from These Files)

Every tricky piece of domain logic has already been battle-tested and verified by unit tests in this repo. Read these exact files when implementing the matching C# (.NET 8 + WPF) services:

| Windows Feature | Reference Android Kotlin Source File |
|---|---|
| **Runtime Orchestrator & Anti-Burst / Anti-Sleep** | `app/src/main/java/com/example/engine/XboxSubRuntimeHost.kt` |
| **OCR Crop, Line Sorting, 16×8 Fingerprint & Noise Filter** | `app/src/main/java/com/example/engine/OcrTextPipeline.kt` |
| **Stability, Deduplication, Typewriter Coalescing & Retry** | `app/src/main/java/com/example/engine/TextStabilityCoordinator.kt` |
| **Translation Cascade, Cancellation, Masking & Persian Cleanup** | `app/src/main/java/com/example/engine/TranslationEngineManager.kt` |
| **LLM Gaming Localization Prompt & Output Sanitizer** | `app/src/main/java/com/example/engine/TranslationPromptEngine.kt` |
| **Built-In Gaming Dictionary (English → Persian)** | `app/src/main/java/com/example/engine/GamingDictionary.kt` |
| **Sherpa-ONNX Piper VITS Offline TTS & Deduplication** | `app/src/main/java/com/example/engine/PersianTtsManager.kt` |
| **Iranian Female Formant & Vocal Sculpting DSP** | `app/src/main/java/com/example/engine/VoiceAudioSculptor.kt` |
| **Repetition Filter (`آهای آهای آهای` → `آهای`, `بنگ بنگ بنگ` → `بنگ`)** | `app/src/main/java/com/example/engine/TtsTextCleanup.kt` |
| **Offline Persian Punctuation/Emotion Prosody Analyzer** | `app/src/main/java/com/example/engine/LocalTtsProsodyEngine.kt` |
| **TV HTTP Client (Pool, Identity Check, Port Fallback)** | `app/src/main/java/com/example/engine/TvHttpClient.kt` |
| **LAN / mDNS / Cast Android TV Scanner** | `app/src/main/java/com/example/engine/NetworkDiscoveryManager.kt` |
| **ADB TCP + Wireless Debugging + Auto-Permissions** | `app/src/main/java/com/example/engine/AdbProtocolClient.kt` |
| **TV HTTP Server Exact Routes & JSON Responses** | `tv-app/src/main/java/com/aistudio/xboxsub/tv/TvHttpServer.kt` |
| **TV Subtitle State, Watchdog & Local Style Protection** | `tv-app/src/main/java/com/aistudio/xboxsub/tv/TvReceiverManager.kt` |
| **Themes, Zones, Settings & Data Models** | `app/src/main/java/com/example/model/Models.kt` |

---

## 3. Battle-Tested Lessons & Bugs Already Solved (Do NOT Repeat These!)

### A. Preventing "Forgotten Translations" and "5–6 Rapid Stale Bursts"
We encountered and fixed a severe real-world race condition where the app missed subtitles after quiet moments and then flashed 5–6 old translations rapidly back-to-back. Follow ALL 5 rules in Windows:
1. **Cooperatively Cancellable HTTP Calls:** Never run blocking network calls that ignore cancellation. Pass a per-zone `CancellationTokenSource` into `HttpClient.SendAsync(...)` and cancel the previous zone CTS immediately when a new subtitle arrives — aborting stale in-flight requests at the socket level.
2. **Monotonic Sequence Guard (`latestSequenceByZone`):** Before updating the Windows overlay, speaking TTS, saving SQLite history, or sending `POST /overlay` to TV, strictly verify `!ct.IsCancellationRequested && latestSequenceByZone[zoneId] == sequence`. Discard superseded translations silently.
3. **Clear Lock on Translation Error (`InvalidateZone`):** Never leave `lastTranslatedHashByZone[zoneId]` locked if translation returns an error/timeout. Remove the hash and call `stability.InvalidateZone(zoneId)` so the very next OCR frame (~55ms later) retries automatically instead of permanently forgetting the sentence.
4. **High-Sensitivity `16×8` Visual Fingerprint + Zero-Skip When Empty:**
   - A coarse `8×4` fingerprint misses thin white/yellow subtitles on dark game scenes. Use a `16×8` luma + horizontal contrast fingerprint (see `OcrTextPipeline.computeZoneVisualFingerprint`).
   - **CRITICAL:** NEVER skip OCR via fingerprint when `stability.GetActiveHash(zoneId) == null` (zone currently empty). When a subtitle IS already locked on screen, cap identical-fingerprint skip to max **350ms** (never 2500ms!).
5. **Progressive Typewriter Coalescing at 15–25 FPS:**
   - High-speed 15–20 FPS OCR catches progressive fade-in/typewriter text (`"Watch out"` → `"Watch out behind"` → `"Watch out behind you!"`).
   - Only when new text is a strict prefix extension of the active/pending text, buffer briefly (`~110ms`) to emit one clean completed sentence; completely new distinct sentences still fire on frame 1 with `0ms` extra delay.

### B. Anti-Sleep & Idle-Gap Optimization
- Call `SetThreadExecutionState(ES_CONTINUOUS | ES_SYSTEM_REQUIRED)` while live OCR/Capture Card capture is running (and clear it on stop).
- Run a 20-second idle keepalive task: if >18s passed without subtitles, reset transient translation cooldowns (10s max), clear stale zone fingerprints, and warm the pooled `HttpClient` so returning dialogue after a long cutscene translates on frame 1.

### C. High-Speed OCR Slider (15–20+ Scans/Sec)
- Default scan speed: **18 scans/sec (`55ms`)**.
- Slider range: **4 to 25 scans/sec (`250ms` down to `40ms`)** with quick preset buttons (`10/s`, `15/s`, `20/s`, `25/s`) and a CPU load guidance badge.

### D. Iranian Persian Neural TTS (Sherpa-ONNX Piper VITS)
- **Never use Windows SAPI5 / Android system TTS.** Always use Sherpa-ONNX Piper VITS models downloaded once inside the app from `https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models`:
  - **Male (`آرش`):** `vits-piper-fa_IR-amir-medium.tar.bz2` (fallback: `vits-piper-fa_IR-ganji-medium.tar.bz2`)
  - **Female (`طنین`):** `vits-piper-fa_IR-ganji_adabi-medium.tar.bz2` (fallback: `vits-piper-fa_IR-amir-medium.tar.bz2`) + **Iranian Female Formant Sculpting DSP** (port exact filter/pitch parameters from `VoiceAudioSculptor.kt` so the female voice sounds naturally Iranian Persian, never robotic or foreign-accented!).
- **Mandatory Repetition Compression (`TtsTextCleanup.kt`):**
  - Collapse consecutive repeated words/exclamations before synthesis (`"آهای، آهای، آهای"` → `"آهای"`, `"بنگ، بنگ، بنگ"` → `"بنگ"`).
  - Deduplicate repeated short callouts & identical sentences across consecutive frames within a sliding time window.
- **Crash-Free Fallback:** Never throw/crash if a voice pack is missing or audio playback fails; show a dismissible Persian diagnostic banner in the UI.
- **TTS Zone Restriction:** Speak ONLY `SUBTITLE` and `FREE` zones; keep `GUIDE` and `OBJECTIVE` silent.

### E. Android TV HTTP & ADB Reliability (Zero 404s & Zero Overwrites)
1. **Strict `/ping` Identity Validation:** Verify `ok == true && app == "XboxSub-TV"` so stray TV services on ports `8088` / `18088` are never mistaken for `XboxSub TV`.
2. **Automatic Port Fallback (`18088` ↔ `8088`):** On HTTP 404 or connection failure, automatically probe the alternate port and save the recovered port.
3. **3-Strike Resilient Heartbeat:** Send `POST /heartbeat` every `7s`; tolerate up to 3 consecutive transient failures (retrying every `2.5s`) before showing disconnected, and keep probing in background for auto-reconnect when the user switches HDMI inputs.
4. **Never Overwrite Locally Saved TV Styles:** On connect or theme change, send `POST /settings` with `{"protocolVersion":1,"themePreset":"...","preserveTvLocalStyles":true}` ONLY (do not overwrite the TV's custom font/position/opacity unless the user explicitly clicks "Push Styles to TV").
5. **Full ADB Auto-Permission Grant Script:** Immediately after installing/updating the user-selected `XboxSub-TV.apk`, run the exact shell sequence from `AdbProtocolClient.buildEnableWirelessDebuggingCommand()` and `AdbProtocolClient.buildGrantAllTvPermissionsCommand()` (`SYSTEM_ALERT_WINDOW`, `POST_NOTIFICATIONS`, `deviceidle whitelist`, `RUN_IN_BACKGROUND`, `RUN_ANY_IN_BACKGROUND`, `WAKE_LOCK`, `START_FOREGROUND`), then launch `am start -n com.aistudio.xboxsub.tv/.MainActivity`.

### F. Dedicated Capture Card Tab (HDMI-to-USB / Elgato / UVC)
- Feed **raw clean video frames BEFORE rendering subtitles** into the OCR pipeline so Persian subtitles displayed on top of the Capture Card preview can never cause an OCR self-translation feedback loop.
- Include **WASAPI/NAudio low-latency HDMI Audio Passthrough** with volume slider, mute toggle, and optional **Audio Ducking** (automatically lowers game volume while Persian TTS is speaking).
- Support **Fullscreen Gaming Mode (`F11` / double-click)** with auto-hiding controls and resolution-independent normalized `(0..1)` coordinates for all 4 interactive zones.
