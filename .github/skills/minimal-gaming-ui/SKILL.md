---
name: minimal-gaming-ui
description: >-
  Anti-AI-slop minimal console gaming UI design system for Android TV and lean-back interfaces.
  Inspired by Xbox Dashboard, PS5 Control Center, and SteamOS Big Picture: flat matte obsidian
  surfaces, crisp 1px hairline borders, single restrained accent color, zero neon glow spam,
  zero heavy shadows or radial gradients, instant D-Pad readability from 3 meters away.
---

# Minimal Gaming Console UI Skill (ضد طراحی هوش مصنوعی و شلوغ)

## Core Aesthetic Rules

1. **Matte Obsidian Over Neon Glow:**
   - Use flat deep matte surfaces (`#0B0D10` canvas, `#13161B` surface, `#1A1E25` control).
   - **NO** full-screen `radialGradient` backgrounds.
   - **NO** rainbow/dual-neon gradient circles or glowing button shadows (`shadowElevation` kept at `0.dp`–`2.dp`).

2. **One Sharp Accent Per Context:**
   - Pick ONE dominant accent from the active theme preset (e.g. `#22C55E` Xbox console green) and use crisp neutral slate (`#E5E7EB` / `#8B949E`) everywhere else.
   - Reserve amber/red strictly for real status alerts or destructive actions.

3. **Console Geometry & Discipline:**
   - Crisp tight corners: `6.dp` badges/chips, `8.dp` buttons/inputs, `10.dp` panels (no puffy `24.dp` bubble cards).
   - Thin `1.dp` hairline dividers (`#262C36`) instead of heavy nested cards inside cards.
   - Never stack more than **2 visual surface depths** (Canvas -> Panel -> Control).

4. **10-Foot TV Readability & D-Pad Focus:**
   - High-contrast focused state: crisp `2.dp` white/accent border + subtle surface lift (instant recognition from 3 meters).
   - Minimum `48.dp` interactive height on every focusable control.
   - Short, direct Persian labels (1–3 words). No redundant marketing descriptions or developer credits jammed into the top status bar.

5. **Zero-Distraction Live Subtitles:**
   - Clean bold Persian typography (`Vazirmatn`) with `includeFontPadding = false` for sharp optical centering.
   - Exact auto-fit sizing so subtitles always stay completely inside the user's box without ever dropping a single word.
   - Subtle dark translucent backing (`bgOpacity`) rather than garish boxes by default.
