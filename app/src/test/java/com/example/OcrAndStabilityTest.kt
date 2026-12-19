package com.example

import android.graphics.Bitmap
import com.example.engine.OcrTextPipeline
import com.example.engine.TextStabilityCoordinator
import com.example.model.ZoneConfig
import com.example.model.ZoneGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OcrAndStabilityTest {

    @Test
    fun `crop respects system bar insets and zone percentages`() {
        val zone = ZoneConfig(
            id = 1,
            group = ZoneGroup.SUBTITLE,
            isActive = true,
            xPercent = 0.10f,
            yPercent = 0.80f,
            widthPercent = 0.80f,
            heightPercent = 0.15f
        )
        val rect = OcrTextPipeline.computeSafeCropRect(
            bitmapWidth = 1000,
            bitmapHeight = 1000,
            zone = zone,
            topInsetFraction = 0.05f,
            bottomInsetFraction = 0.05f
        )
        assertTrue(rect.top >= 50)
        assertTrue(rect.top + rect.height <= 950)
        assertEquals(100, rect.left)
        assertEquals(800, rect.width)

        val bmp = Bitmap.createBitmap(1000, 1000, Bitmap.Config.ARGB_8888)
        val cropped = OcrTextPipeline.cropBitmapForZone(bmp, zone, 0.05f, 0.05f)
        assertNotNull(cropped)
        assertEquals(800, cropped!!.width)
        bmp.recycle()
        cropped.recycle()
    }

    @Test
    fun `ocr cleaner filters numeric hud noise and persian loops`() {
        assertNull(OcrTextPipeline.cleanAndFilterOcrText("12:45 999", "English"))
        assertNull(OcrTextPipeline.cleanAndFilterOcrText("||| ___ ~~ •", "English"))
        assertNull(OcrTextPipeline.cleanAndFilterOcrText("سلام این یک تست زیرنویس است", "English"))
        assertEquals(
            "Watch your back, soldier!",
            OcrTextPipeline.cleanAndFilterOcrText("|  Watch your\nback, soldier! ~ ", "English")
        )
    }

    @Test
    fun `stability state machine suppresses duplicates holds flicker and limits tts to subtitle`() {
        val coordinator = TextStabilityCoordinator()
        val subtitleZone = ZoneConfig.defaults().first { it.group == ZoneGroup.SUBTITLE }.copy(ttsEnabled = true)
        val guideZone = ZoneConfig.defaults().first { it.group == ZoneGroup.GUIDE }.copy(isActive = true, ttsEnabled = true)

        // Frame 1 at t=1000ms held for stabilization, promoted after DEFAULT_SETTLE_DELAY_MS (80ms)
        assertNull(coordinator.evaluateZoneObservation(subtitleZone, "We must leave now.", 1000L, true, nowMs = 1000L))
        val d1 = coordinator.evaluateZoneObservation(subtitleZone, "We must leave now.", 1000L, true, nowMs = 1090L)
        assertNotNull(d1)
        assertTrue(d1!!.shouldTranslate)
        assertTrue(d1.shouldSpeak)

        // Exact duplicate scan -> suppressed completely
        assertNull(coordinator.evaluateZoneObservation(subtitleZone, "We must leave now.", 1000L, true, nowMs = 1350L))

        // 1-char OCR flicker on same sentence -> suppressed
        assertNull(coordinator.evaluateZoneObservation(subtitleZone, "We must leave now", 1000L, true, nowMs = 1700L))

        // Brief empty frame (< 1000ms hold) -> do NOT clear yet
        assertNull(coordinator.evaluateZoneObservation(subtitleZone, null, 1000L, true, nowMs = 2000L))
        assertNull(coordinator.evaluateZoneObservation(subtitleZone, null, 1000L, true, nowMs = 2600L))

        // Past hold duration -> emit clear
        val cleared = coordinator.evaluateZoneObservation(subtitleZone, null, 1000L, true, nowMs = 3100L)
        assertNotNull(cleared)
        assertTrue(cleared!!.shouldClearOverlay)
        assertFalse(cleared.shouldSpeak)
        assertTrue(cleared.sequenceNumber > d1.sequenceNumber)

        // Returning after clear -> held then translates & speaks again
        assertNull(coordinator.evaluateZoneObservation(subtitleZone, "We must leave now.", 1000L, true, nowMs = 3500L))
        val returned = coordinator.evaluateZoneObservation(subtitleZone, "We must leave now.", 1000L, true, nowMs = 3590L)
        assertNotNull(returned)
        assertTrue(returned!!.shouldSpeak)

        // GUIDE zone must NEVER speak even if flag forced
        assertNull(coordinator.evaluateZoneObservation(guideZone, "Press X to reload", 1000L, true, nowMs = 3600L))
        val guideDecision = coordinator.evaluateZoneObservation(guideZone, "Press X to reload", 1000L, true, nowMs = 3690L)
        assertNotNull(guideDecision)
        assertTrue(guideDecision!!.shouldTranslate)
        assertFalse(guideDecision.shouldSpeak)
    }

    @Test
    fun `consensus mode blocks single frame ocr glitch and promotes on consecutive match`() {
        val coordinator = TextStabilityCoordinator()
        val subtitleZone = ZoneConfig.defaults().first { it.group == ZoneGroup.SUBTITLE }

        // Frame 1: tentative reading -> held back
        assertNull(
            coordinator.evaluateZoneObservation(
                zone = subtitleZone,
                filteredText = "Defend the artifact!",
                transientHoldMs = 1500L,
                globalTtsEnabled = false,
                nowMs = 1000L,
                requireConsensus = true
            )
        )

        // Frame 2 with different noisy text -> resets consensus, still held back
        assertNull(
            coordinator.evaluateZoneObservation(
                zone = subtitleZone,
                filteredText = "Follow Cortana now.",
                transientHoldMs = 1500L,
                globalTtsEnabled = false,
                nowMs = 1350L,
                requireConsensus = true
            )
        )

        // Frame 3 confirms Frame 2 -> promoted!
        val committed = coordinator.evaluateZoneObservation(
            zone = subtitleZone,
            filteredText = "Follow Cortana now.",
            transientHoldMs = 1500L,
            globalTtsEnabled = false,
            nowMs = 1700L,
            requireConsensus = true
        )
        assertNotNull(committed)
        assertEquals("Follow Cortana now.", committed!!.normalizedText)
        assertTrue(committed.shouldTranslate)
    }

    @Test
    fun `ocr strips leading magnifying glass icon noise and prevents static label repeats`() {
        assertEquals("Search", OcrTextPipeline.cleanAndFilterOcrText("Q Search", "English"))
        assertEquals("Search", OcrTextPipeline.cleanAndFilterOcrText("O Search", "English"))
        assertEquals("Settings", OcrTextPipeline.cleanAndFilterOcrText("0 Settings", "English"))

        val coordinator = TextStabilityCoordinator()
        val zone = ZoneConfig.defaults().first { it.group == ZoneGroup.GUIDE }.copy(isActive = true)

        assertNull(coordinator.evaluateZoneObservation(zone, "Search", 1500L, globalTtsEnabled = false, nowMs = 1000L))
        val d1 = coordinator.evaluateZoneObservation(zone, "Search", 1500L, globalTtsEnabled = false, nowMs = 1090L)
        assertNotNull(d1)
        assertEquals("Search", d1!!.normalizedText)

        // Repeated static frames or stray single-letter prefix jitter must be completely suppressed
        assertNull(coordinator.evaluateZoneObservation(zone, "Search", 1500L, globalTtsEnabled = false, nowMs = 2000L))
        assertNull(coordinator.evaluateZoneObservation(zone, "q search", 1500L, globalTtsEnabled = false, nowMs = 3000L))
        assertNull(coordinator.evaluateZoneObservation(zone, "Search.", 1500L, globalTtsEnabled = false, nowMs = 4000L))
    }

    @Test
    fun `debounceMs holds text until elapsed and exposes deterministic contentHash`() {
        val coordinator = TextStabilityCoordinator()
        val subtitleZone = ZoneConfig.defaults().first { it.group == ZoneGroup.SUBTITLE }.copy(ttsEnabled = true)

        val h1 = TextStabilityCoordinator.computeContentHash(
            TextStabilityCoordinator.canonicalizeForComparison("Q Follow the road!")
        )
        val h2 = TextStabilityCoordinator.computeContentHash(
            TextStabilityCoordinator.canonicalizeForComparison("Follow the road")
        )
        assertTrue(h1.isNotEmpty())
        assertEquals(h1, h2)

        // First frame at t=1000ms with 400ms debounce -> held in pending buffer
        assertNull(
            coordinator.evaluateZoneObservation(
                zone = subtitleZone,
                filteredText = "Follow the road!",
                transientHoldMs = 1500L,
                globalTtsEnabled = true,
                nowMs = 1000L,
                debounceMs = 400L
            )
        )

        // Frame at t=1250ms (< 400ms elapsed) -> still debounced
        assertNull(
            coordinator.evaluateZoneObservation(
                zone = subtitleZone,
                filteredText = "Follow the road!",
                transientHoldMs = 1500L,
                globalTtsEnabled = true,
                nowMs = 1250L,
                debounceMs = 400L
            )
        )

        // Frame at t=1450ms (>= 400ms elapsed) -> promoted with deterministic hash
        val promoted = coordinator.evaluateZoneObservation(
            zone = subtitleZone,
            filteredText = "Follow the road!",
            transientHoldMs = 1500L,
            globalTtsEnabled = true,
            nowMs = 1450L,
            debounceMs = 400L
        )
        assertNotNull(promoted)
        assertEquals(h1, promoted!!.contentHash)
        assertEquals(h1, coordinator.getActiveHash(subtitleZone.id))
        assertTrue(promoted.shouldTranslate)
        assertTrue(promoted.shouldSpeak)

        // Subsequent identical frame -> zero re-translation / flicker
        assertNull(
            coordinator.evaluateZoneObservation(
                zone = subtitleZone,
                filteredText = "Follow the road!",
                transientHoldMs = 1500L,
                globalTtsEnabled = true,
                nowMs = 1800L,
                debounceMs = 400L
            )
        )
    }

    @Test
    fun `ocr cleaner strips excessive question exclamation clusters and single letter gibberish`() {
        assertNull(OcrTextPipeline.cleanAndFilterOcrText("??!! ???", "English"))
        assertNull(OcrTextPipeline.cleanAndFilterOcrText("!@# ?? a x", "English"))
        assertNull(OcrTextPipeline.cleanAndFilterOcrText("x ? k !", "English"))
        assertEquals("Hello", OcrTextPipeline.cleanAndFilterOcrText("??!! Hello ??", "English"))
        assertEquals("What?", OcrTextPipeline.cleanAndFilterOcrText("What??!!", "English"))
    }

    @Test
    fun `zero debounce promotes clean subtitle on first frame within 250ms speed budget`() {
        val coordinator = TextStabilityCoordinator()
        val subtitleZone = ZoneConfig.defaults().first { it.group == ZoneGroup.SUBTITLE }.copy(ttsEnabled = true)

        // Unverified OCR with debounceMs=0 still enforces MIN_HOLD_SETTLE_MS (60ms) before promoting
        val unverifiedFirst = coordinator.evaluateZoneObservation(
            zone = subtitleZone,
            filteredText = "Move to extraction point.",
            transientHoldMs = 1500L,
            globalTtsEnabled = true,
            nowMs = 1000L,
            requireConsensus = false,
            debounceMs = 0L,
            isInstantPackVerified = false
        )
        assertNull(unverifiedFirst)
        val unverifiedSettled = coordinator.evaluateZoneObservation(
            zone = subtitleZone,
            filteredText = "Move to extraction point.",
            transientHoldMs = 1500L,
            globalTtsEnabled = true,
            nowMs = 1070L,
            requireConsensus = false,
            debounceMs = 0L,
            isInstantPackVerified = false
        )
        assertNotNull(unverifiedSettled)
        assertTrue(unverifiedSettled!!.shouldTranslate)
        assertTrue(unverifiedSettled.shouldSpeak)
        assertEquals("Move to extraction point.", unverifiedSettled.normalizedText)

        // Pack-verified cue promotes immediately on first frame (0ms)
        val instantPackVerified = coordinator.evaluateZoneObservation(
            zone = subtitleZone,
            filteredText = "Extraction chopper inbound!",
            transientHoldMs = 1500L,
            globalTtsEnabled = true,
            nowMs = 1100L,
            requireConsensus = false,
            debounceMs = 0L,
            isInstantPackVerified = true
        )
        assertNotNull(instantPackVerified)
        assertEquals("Extraction chopper inbound!", instantPackVerified!!.normalizedText)
    }

    @Test
    fun `ocr cleaner rejects hud fps counters health ratios timers and consonant gibberish`() {
        assertNull(OcrTextPipeline.cleanAndFilterOcrText("HP 85/100 60fps 12ms", "English"))
        assertNull(OcrTextPipeline.cleanAndFilterOcrText("01:45 0/30 +250 XP", "English"))
        assertNull(OcrTextPipeline.cleanAndFilterOcrText("[LT+RT] 120ms", "English"))
        assertNull(OcrTextPipeline.cleanAndFilterOcrText("xkq ! ? 99", "English"))
        assertEquals(
            "Press E to open door",
            OcrTextPipeline.cleanAndFilterOcrText("[12ms] Press E to open door", "English")
        )
    }

    @Test
    fun `free capture zone speaks when ttsEnabled while objective and guide remain silent`() {
        val coordinator = TextStabilityCoordinator()
        val freeZone = ZoneConfig.defaults().first { it.group == ZoneGroup.FREE }.copy(isActive = true, ttsEnabled = true)
        val objZone = ZoneConfig.defaults().first { it.group == ZoneGroup.OBJECTIVE }.copy(isActive = true, ttsEnabled = true)

        assertNull(
            coordinator.evaluateZoneObservation(
                zone = freeZone,
                filteredText = "Find the hidden key in the vault.",
                transientHoldMs = 1500L,
                globalTtsEnabled = true,
                nowMs = 1000L
            )
        )
        val freeDecision = coordinator.evaluateZoneObservation(
            zone = freeZone,
            filteredText = "Find the hidden key in the vault.",
            transientHoldMs = 1500L,
            globalTtsEnabled = true,
            nowMs = 1090L
        )
        assertNotNull(freeDecision)
        assertTrue(freeDecision!!.shouldTranslate)
        assertTrue(freeDecision.shouldSpeak)

        assertNull(
            coordinator.evaluateZoneObservation(
                zone = objZone,
                filteredText = "Objective: Reach the tower",
                transientHoldMs = 1500L,
                globalTtsEnabled = true,
                nowMs = 1200L
            )
        )
        val objDecision = coordinator.evaluateZoneObservation(
            zone = objZone,
            filteredText = "Objective: Reach the tower",
            transientHoldMs = 1500L,
            globalTtsEnabled = true,
            nowMs = 1290L
        )
        assertNotNull(objDecision)
        assertTrue(objDecision!!.shouldTranslate)
        assertFalse(objDecision.shouldSpeak)
    }

    @Test
    fun `ocr cleaner blocks hardware hud acronyms and tiny fragments while keeping real dialogue`() {
        assertNull(OcrTextPipeline.cleanAndFilterOcrText("FPS", "English"))
        assertNull(OcrTextPipeline.cleanAndFilterOcrText("HDR", "English"))
        assertNull(OcrTextPipeline.cleanAndFilterOcrText("RTX", "English"))
        assertNull(OcrTextPipeline.cleanAndFilterOcrText("DLSS", "English"))
        assertNull(OcrTextPipeline.cleanAndFilterOcrText("A", "English"))
        assertEquals("OK", OcrTextPipeline.cleanAndFilterOcrText("OK", "English"))
        assertEquals(
            "Watch your back, soldier!",
            OcrTextPipeline.cleanAndFilterOcrText("Watch your back, soldier!", "English")
        )
    }

    @Test
    fun `tiny single-word fragment cannot instantly clobber active long subtitle without consensus`() {
        val coordinator = TextStabilityCoordinator()
        val subtitleZone = ZoneConfig.defaults().first { it.group == ZoneGroup.SUBTITLE }.copy(ttsEnabled = true)

        assertNull(
            coordinator.evaluateZoneObservation(
                zone = subtitleZone,
                filteredText = "We need to secure the bridge before nightfall.",
                transientHoldMs = 1500L,
                globalTtsEnabled = true,
                nowMs = 1000L
            )
        )
        val active = coordinator.evaluateZoneObservation(
            zone = subtitleZone,
            filteredText = "We need to secure the bridge before nightfall.",
            transientHoldMs = 1500L,
            globalTtsEnabled = true,
            nowMs = 1090L
        )
        assertNotNull(active)

        // Single-frame stray short fragment while long subtitle is active -> held back!
        val singleFlicker = coordinator.evaluateZoneObservation(
            zone = subtitleZone,
            filteredText = "Run",
            transientHoldMs = 1500L,
            globalTtsEnabled = true,
            nowMs = 1120L
        )
        assertNull(singleFlicker)
    }

    @Test
    fun `portrait and landscape rotation keep overlay geometry and screen capture crop 1-to-1 aligned`() {
        val zone = ZoneConfig(
            id = 1,
            group = ZoneGroup.SUBTITLE,
            isActive = true,
            xPercent = 0.08f,
            yPercent = 0.74f,
            widthPercent = 0.84f,
            heightPercent = 0.16f
        )

        // Portrait 1080x2400 -> overlay drag/resize normalized roundtrip & 1:1 ScreenCapture crop parity
        val pX = (zone.xPercent * 1080).toInt()
        val pY = (zone.yPercent * 2400).toInt()
        val pW = (zone.widthPercent * 1080).toInt()
        val pH = (zone.heightPercent * 2400).toInt()
        val portraitNorm = com.example.service.FloatingOverlayService.computeNormalizedZoneGeometry(pX, pY, pW, pH, 1080, 2400)
        val (pCapW, pCapH, _) = com.example.service.ScreenCaptureService.scaleCaptureMetrics(1080, 2400, 420)
        assertTrue("Portrait capture must be taller than wide: ${pCapW}x${pCapH}", pCapH > pCapW)
        val portraitCrop = OcrTextPipeline.computeSafeCropRect(pCapW, pCapH, zone, 0f, 0f)
        assertEquals(portraitNorm[0], portraitCrop.left.toFloat() / pCapW, 0.02f)
        assertEquals(portraitNorm[1], portraitCrop.top.toFloat() / pCapH, 0.02f)
        assertEquals(portraitNorm[2], portraitCrop.width.toFloat() / pCapW, 0.02f)
        assertEquals(portraitNorm[3], portraitCrop.height.toFloat() / pCapH, 0.02f)

        // Landscape 2400x1080 (rotated 90 degrees) -> overlay drag/resize normalized roundtrip & 1:1 ScreenCapture crop parity
        val lX = (zone.xPercent * 2400).toInt()
        val lY = (zone.yPercent * 1080).toInt()
        val lW = (zone.widthPercent * 2400).toInt()
        val lH = (zone.heightPercent * 1080).toInt()
        val landscapeNorm = com.example.service.FloatingOverlayService.computeNormalizedZoneGeometry(lX, lY, lW, lH, 2400, 1080)
        val (lCapW, lCapH, _) = com.example.service.ScreenCaptureService.scaleCaptureMetrics(2400, 1080, 420)
        assertTrue("Landscape capture must be wider than tall: ${lCapW}x${lCapH}", lCapW > lCapH)
        val landscapeCrop = OcrTextPipeline.computeSafeCropRect(lCapW, lCapH, zone, 0f, 0f)
        assertEquals(landscapeNorm[0], landscapeCrop.left.toFloat() / lCapW, 0.02f)
        assertEquals(landscapeNorm[1], landscapeCrop.top.toFloat() / lCapH, 0.02f)
        assertEquals(landscapeNorm[2], landscapeCrop.width.toFloat() / lCapW, 0.02f)
        assertEquals(landscapeNorm[3], landscapeCrop.height.toFloat() / lCapH, 0.02f)
    }

    @Test
    fun `runtime host updateZone applies rapid sequential drags synchronously without snapback`() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val host = com.example.engine.XboxSubRuntimeHost.get(ctx)
        host.resetZones()

        // Simulate 10 rapid drag deltas in tight loop (as happens during touch drag on floating overlay)
        repeat(10) {
            host.updateZone(1) { cur ->
                cur.copy(xPercent = (cur.xPercent + 0.01f).coerceIn(0f, 1f - cur.widthPercent))
            }
        }
        val updated = host.zones.value.first { it.id == 1 }
        assertTrue("Expected synchronous drag progress >= 0.14f, got ${updated.xPercent}", updated.xPercent >= 0.14f)
        host.resetZones()
    }

    @Test
    fun `app branding sets developer to Mahdi Kamali and contains zero Google AI Studio strings`() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals("XboxSub", ctx.getString(R.string.app_name))
        assertEquals("مهدی کمالی", ctx.getString(R.string.developer_name))
        assertTrue(ctx.getString(R.string.app_about_footer).contains("مهدی کمالی"))
        assertFalse(ctx.getString(R.string.app_about_footer).contains("Google AI Studio", ignoreCase = true))
    }

    @Test
    fun `default ocr scan rate is inside 15-20 scans per second and invalidateZone enables immediate retry`() {
        val defaultInterval = com.example.model.AppSettingsState().ocrScanIntervalMs
        assertTrue("Expected default interval in 50..75ms (13-20 FPS), got $defaultInterval", defaultInterval in 50L..75L)

        val coordinator = TextStabilityCoordinator()
        val zone = ZoneConfig.defaults().first { it.group == ZoneGroup.SUBTITLE }
        assertNull(coordinator.evaluateZoneObservation(zone, "Reload your rifle!", 1500L, false, nowMs = 1000L))
        val first = coordinator.evaluateZoneObservation(zone, "Reload your rifle!", 1500L, false, nowMs = 1090L)
        assertNotNull(first)
        assertNotNull(coordinator.getActiveHash(zone.id))

        // Simulate translation error -> invalidateZone clears lock so retry commits on the next settled observation
        coordinator.invalidateZone(zone.id)
        assertNull(coordinator.getActiveHash(zone.id))
        assertNull(coordinator.evaluateZoneObservation(zone, "Reload your rifle!", 1500L, false, nowMs = 1145L))
        val retry = coordinator.evaluateZoneObservation(zone, "Reload your rifle!", 1500L, false, nowMs = 1235L)
        assertNotNull(retry)
        assertEquals("Reload your rifle!", retry!!.normalizedText)
    }

    @Test
    fun `progressive typewriter subtitle growth coalesces without bursting while distinct sentences fire cleanly`() {
        val coordinator = TextStabilityCoordinator()
        val zone = ZoneConfig.defaults().first { it.group == ZoneGroup.SUBTITLE }

        // Initial sentence held then committed after settle delay
        assertNull(coordinator.evaluateZoneObservation(zone, "Watch out", 1500L, false, nowMs = 1000L))
        val d1 = coordinator.evaluateZoneObservation(zone, "Watch out", 1500L, false, nowMs = 1090L)
        assertNotNull(d1)

        // Progressive typing extension 55ms later -> held briefly so partial words don't burst
        assertNull(coordinator.evaluateZoneObservation(zone, "Watch out behind", 1500L, false, nowMs = 1145L))
        assertNull(coordinator.evaluateZoneObservation(zone, "Watch out behind you!", 1500L, false, nowMs = 1200L))

        // Once stabilized for >= 110ms -> emits one clean completed sentence
        val completed = coordinator.evaluateZoneObservation(zone, "Watch out behind you!", 1500L, false, nowMs = 1320L)
        assertNotNull(completed)
        assertEquals("Watch out behind you!", completed!!.normalizedText)

        // Completely distinct next sentence -> held for settle delay then commits cleanly
        assertNull(coordinator.evaluateZoneObservation(zone, "Take cover near the wall!", 1500L, false, nowMs = 1390L))
        val distinct = coordinator.evaluateZoneObservation(zone, "Take cover near the wall!", 1500L, false, nowMs = 1480L)
        assertNotNull(distinct)
        assertEquals("Take cover near the wall!", distinct!!.normalizedText)
    }

    @Test
    fun `dense 16x8 visual fingerprint detects thin subtitle band appearing on dark scene`() {
        val darkBmp = Bitmap.createBitmap(320, 96, Bitmap.Config.ARGB_8888)
        darkBmp.eraseColor(android.graphics.Color.rgb(12, 12, 16))
        val fpEmpty = OcrTextPipeline.computeZoneVisualFingerprint(darkBmp)

        val withSubBmp = darkBmp.copy(Bitmap.Config.ARGB_8888, true)
        for (y in 42..54) {
            for (x in 40..280) {
                withSubBmp.setPixel(x, y, android.graphics.Color.rgb(255, 240, 200))
            }
        }
        val fpWithSub = OcrTextPipeline.computeZoneVisualFingerprint(withSubBmp)

        darkBmp.recycle()
        withSubBmp.recycle()
        assertTrue("Expected distinct fingerprint when thin subtitle appears", fpEmpty != fpWithSub)
    }

    @Test
    fun `white subtitle preprocessor isolates borderless white text over bright sky background`() {
        val brightSky = Bitmap.createBitmap(260, 64, Bitmap.Config.ARGB_8888)
        // Bright daylight sky (RGB 165, 195, 225) with borderless pure-white text strokes
        brightSky.eraseColor(android.graphics.Color.rgb(165, 195, 225))
        for (y in 24..38) {
            for (x in 30..210) {
                if ((x % 12) in 0..4) {
                    brightSky.setPixel(x, y, android.graphics.Color.rgb(252, 252, 252))
                }
            }
        }
        val enhanced = OcrTextPipeline.buildWhiteSubtitleEnhancedBitmap(brightSky)
        assertNotNull("White subtitle enhancer must isolate bright white strokes over daylight sky", enhanced)
        assertTrue("Expected upscaled width > 260, got ${enhanced!!.width}", enhanced.width > 260)
        // Verify soft anti-aliased dark core glyph ink (0..55 gray) exists on white paper
        var darkGlyphPixels = 0
        for (y in 0 until enhanced.height step 2) {
            for (x in 0 until enhanced.width step 2) {
                val px = enhanced.getPixel(x, y)
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                if (r <= 55 && g <= 55 && b <= 55) darkGlyphPixels++
            }
        }
        assertTrue("Expected isolated dark anti-aliased glyph pixels > 50, got $darkGlyphPixels", darkGlyphPixels > 50)
        brightSky.recycle()
        enhanced.recycle()
    }

    @Test
    fun `game zone profiles serialize phone zones and tv box layouts together including GTA V preset`() {
        val presets = com.example.model.GameZoneProfile.builtInPresets()
        val gta = presets.first { it.id == com.example.model.GameZoneProfile.ID_GTA_V }
        assertEquals(4, gta.phoneZones.size)
        assertEquals(4, gta.tvLayouts.size)
        val tvPhoneBox = gta.tvLayouts.first { it.group == ZoneGroup.OBJECTIVE }
        assertTrue(tvPhoneBox.heightPercent >= 0.40f)
        assertTrue(tvPhoneBox.widthPercent <= 0.30f)

        val custom = gta.copy(id = "custom_test_1", name = "Cyberpunk Custom", isBuiltIn = false)
        val encoded = com.example.model.GameZoneProfile.toJsonArray(listOf(custom))
        val decoded = com.example.model.GameZoneProfile.fromJsonArray(encoded)
        val decodedCustom = decoded.firstOrNull { it.id == "custom_test_1" }
        assertNotNull(decodedCustom)
        assertEquals("Cyberpunk Custom", decodedCustom!!.name)
        assertEquals(4, decodedCustom.tvLayouts.size)
        assertEquals(
            tvPhoneBox.heightPercent,
            decodedCustom.tvLayouts.first { it.group == ZoneGroup.OBJECTIVE }.heightPercent,
            0.01f
        )
    }

    @Test
    fun `ps5 subtitle script engine parses SRT, ASS, VTT, JSON, CSV, TXT and fuzzy matches bilingual OCR`() {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val engine = com.example.engine.SubtitleScriptEngine(scope)

        // 1. Bilingual SRT
        val srt = """
            1
            00:00:01,000 --> 00:00:04,500
            Why did I move here? I guess it was the weather.
            چرا اومدم اینجا؟ فکر کنم به‌خاطر آب‌وهواش بود.

            2
            00:00:05,000 --> 00:00:08,000
            Get in the car, Franklin!
            سوار ماشین شو فرانکلین!
        """.trimIndent()
        val stSrt = engine.loadRawScriptForTest("gtav_intro.srt", srt)
        assertEquals(com.example.engine.SubtitleScriptFormat.SRT, stSrt.format)
        assertEquals(2, stSrt.totalCues)
        assertEquals(com.example.engine.SubtitleSyncMode.BILINGUAL_OCR, stSrt.mode)

        // Fuzzy OCR match with slight OCR typo ("l" vs "I")
        val match = engine.matchOcrText("Why did l move here? I guess it was the weather")
        assertNotNull(match)
        assertEquals("چرا اومدم اینجا؟ فکر کنم به‌خاطر آب‌وهواش بود.", match!!.cue.translatedText)

        // 2. ASS with \pos mapping to top-left GUIDE box
        val ass = """
            [Script Info]
            PlayResX: 1920
            PlayResY: 1080
            [Events]
            Dialogue: 0,0:00:02.00,0:00:06.00,Default,,0,0,0,,{\pos(200,120)}Press R1 to take cover.\Nبرای سنگر گرفتن R1 را بزنید.
        """.trimIndent()
        val (assFmt, assCues) = com.example.engine.SubtitleScriptEngine.parseScriptContent("tips.ass", ass)
        assertEquals(com.example.engine.SubtitleScriptFormat.ASS, assFmt)
        assertEquals(1, assCues.size)
        assertEquals(ZoneGroup.GUIDE, assCues.first().groupHint)

        // 3. VTT, JSON, CSV, TXT
        val (_, vttCues) = com.example.engine.SubtitleScriptEngine.parseScriptContent(
            "cutscene.vtt",
            "WEBVTT\n\n00:01.000 --> 00:04.000\nسلام فرمانده"
        )
        assertEquals(1, vttCues.size)

        val (_, jsonCues) = com.example.engine.SubtitleScriptEngine.parseScriptContent(
            "ps5_dump.json",
            """{"Hold the line!":"خط را نگه دارید!","Follow me":"دنبالم بیا"}"""
        )
        assertEquals(2, jsonCues.size)

        val (_, csvCues) = com.example.engine.SubtitleScriptEngine.parseScriptContent(
            "script.csv",
            "en,fa\n\"Watch out!\",\"مراقب باش!\""
        )
        assertEquals(1, csvCues.size)

        val (_, txtCues) = com.example.engine.SubtitleScriptEngine.parseScriptContent(
            "notes.txt",
            "Mission Passed | ماموریت با موفقیت انجام شد"
        )
        assertEquals(1, txtCues.size)
    }

    @Test
    fun `microsoft xbox auth manager enforces strict https host allowlist`() {
        val okUrl = com.example.engine.MicrosoftXboxAuthManager.validateAllowedHttpsUrl(
            com.example.engine.MicrosoftXboxAuthManager.DEVICE_CODE_ENDPOINT
        )
        assertEquals("https", okUrl.protocol)

        var rejectedHttp = false
        try {
            com.example.engine.MicrosoftXboxAuthManager.validateAllowedHttpsUrl("http://login.microsoftonline.com/test")
        } catch (_: IllegalArgumentException) {
            rejectedHttp = true
        }
        assertTrue("HTTP URL must be rejected", rejectedHttp)

        var rejectedHost = false
        try {
            com.example.engine.MicrosoftXboxAuthManager.validateAllowedHttpsUrl("https://evil.example.com/oauth")
        } catch (_: IllegalArgumentException) {
            rejectedHost = true
        }
        assertTrue("Non-Microsoft host must be rejected", rejectedHost)
    }

    @Test
    fun `zip subtitle pack extracts into isolated per-game folder, auto-pairs EN+FA files, detects sections and reloads`() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val baos = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(baos).use { zos ->
            fun addEntry(path: String, text: String) {
                zos.putNextEntry(java.util.zip.ZipEntry(path))
                zos.write(text.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            addEntry(
                "GTAV_Pack/dialogue_en.srt",
                """
                1
                00:00:01,000 --> 00:00:04,000
                Get down behind the truck!

                2
                00:00:05,000 --> 00:00:08,000
                Let's move before the cops arrive.
                """.trimIndent()
            )
            addEntry(
                "GTAV_Pack/dialogue_fa.srt",
                """
                1
                00:00:01,000 --> 00:00:04,000
                پشت کامیون سنگر بگیر!

                2
                00:00:05,000 --> 00:00:08,000
                بیا بریم قبل از اینکه پلیسا برسن.
                """.trimIndent()
            )
            addEntry(
                "GTAV_Pack/guide/tips.json",
                """{"Press L1 to open the weapon wheel":"برای باز کردن منوی سلاح، L1 را بزن"}"""
            )
            addEntry(
                "GTAV_Pack/phone/sms.txt",
                "Meet Lester at the garment factory | لستر رو توی کارخونه پوشاک ببین"
            )
        }

        val importResult = com.example.engine.GameSubtitlePackRepository.importPackFromBytes(
            baseFilesDir = ctx.filesDir,
            archiveFileName = "GTA_V_Farsi.zip",
            bytes = baos.toByteArray(),
            preferredGameName = "GTA V Test Pack"
        )
        assertTrue("ZIP import failed: ${importResult.exceptionOrNull()?.message}", importResult.isSuccess)
        val loaded = importResult.getOrThrow()
        assertEquals("GTA V Test Pack", loaded.summary.gameName)
        assertTrue("Expected isolated folderName", loaded.summary.folderName.isNotBlank())
        assertTrue("Expected >= 4 cues across sections, got ${loaded.summary.totalCues}", loaded.summary.totalCues >= 4)
        assertTrue("Expected bilingual auto-pairing >= 4, got ${loaded.summary.bilingualCues}", loaded.summary.bilingualCues >= 4)
        assertTrue("Expected GUIDE section detected", (loaded.summary.sectionCounts[ZoneGroup.GUIDE] ?: 0) >= 1)
        assertTrue("Expected OBJECTIVE/phone section detected", (loaded.summary.sectionCounts[ZoneGroup.OBJECTIVE] ?: 0) >= 1)

        // Reload from persisted isolated folder
        val reloaded = com.example.engine.GameSubtitlePackRepository.loadPackById(ctx, loaded.summary.packId)
        assertNotNull("Reload failed for pack ${loaded.summary.packId}", reloaded)
        assertEquals(loaded.cues.size, reloaded!!.cues.size)

        // Activate in SubtitleScriptEngine and test O(1) exact + zone-hinted lookup
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val engine = com.example.engine.SubtitleScriptEngine(scope)
        engine.activateLoadedPack(reloaded)

        val exactDialogue = engine.matchOcrText("Get down behind the truck!", ZoneGroup.SUBTITLE)
        assertNotNull(exactDialogue)
        assertEquals("پشت کامیون سنگر بگیر!", exactDialogue!!.cue.translatedText)

        val guideMatch = engine.matchOcrText("Press L1 to open the weapon wheel", ZoneGroup.GUIDE)
        assertNotNull(guideMatch)
        assertEquals(ZoneGroup.GUIDE, guideMatch!!.cue.groupHint)

        val phoneMatch = engine.matchOcrText("Meet Lester at the garment factory", ZoneGroup.OBJECTIVE)
        assertNotNull(phoneMatch)
        assertEquals("لستر رو توی کارخونه پوشاک ببین", phoneMatch!!.cue.translatedText)

        // Cleanup test folder
        assertTrue(com.example.engine.GameSubtitlePackRepository.deletePack(ctx, loaded.summary.packId))
    }

    @Test
    fun `white subtitle enhancer adds 16px white quiet zone around isolated glyphs`() {
        val src = Bitmap.createBitmap(240, 60, Bitmap.Config.ARGB_8888)
        src.eraseColor(android.graphics.Color.rgb(150, 175, 200))
        for (y in 20..36) {
            for (x in 24..200) {
                if ((x % 10) in 0..3) {
                    src.setPixel(x, y, android.graphics.Color.rgb(255, 255, 255))
                }
            }
        }
        val enhanced = OcrTextPipeline.buildWhiteSubtitleEnhancedBitmap(src)
        assertNotNull(enhanced)
        // Outer corners inside the 16px quiet zone MUST be pure white
        assertEquals(android.graphics.Color.WHITE, enhanced!!.getPixel(0, 0))
        assertEquals(android.graphics.Color.WHITE, enhanced.getPixel(enhanced.width - 1, enhanced.height - 1))
        assertEquals(android.graphics.Color.WHITE, enhanced.getPixel(8, 8))
        src.recycle()
        enhanced.recycle()
    }

    @Test
    fun `gaming persian translator polish fixes awkward literal phrasing into natural gaming tone`() {
        val polished1 = com.example.engine.TranslationEngineManager.polishPersianGamingTranslation(
            input = "سریع پوشش بگیر و چرخ سلاح را باز کن!"
        )
        assertTrue("Expected سنگر بگیر in '$polished1'", polished1.contains("سنگر بگیر"))
        assertTrue("Expected منوی سلاح in '$polished1'", polished1.contains("منوی سلاح"))

        val polished2 = com.example.engine.TranslationEngineManager.polishPersianGamingTranslation(
            input = "هدر رفته"
        )
        assertEquals("کشته شدی", polished2)
    }

    @Test
    fun `default GTA V persian pack seeds cleanly with all 4 sections and raw files`() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        // Clean any prior test state
        com.example.engine.GameSubtitlePackRepository.deletePack(
            ctx,
            com.example.engine.GameSubtitlePackRepository.DEFAULT_GTA_V_PACK_ID
        )
        val restored = com.example.engine.GameSubtitlePackRepository.restoreDefaultGtaVPack(ctx)
        assertTrue(
            "Default GTA V pack restore failed: ${restored.exceptionOrNull()?.message}",
            restored.isSuccess
        )
        val loaded = restored.getOrThrow()
        assertEquals(
            com.example.engine.GameSubtitlePackRepository.DEFAULT_GTA_V_PACK_ID,
            loaded.summary.packId
        )
        assertTrue("Expected >= 200 GTA V cues, got ${loaded.summary.totalCues}", loaded.summary.totalCues >= 200)
        assertTrue("Expected SUBTITLE cues", (loaded.summary.sectionCounts[ZoneGroup.SUBTITLE] ?: 0) >= 50)
        assertTrue("Expected GUIDE cues", (loaded.summary.sectionCounts[ZoneGroup.GUIDE] ?: 0) >= 40)
        assertTrue("Expected OBJECTIVE cues", (loaded.summary.sectionCounts[ZoneGroup.OBJECTIVE] ?: 0) >= 40)
        assertTrue("Expected FREE cues", (loaded.summary.sectionCounts[ZoneGroup.FREE] ?: 0) >= 40)

        val rawFiles = com.example.engine.GameSubtitlePackRepository.listPackRawFiles(ctx, loaded.summary.packId)
        assertTrue("Expected at least 7 GTA V pack files (base + extended), got ${rawFiles.size}", rawFiles.size >= 7)
        val paths = rawFiles.map { it.relativePath }.toSet()
        assertTrue(paths.contains("dialogue/prologue_and_intro.srt"))
        assertTrue(paths.contains("guide/hud_and_controls.json"))
        assertTrue(paths.contains("guide/gameplay_prompts_extended.json"))
        assertTrue(paths.contains("phone/smartphone_and_objectives.txt"))
        assertTrue(paths.contains("phone/messages_and_files_extended.txt"))
        assertTrue(paths.contains("free/menus_and_alerts.json"))
        assertTrue(paths.contains("free/menus_and_settings_extended.json"))

        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val engine = com.example.engine.SubtitleScriptEngine(scope)
        engine.activateLoadedPack(loaded)
        val hit = engine.matchOcrText("You forget a thousand things every day, pal. Make sure this is one of them.", ZoneGroup.SUBTITLE)
        assertNotNull("Expected iconic Michael dialogue match from default GTA V pack", hit)
        assertTrue("Expected Persian translation", hit!!.cue.translatedText.any { it in '\u0600'..'\u06FF' })
    }

    @Test
    fun `pack raw file edit recompile and live cue editor persist changes immediately`() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val restored = com.example.engine.GameSubtitlePackRepository.restoreDefaultGtaVPack(ctx).getOrThrow()
        val packId = restored.summary.packId

        // 1. Add a new raw custom file and recompile
        val added = com.example.engine.GameSubtitlePackRepository.savePackRawFileAndRecompile(
            context = ctx,
            packId = packId,
            relativePath = "dialogue/custom_test.txt",
            newContent = "Follow the damn train, CJ! | دنبال اون قطار لعنتی برو سی‌جی!"
        )
        assertTrue("Raw file save failed: ${added.exceptionOrNull()?.message}", added.isSuccess)
        val updatedAfterRaw = added.getOrThrow()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val engine = com.example.engine.SubtitleScriptEngine(scope)
        engine.activateLoadedPack(updatedAfterRaw)

        val rawHit = engine.matchOcrText("Follow the damn train, CJ!", ZoneGroup.SUBTITLE)
        assertNotNull("Expected newly saved raw file cue to match immediately", rawHit)
        assertEquals("دنبال اون قطار لعنتی برو سی‌جی!", rawHit!!.cue.translatedText)

        // 2. Live cue editor modification
        val modifiedCues = updatedAfterRaw.cues.map { cue ->
            if (cue.sourceText.contains("Follow the damn train")) {
                cue.copy(translatedText = "سریع بیفت دنبال قطار!")
            } else {
                cue
            }
        }
        val savedCuesResult = com.example.engine.GameSubtitlePackRepository.saveEditedPackCues(
            context = ctx,
            packId = packId,
            updatedCues = modifiedCues
        )
        assertTrue("Live cue save failed: ${savedCuesResult.exceptionOrNull()?.message}", savedCuesResult.isSuccess)
        engine.activateLoadedPack(savedCuesResult.getOrThrow())
        val editedHit = engine.matchOcrText("Follow the damn train, CJ!", ZoneGroup.SUBTITLE)
        assertNotNull(editedHit)
        assertEquals("سریع بیفت دنبال قطار!", editedHit!!.cue.translatedText)

        // 3. Delete custom file and verify pack still compiles cleanly
        val afterDelete = com.example.engine.GameSubtitlePackRepository.deletePackRawFileAndRecompile(
            context = ctx,
            packId = packId,
            relativePath = "dialogue/custom_test.txt"
        )
        assertTrue("Raw file delete failed: ${afterDelete.exceptionOrNull()?.message}", afterDelete.isSuccess)
        val filesAfterDelete = com.example.engine.GameSubtitlePackRepository.listPackRawFiles(ctx, packId)
        assertTrue(filesAfterDelete.none { it.relativePath == "dialogue/custom_test.txt" })
    }

    @Test
    fun `gta v oxt parser parses key value entries and strips game formatting tags`() {
        val oxtSample = """
            Version 2 30
            {
                0x1A2B3C4D = ~r~Busted!~s~ Drop your weapon | ~r~دستگیر شدی!~s~ اسلحه رو بنداز
                PROL_01 = Press ~INPUT_CONTEXT~ to ~n~take cover
            }
        """.trimIndent()
        val (format, cues) = com.example.engine.SubtitleScriptEngine.parseScriptContent(
            fileName = "american.oxt",
            rawText = oxtSample
        )
        assertEquals(com.example.engine.SubtitleScriptFormat.OXT, format)
        assertEquals(2, cues.size)
        assertEquals("Busted! Drop your weapon", cues[0].sourceText)
        assertEquals("دستگیر شدی! اسلحه رو بنداز", cues[0].translatedText)
        assertTrue("Tags should be stripped: ${cues[1].sourceText}", !cues[1].sourceText.contains("~"))
    }

    @Test
    fun `all 8 built-in games install into isolated folders and switch without cross-contamination`() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val installed = com.example.engine.GamePackStoreRepository.installAllBuiltInPacks(ctx, overwriteExisting = true)
        assertEquals(8, installed.size)

        val expectedPackIds = listOf(
            com.example.engine.GameLibraryCatalog.PACK_GTA_V,
            com.example.engine.GameLibraryCatalog.PACK_GTA_IV,
            com.example.engine.GameLibraryCatalog.PACK_RDR2,
            com.example.engine.GameLibraryCatalog.PACK_TOMB_RAIDER_2013,
            com.example.engine.GameLibraryCatalog.PACK_RISE_TOMB_RAIDER,
            com.example.engine.GameLibraryCatalog.PACK_SHADOW_TOMB_RAIDER,
            com.example.engine.GameLibraryCatalog.PACK_RE7_BIOHAZARD,
            com.example.engine.GameLibraryCatalog.PACK_RE8_VILLAGE
        )
        expectedPackIds.forEach { packId ->
            val pack = installed.firstOrNull { it.summary.packId == packId }
            assertNotNull("Missing built-in pack: $packId", pack)
            assertTrue("Expected cues > 15 for $packId, got ${pack!!.summary.totalCues}", pack.summary.totalCues > 15)
            val rawFiles = com.example.engine.GameSubtitlePackRepository.listPackRawFiles(ctx, packId)
            assertTrue("Expected >= 3 files in isolated folder for $packId, got ${rawFiles.size}", rawFiles.size >= 3)
        }

        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val engine = com.example.engine.SubtitleScriptEngine(scope)

        // Activate RDR2 and verify Arthur dialogue matches (even without speaker prefix) while RE7 Baker dialogue does NOT leak
        val rdr2 = com.example.engine.GameSubtitlePackRepository.loadPackById(ctx, com.example.engine.GameLibraryCatalog.PACK_RDR2)!!
        engine.activateLoadedPack(rdr2)
        val arthurHit = engine.matchOcrText("We're running out of supplies, Dutch. Half the camp can barely walk.", ZoneGroup.SUBTITLE)
        assertNotNull("Expected RDR2 cue match", arthurHit)
        assertTrue(arthurHit!!.cue.translatedText.contains("آذوقه"))
        assertNull("RE7 line must NOT match when RDR2 pack is active", engine.matchOcrText("Welcome to the family, son!", ZoneGroup.SUBTITLE))

        // Switch cleanly to RE7 Biohazard and verify Jack Baker dialogue matches while RDR2 does NOT leak
        val re7 = com.example.engine.GameSubtitlePackRepository.loadPackById(ctx, com.example.engine.GameLibraryCatalog.PACK_RE7_BIOHAZARD)!!
        engine.activateLoadedPack(re7)
        val jackHit = engine.matchOcrText("Welcome to the family, son!", ZoneGroup.SUBTITLE)
        assertNotNull("Expected RE7 cue match", jackHit)
        assertTrue(jackHit!!.cue.translatedText.contains("خانواده"))
        assertNull("RDR2 line must NOT match when RE7 pack is active", engine.matchOcrText("We're running out of supplies, Dutch. Half the camp can barely walk.", ZoneGroup.SUBTITLE))
    }

    @Test
    fun `ocr v3 busy-scene stroke isolator handles noisy textured backgrounds and preserves choice lines`() {
        val busy = Bitmap.createBitmap(260, 72, Bitmap.Config.ARGB_8888)
        for (y in 0 until busy.height) {
            for (x in 0 until busy.width) {
                // Noisy high-frequency grass/wall texture
                val r = 70 + ((x * 13 + y * 7) % 65)
                val g = 80 + ((x * 5 + y * 11) % 60)
                val b = 60 + ((x * 9 + y * 3) % 55)
                busy.setPixel(x, y, android.graphics.Color.rgb(r, g, b))
            }
        }
        // Bright white subtitle strokes with thin dark drop shadow
        for (y in 26..42) {
            for (x in 24..220) {
                if ((x % 10) in 0..3) {
                    busy.setPixel(x, y, android.graphics.Color.rgb(252, 252, 252))
                    if (y + 1 < busy.height) {
                        busy.setPixel(x, y + 1, android.graphics.Color.rgb(18, 18, 18))
                    }
                }
            }
        }
        val isolated = OcrTextPipeline.buildBusySceneStrokeBitmap(busy)
        assertNotNull("Busy-scene stroke isolator should produce a clean high-contrast bitmap", isolated)
        assertTrue("Expected upscaled width > 260, got ${isolated!!.width}", isolated.width > 260)
        busy.recycle()
        isolated.recycle()

        // Choice-line newline preservation
        val choiceOcr = "1. Cure Mia\n2. Cure Zoe"
        val cleanedChoices = OcrTextPipeline.cleanAndFilterOcrText(choiceOcr, "English")
        assertNotNull(cleanedChoices)
        assertTrue("Expected multi-line choices to preserve newline: $cleanedChoices", cleanedChoices!!.contains('\n'))
    }

    @Test
    fun `sync engine v2 supports ocr confusion matching, binary timed search, multi-anchor lock and auto-learn`() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val engine = com.example.engine.SubtitleScriptEngine(scope)

        val srt = """
            1
            00:00:05,000 --> 00:00:09,000
            Come on, move forward now!
            بیا، همین الان برو جلو!

            2
            00:00:12,000 --> 00:00:16,000
            Watch the window on the left!
            مراقب پنجره سمت چپ باش!

            3
            00:00:20,000 --> 00:00:24,000
            Hold the line until backup arrives!
            تا رسیدن نیروی کمکی خط رو نگه دار!
        """.trimIndent()
        engine.loadRawScriptForTest("sync_v2_test.srt", srt)

        // OCR confusion folding ("rn" -> "m", "0" -> "o", "vv" -> "w", "1" -> "l")
        val confusedMatch = engine.matchOcrText("C0rne on, rnove forward now!", ZoneGroup.SUBTITLE)
        assertNotNull("OCR-confusion matcher should match 'C0rne on, rnove'", confusedMatch)
        assertEquals("بیا، همین الان برو جلو!", confusedMatch!!.cue.translatedText)

        val confusedMatch2 = engine.matchOcrText("vvatch the wind0w on the 1eft!", ZoneGroup.SUBTITLE)
        assertNotNull("OCR-confusion matcher should match 'vvatch the wind0w on the 1eft!'", confusedMatch2)
        assertEquals("مراقب پنجره سمت چپ باش!", confusedMatch2!!.cue.translatedText)

        // Binary O(log N) timed lookup & multi-anchor clock lock across realistic playback cadence
        assertEquals("مراقب پنجره سمت چپ باش!", engine.findTimedCueAtBinary(13_500L)?.translatedText)
        assertNull(engine.findTimedCueAtBinary(10_500L))
        val (locked1, conf1) = engine.recordTimedSyncAnchor(5_000L, wallNowMs = 105_100L)
        assertFalse(locked1)
        assertTrue(conf1 in 60..70)
        val (locked2, conf2) = engine.recordTimedSyncAnchor(12_000L, wallNowMs = 112_250L)
        assertTrue("Second coherent anchor must lock timeline", locked2)
        assertTrue("Expected timeline lock confidence > 70%, got $conf2", conf2 >= 70)
        // Cutscene skip (>4.5s jump) cleanly unlocks and re-anchors instead of clinging to stale drift
        val (lockedAfterSkip, confAfterSkip) = engine.recordTimedSyncAnchor(20_000L, wallNowMs = 100_000L)
        assertFalse("Cutscene skip should reset anchor window", lockedAfterSkip)
        assertTrue(confAfterSkip < 70)

        // Auto-learning live O(1) injection & disk persistence
        val packId = com.example.engine.GameLibraryCatalog.PACK_RE8_VILLAGE
        val re8Entry = com.example.engine.GameLibraryCatalog.findByPackId(packId)!!
        com.example.engine.GamePackStoreRepository.installBuiltInGamePack(ctx, re8Entry).getOrThrow()
        val loadedVillage = com.example.engine.GameSubtitlePackRepository.loadPackById(ctx, packId)!!
        engine.activateLoadedPack(loadedVillage)

        val injected = engine.appendAutoLearnedCue(
            sourceText = "Shoot the red crystal on the ceiling!",
            translatedText = "به کریستال قرمز روی سقف شلیک کن!",
            groupHint = ZoneGroup.GUIDE
        )
        assertNotNull(injected)
        assertEquals(1, engine.state.value.autoLearnedCount)
        val instantHit = engine.matchOcrText("Shoot the red crystal on the ceiling!", ZoneGroup.GUIDE)
        assertNotNull("Auto-learned cue must match immediately in 0ms", instantHit)
        assertEquals("به کریستال قرمز روی سقف شلیک کن!", instantHit!!.cue.translatedText)

        val persisted = com.example.engine.GamePackStoreRepository.persistAutoLearnedCue(
            baseFilesDir = ctx.filesDir,
            packId = packId,
            sourceEn = "Shoot the red crystal on the ceiling!",
            translatedFa = "به کریستال قرمز روی سقف شلیک کن!",
            group = ZoneGroup.GUIDE
        )
        assertTrue(persisted)

        // Remote catalog JSON parsing
        val catalogJson = """
            {
              "packs": [
                {
                  "packId": "rdr2_full_community",
                  "title": "Red Dead Redemption 2 Full",
                  "titleFa": "رد دد ۲ کامل",
                  "downloadUrl": "https://example.com/rdr2_fa.zip",
                  "cueCount": 42000,
                  "sizeMb": 14.2
                }
              ]
            }
        """.trimIndent()
        val parsedItems = com.example.engine.GamePackStoreRepository.parseRemoteCatalogJson(catalogJson)
        assertEquals(1, parsedItems.size)
        assertEquals("rdr2_full_community", parsedItems.first().packId)
        assertEquals(42000, parsedItems.first().cueCount)
    }

    @Test
    fun `speaker color formatter and game-aware translator prompt inject lore glossary and speaker styles`() {
        val parsed = com.example.engine.SpeakerColorFormatter.parseSpeakerLine("آرتور: سوار اسب شو داچ!")
        assertNotNull(parsed)
        assertEquals("آرتور: ", parsed!!.first)
        assertEquals("سوار اسب شو داچ!", parsed.second)
        assertEquals(0xFFFFB300L, com.example.engine.SpeakerColorFormatter.resolveSpeakerColorHex("آرتور"))

        val annotated = com.example.engine.SpeakerColorFormatter.formatAnnotatedString("لارا: جونا، مواظب باش!")
        assertTrue("Expected bold colored speaker span", annotated.spanStyles.isNotEmpty())

        val prompt = com.example.engine.TranslationPromptEngine.buildPrompt(
            sourceText = "Use Dead Eye to tag the bounty hunters in Valentine!",
            sourceLanguage = "English",
            targetLanguage = "Persian",
            gamingGlossaryEnabled = true,
            customGlossary = emptyList(),
            gameTitle = "Red Dead Redemption 2",
            zoneGroup = ZoneGroup.GUIDE
        )
        assertTrue("Expected RDR2 lore glossary in prompt", prompt.systemInstruction.contains("دد آی"))
        assertTrue("Expected Wild West tone directive in prompt", prompt.systemInstruction.contains("Wild West"))
    }

    @Test
    fun `anti-flicker guards, suspicious ocr filter, predictive pack window, rockstar tsv and auto-learn blocklist work together`() {
        // 1. Suspicious OCR token detection & broken hyphen guard
        assertTrue(OcrTextPipeline.isSuspiciousOcrToken("3r-rup"))
        assertTrue(OcrTextPipeline.isSuspiciousOcrToken("h0me"))
        assertTrue(OcrTextPipeline.isSuspiciousOcrToken("haT"))
        assertTrue(OcrTextPipeline.isSuspiciousOcrToken("xkqz"))
        assertTrue(OcrTextPipeline.isSuspiciousOcrToken("inter-"))
        assertFalse(OcrTextPipeline.isSuspiciousOcrToken("don't"))
        assertFalse(OcrTextPipeline.isSuspiciousOcrToken("well-done"))
        assertTrue(OcrTextPipeline.hasBrokenHyphenArtifact("Wait 3r-rup there"))
        assertTrue(OcrTextPipeline.suspiciousTokenRatio("Wait 3r-rup h0me") >= 0.35f)
        assertNull(OcrTextPipeline.cleanAndFilterOcrText("hello", "English"))

        // 2. Auto-learn blocklist rejects GIST_* and suspicious OCR sources
        assertTrue(com.example.engine.SubtitleScriptEngine.isDisallowedForAutoLearn("GIST_HINT", "راهنما"))
        assertTrue(com.example.engine.SubtitleScriptEngine.isDisallowedForAutoLearn("Wait h0me now", "الان صبر کن"))
        assertFalse(com.example.engine.SubtitleScriptEngine.isDisallowedForAutoLearn("Watch the left door!", "مراقب در سمت چپ باش!"))

        // 3. Rockstar 4-column bilingual corpus TSV parser + 5-line predictive sequential window
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val engine = com.example.engine.SubtitleScriptEngine(scope)
        val tsv = """
            TableName	Hash	EnglishText	PersianText
            PROLOGUE_DLG	0x01	Keep your head down behind the counter!	سرت رو پشت پیشخوان پایین نگه دار!
            PROLOGUE_DLG	0x02	Wait until the security guard walks past.	صبر کن تا نگهبان رد بشه.
            HELP_TUT	0x03	Hold R2 carefully to aim your weapon.	برای نشونه‌گیری، R2 رو با دقت نگه دار.
        """.trimIndent()
        val state = engine.loadRawScriptForTest("gtav_bilingual_corpus.tsv", tsv)
        assertEquals(3, state.totalCues)
        assertEquals(com.example.engine.SubtitleScriptFormat.CSV_TSV, state.format)

        val firstHit = engine.matchOcrText("Keep your head down behind the counter!", ZoneGroup.SUBTITLE)
        assertNotNull(firstHit)
        assertTrue(firstHit!!.isInstantPackVerified)

        // Slight OCR typo on next sequential line hits 5-line predictive window instantly
        assertTrue(engine.peekInstantPackMatch("Wait until the securty guard wa1ks past.", ZoneGroup.SUBTITLE))
        val predictedHit = engine.matchOcrText("Wait until the securty guard wa1ks past.", ZoneGroup.SUBTITLE)
        assertNotNull(predictedHit)
        assertTrue(predictedHit!!.isInstantPackVerified)
        assertEquals("صبر کن تا نگهبان رد بشه.", predictedHit.cue.translatedText)

        // Auto-learn injection must block GIST_* and broken OCR tokens
        assertNull(engine.appendAutoLearnedCue("GIST_AUTO", "تست", ZoneGroup.SUBTITLE))
        assertNull(engine.appendAutoLearnedCue("Broken 3r-rup line", "خط خراب", ZoneGroup.SUBTITLE))

        // 4. TextStabilityCoordinator fade-out shrink guard & trigram jitter suppression
        val coordinator = TextStabilityCoordinator()
        val zone = ZoneConfig.defaults().first { it.group == ZoneGroup.SUBTITLE }
        assertNull(coordinator.evaluateZoneObservation(zone, "Meet me behind the warehouse tonight.", 1500L, false, nowMs = 1000L))
        assertNotNull(coordinator.evaluateZoneObservation(zone, "Meet me behind the warehouse tonight.", 1500L, false, nowMs = 1090L))

        // Fade-out shrink from end must be suppressed
        assertNull(coordinator.evaluateZoneObservation(zone, "Meet me behind", 1500L, false, nowMs = 1200L))
        assertNull(coordinator.evaluateZoneObservation(zone, "Meet me behind", 1500L, false, nowMs = 1350L))

        // Near-duplicate trigram jitter must be suppressed
        assertNull(coordinator.evaluateZoneObservation(zone, "Meet me behind the wareh0use tonite.", 1500L, false, nowMs = 1500L))
        assertNull(coordinator.evaluateZoneObservation(zone, "Meet me behind the wareh0use tonite.", 1500L, false, nowMs = 1650L))
    }
}


