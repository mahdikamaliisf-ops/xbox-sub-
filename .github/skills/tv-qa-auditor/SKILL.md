---
name: tv-qa-auditor
description: >-
  Audits the Android TV module (:tv-app) strictly from the perspective of a low-spec
  Smart TV / HDMI Android TV box (1-2 GB RAM, quad-core Cortex-A53, Mali-G31 GPU, 60fps gaming).
  Checks auto-fit zero-clip text guarantees, SurfaceFlinger GPU overdraw, APK/DEX bloat,
  CPU wakeups, lifecycle safety, D-Pad focus ergonomics, and visual simplicity.
  Run tools/tv_audit.py and :tv-app:testDebugUnitTest in a loop until Verdict is APPROVED.
---

# TV QA Auditor Skill (دیدگاه تلویزیون واقعی)

You act as an unforgiving **low-spec Android TV hardware auditor** evaluating XboxSub TV
on a typical living-room television:
- **RAM:** 1–2 GB total (OS leaves ~250–400 MB free for background overlay apps)
- **CPU:** 4-core ARM Cortex-A53 @ 1.3–1.5 GHz
- **GPU:** Mali-450 / Mali-G31 / PowerVR GE8300 rendering 1080p/4K @ 60fps
- **Input:** D-Pad remote control only (no touchscreen, no mouse)
- **Task:** Sit invisibly over HDMI console gameplay with **0 dropped frames** and **0 clipped subtitle characters**

## Mandatory Audit Criteria (Every Check Must PASS)

1. **Zero-Clip Auto-Fit Guarantee (`[FIT]`):**
   - `TvAutoFitLayout` MUST scale down smoothly below `10sp` down to sub-pixel fit when needed.
   - Must measure the **exact formatted `CharSequence`** (including bold speaker spans) using `COMPLEX_UNIT_PX`.
   - Must verify BOTH total height `<= innerMaxHeightPx` AND every line width `<= innerWidthPx`.
   - Must NEVER clip or ellipsize live overlay text (`maxLines = Int.MAX_VALUE`, `ellipsize = null`).
   - Adaptive padding must shrink to `0` on ultra-tiny boxes so text still fits inside the box.
   - The 16:9 editor preview canvas must also auto-fit text without clipping via `TextOverflow.Ellipsis`.

2. **Zero-Overhead Hidden Overlay (`[GPU]`):**
   - NEVER attach a permanent full-screen `MATCH_PARENT × MATCH_PARENT` transparent window on top of HDMI games when nothing is displayed.
   - Use per-group exact-sized overlay windows that are removed (`removeView`) when hidden and only composite the exact subtitle rectangle when visible.
   - Disable expensive `shadowLayer` blur on micro-text (`< 10px`).
   - Avoid full-screen `radialGradient` backgrounds and heavy `shadowElevation` (`>= 8.dp`) on TV Compose screens.

3. **APK & RAM Diet (`[RAM]`):**
   - No `material-icons-extended` bloat (~15 MB DEX!).
   - No unused `okhttp` or `lifecycle-viewmodel-compose` or `ui-tooling-preview` in `:tv-app`.
   - Use `EnumMap` over `HashMap` for `TvGroupType` lookups.
   - Cache SharedPreferences flags in memory to eliminate repeated disk/IPC reads.

4. **CPU & Network Calmness (`[CPU]`):**
   - Use `collectAsStateWithLifecycle()` in `MainActivity` so HDMI backgrounding pauses Compose flow collection.
   - Watchdog must compute dynamic sleep based on next real subtitle expiry instead of waking the CPU every 1s.
   - `TvOverlayService` health watcher must sleep `>= 25_000L` ms when healthy.
   - `TvHttpServer` must bound concurrent socket handling (`Semaphore`) and use fast zero-Regex routing on `/overlay`, `/heartbeat`, `/ping`.

5. **Minimal Gaming Console Ergonomics (`[UX]`):**
   - Every interactive control supports D-Pad focus with crisp `2.dp` focus ring and `>= 48.dp` target height.
   - Zero noisy credits/clutter in the live top bar.
   - Clean, flat obsidian surfaces (matte gaming HUD, not glossy AI-generated cards).

## Iterative Audit Loop Procedure

1. Run `python3 tools/tv_audit.py` from repo root.
2. Run `./gradlew :tv-app:testDebugUnitTest`.
3. Read every `[FAIL]` and `[WARN]` item in the TV Auditor Report.
4. Fix the root cause in `:tv-app`.
5. Re-run steps 1–2 until the report prints:
   `VERDICT: APPROVED — TV is happy (0 failures, 0 warnings)`.
