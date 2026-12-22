#!/usr/bin/env python3
"""
XboxSub TV Auditor — evaluates :tv-app strictly from the perspective of a low-spec
Android TV (1-2 GB RAM, Cortex-A53, Mali-G31, 60fps HDMI gaming).

Exits 0 ONLY when 0 FAIL and 0 WARN remain.
"""
import os
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TV_DIR = ROOT / "tv-app"
TV_SRC = TV_DIR / "src" / "main" / "java" / "com" / "aistudio" / "xboxsub" / "tv"
TV_GRADLE = TV_DIR / "build.gradle.kts"
TV_MANIFEST = TV_DIR / "src" / "main" / "AndroidManifest.xml"
TV_APK_ASSET = ROOT / "app" / "src" / "main" / "assets" / "XboxSub-TV.apk"

findings = []  # (level, category, message)


def ok(cat, msg):
    findings.append(("PASS", cat, msg))


def warn(cat, msg):
    findings.append(("WARN", cat, msg))


def fail(cat, msg):
    findings.append(("FAIL", cat, msg))


def read_text(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def active_lines(text: str):
    return [ln for ln in text.splitlines() if not ln.strip().startswith("//")]


def audit_dependencies():
    gradle_txt = read_text(TV_GRADLE)
    active = "\n".join(active_lines(gradle_txt))

    for dep, reason in [
        ("material.icons.extended", "Adds ~15MB unused DEX bloat on low-RAM TVs"),
        ("libs.okhttp", "Unused in :tv-app (server uses raw ServerSocket)"),
        ("lifecycle.viewmodel.compose", "Unused in :tv-app"),
        ("ui.tooling.preview", "Unused preview artifact in TV runtime"),
    ]:
        if dep in active:
            fail("RAM", f"Bloat dependency active in tv-app/build.gradle.kts: {dep} ({reason})")
        else:
            ok("RAM", f"Removed bloat dependency: {dep}")


def audit_autofit():
    overlay = read_text(TV_SRC / "TvOverlayService.kt")
    autofit_file = TV_SRC / "TvAutoFitLayout.kt"
    editor = read_text(TV_SRC / "TvSubtitleLayoutEditor.kt")

    if autofit_file.exists():
        af = read_text(autofit_file)
        if "getLineWidth" in af and "COMPLEX_UNIT_PX" in overlay:
            ok("FIT", "TvAutoFitLayout verifies line widths and TvOverlayService applies exact COMPLEX_UNIT_PX")
        else:
            fail("FIT", "Auto-fit must verify line widths and apply exact pixel text size (COMPLEX_UNIT_PX)")
        if "fittedPx" in af and "adaptivePad" in af:
            ok("FIT", "Adaptive micro-box padding and sub-10sp/sub-pixel fitting active")
        else:
            fail("FIT", "Missing adaptive padding or sub-pixel fit guarantee for tiny boxes")
        if "includeFontPadding = false" in overlay or "setIncludeFontPadding(false)" in overlay:
            ok("FIT", "TextView disables extra vertical font padding for exact Persian glyph fit")
        else:
            warn("FIT", "TextView should disable includeFontPadding to match StaticLayout metrics tightly")
        if "ellipsize = null" in overlay and "maxLines = Int.MAX_VALUE" in overlay:
            ok("FIT", "Live TV overlay explicitly disables ellipsizing and line capping")
        else:
            fail("FIT", "TvOverlayService must set ellipsize = null and maxLines = Int.MAX_VALUE")
    else:
        fail("FIT", "Missing dedicated zero-clip TvAutoFitLayout.kt engine")
        if "minFontSizeSp: Float = 10f" in overlay:
            fail("FIT", "TvOverlayService clamps auto-fit floor at 10sp — small boxes will clip text!")

    if "TextOverflow.Ellipsis" in editor:
        # Check if preview text inside TvPreviewCanvas still uses ellipsis
        canvas_idx = editor.find("private fun TvPreviewCanvas(")
        if canvas_idx != -1:
            end_idx = editor.find("private fun handleCanvasKeyEvent", canvas_idx)
            canvas_body = editor[canvas_idx:end_idx if end_idx != -1 else len(editor)]
            if "previewText" in canvas_body and "maxLines = 3" in canvas_body:
                fail("FIT", "TvPreviewCanvas clips preview text with maxLines = 3 / Ellipsis")
            else:
                ok("FIT", "TvPreviewCanvas auto-fits preview text without hard 3-line ellipsis clipping")
        else:
            warn("FIT", "Could not locate TvPreviewCanvas in TvSubtitleLayoutEditor.kt")


def audit_gpu_overlay():
    overlay = read_text(TV_SRC / "TvOverlayService.kt")
    if "rootOverlayContainer" in overlay and "WindowManager.LayoutParams.MATCH_PARENT" in overlay:
        fail("GPU", "TvOverlayService uses permanent full-screen MATCH_PARENT overlay window (wastes 1080p/4K GPU fill-rate!)")
    else:
        ok("GPU", "TvOverlayService avoids permanent full-screen transparent MATCH_PARENT overlay window")

    if "removeView" in overlay and "groupWindows" in overlay:
        ok("GPU", "Per-group exact-sized overlay windows detach completely when hidden (0% idle GPU cost)")
    else:
        fail("GPU", "Missing per-group detached WindowManager overlay windows")

    if "fittedPx < 10f" in overlay or "fittedPx >= 10f" in overlay or "allowShadow" in overlay or "allowsShadow" in overlay:
        ok("GPU", "Text shadow blur disabled for tiny micro-text to preserve legibility & GPU")
    else:
        warn("GPU", "Shadow layer should be disabled for tiny auto-fitted text (< 10px)")


def audit_cpu_and_network():
    main_kt = read_text(TV_SRC / "MainActivity.kt")
    receiver = read_text(TV_SRC / "TvReceiverManager.kt")
    server = read_text(TV_SRC / "TvHttpServer.kt")
    prefs = read_text(TV_SRC / "TvPreferencesStore.kt")
    overlay = read_text(TV_SRC / "TvOverlayService.kt")

    if "collectAsStateWithLifecycle" in main_kt:
        ok("CPU", "MainActivity uses collectAsStateWithLifecycle (pauses flow work during HDMI gaming)")
    else:
        fail("CPU", "MainActivity uses collectAsState() instead of collectAsStateWithLifecycle()")

    if "nextExpiry" in receiver or "computeWatchdogDelayMs" in receiver:
        ok("CPU", "TvReceiverManager watchdog uses adaptive expiry-driven sleep")
    else:
        fail("CPU", "TvReceiverManager watchdog blindly polls every 1000ms")

    if "Semaphore" in server:
        ok("CPU", "TvHttpServer bounds concurrent connections with Semaphore")
    else:
        fail("CPU", "TvHttpServer spawns unbounded coroutines per incoming socket")

    if "cachedAutoOverlay" in prefs or "autoOverlayCache" in prefs:
        ok("CPU", "TvPreferencesStore caches hot boolean flags in memory")
    else:
        warn("CPU", "TvPreferencesStore hits SharedPreferences repeatedly without caching flags")

    if "30_000L" in overlay or "25_000L" in overlay:
        ok("CPU", "TvOverlayService health watcher sleeps >=25s when healthy")
    else:
        warn("CPU", "TvOverlayService health watcher polls too frequently when healthy")

    if re.search(r"when\s*\(normalizedPath\)|path == \"/overlay\"", server) and "fastPath" in server or "normalizeHttpPathFast" in server:
        ok("CPU", "TvHttpServer uses zero-Regex fast path for hot routes")
    else:
        warn("CPU", "TvHttpServer runs Regex normalization on every request")


def audit_minimal_gaming_ui():
    main_kt = read_text(TV_SRC / "MainActivity.kt")
    wizard = read_text(TV_SRC / "TvSetupWizard.kt")
    theme = read_text(TV_SRC / "TvTheme.kt")

    if "radialGradient" in main_kt or "radialGradient" in wizard:
        fail("UX", "Found full-screen radialGradient AI-slop glow (hurts low-end TV GPU & feels cluttered)")
    else:
        ok("UX", "Clean matte flat obsidian background (no radialGradient AI-slop glow)")

    heavy_shadows = re.findall(r"shadowElevation\s*=\s*(?:[89]|1\d|2\d)\.dp", main_kt + wizard)
    if heavy_shadows:
        fail("UX", f"Found heavy TV shadows: {heavy_shadows}")
    else:
        ok("UX", "Zero heavy shadowElevation overdraw on TV Compose UI")

    if "توسعه‌دهنده: مهدی کمالی" in main_kt.split("private fun TvStatusTopBar(")[-1].split("@Composable")[0] if "private fun TvStatusTopBar(" in main_kt else False:
        fail("UX", "Top status bar is cluttered with developer credit text")
    else:
        ok("UX", "Top status bar stays clean and minimal for living-room gaming")

    if "RoundedCornerShape(22.dp)" in theme or "RoundedCornerShape(24.dp)" in wizard:
        warn("UX", "Overly puffy 22-24dp AI-style rounded corners detected; tighten to crisp 8-12dp console radii")
    else:
        ok("UX", "Crisp minimal gaming corner radii")


def audit_apk_size():
    if TV_APK_ASSET.exists():
        mb = TV_APK_ASSET.stat().st_size / (1024 * 1024)
        if mb <= 10.5:
            ok("RAM", f"Bundled XboxSub-TV.apk is lean ({mb:.2f} MB)")
        else:
            warn("RAM", f"Bundled XboxSub-TV.apk is heavy ({mb:.2f} MB); rebuild after removing unused deps")
    else:
        warn("RAM", "app/src/main/assets/XboxSub-TV.apk not found")


def main():
    audit_dependencies()
    audit_autofit()
    audit_gpu_overlay()
    audit_cpu_and_network()
    audit_minimal_gaming_ui()
    audit_apk_size()

    fails = [f for f in findings if f[0] == "FAIL"]
    warns = [f for f in findings if f[0] == "WARN"]
    passes = [f for f in findings if f[0] == "PASS"]

    print("=== XboxSub TV Hardware Auditor Report ===")
    print(f"Target Profile: 1-2GB RAM | Cortex-A53 | Mali-G31 | 60fps HDMI Overlay")
    print(f"Summary: {len(passes)} PASS | {len(warns)} WARN | {len(fails)} FAIL\n")
    for lvl, cat, msg in findings:
        icon = {"PASS": "[PASS]", "WARN": "[WARN]", "FAIL": "[FAIL]"}[lvl]
        print(f"  {icon} [{cat}] {msg}")

    print()
    if not fails and not warns:
        print("VERDICT: APPROVED — TV is happy (0 failures, 0 warnings).")
        sys.exit(0)
    else:
        print("VERDICT: NEEDS WORK — Fix all FAIL/WARN items and re-run.")
        sys.exit(1)


if __name__ == "__main__":
    main()
