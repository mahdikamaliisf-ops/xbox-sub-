package com.aistudio.xboxsub.tv

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TvHttpServerAndWatchdogTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        TvReceiverManager.resetStateForTest()
        TvReceiverManager.initStore(context)
    }

    @Test
    fun `http router handles ping, root, trailing slash and version endpoints with valid json`() {
        val ping = TvHttpServer.routeRequest("GET", "/ping", "")
        assertEquals(200, ping.statusCode)
        val pingJson = JSONObject(ping.bodyJson)
        assertTrue(pingJson.getBoolean("ok"))
        assertEquals("XboxSub-TV", pingJson.getString("app"))
        assertEquals(8, pingJson.getInt("versionCode"))
        assertEquals("2.6.0", pingJson.getString("versionName"))

        val rootPing = TvHttpServer.routeRequest("GET", "/", "")
        assertEquals(200, rootPing.statusCode)
        assertEquals("XboxSub-TV", JSONObject(rootPing.bodyJson).getString("app"))

        val slashPing = TvHttpServer.routeRequest("GET", "/ping/", "")
        assertEquals(200, slashPing.statusCode)

        val ver = TvHttpServer.routeRequest("GET", "/version", "")
        assertEquals(200, ver.statusCode)
        val verJson = JSONObject(ver.bodyJson)
        assertEquals("com.aistudio.xboxsub.tv", verJson.getString("packageName"))
        assertEquals(8, verJson.getInt("versionCode"))
    }

    @Test
    fun `http router supports health, status, api prefix, HEAD probes and GET heartbeat without 404`() {
        assertEquals(200, TvHttpServer.routeRequest("GET", "/health", "").statusCode)
        assertEquals(200, TvHttpServer.routeRequest("GET", "/status", "").statusCode)
        assertEquals(200, TvHttpServer.routeRequest("GET", "/api/ping", "").statusCode)
        assertEquals(200, TvHttpServer.routeRequest("HEAD", "/ping", "").statusCode)
        assertEquals(200, TvHttpServer.routeRequest("GET", "/heartbeat", "").statusCode)
        assertEquals(200, TvHttpServer.routeRequest("POST", "/api/heartbeat", "{}").statusCode)
    }

    @Test
    fun `http parser parses raw http post request correctly`() {
        val body = """{"group":"SUBTITLE","text":"سلام دنیا","sequence":10}"""
        val raw = "POST /overlay HTTP/1.1\r\nHost: 192.168.1.50:18088\r\nContent-Length: ${body.toByteArray().size}\r\n\r\n$body"
        val parsed = TvHttpServer.readHttpRequest(ByteArrayInputStream(raw.toByteArray()))
        assertNotNull(parsed)
        assertEquals("POST", parsed!!.first)
        assertEquals("/overlay", parsed.second)
        assertEquals(body, parsed.third)

        val response = TvHttpServer.routeRequest(parsed.first, parsed.second, parsed.third)
        assertEquals(200, response.statusCode)
        assertEquals("سلام دنیا", TvReceiverManager.activeSubtitles.value[TvGroupType.SUBTITLE]?.text)
    }

    @Test
    fun `remote settings updates themePreset and group styling`() {
        val res = TvHttpServer.routeRequest(
            "POST",
            "/settings",
            """{"themePreset":"CYBER_EDGE","group":"SUBTITLE","fontSizeSp":36}"""
        )
        assertEquals(200, res.statusCode)
        assertEquals(TvThemePreset.CYBER_EDGE, TvReceiverManager.themePreset.value)
        assertEquals(36f, TvReceiverManager.groupConfigs.value[TvGroupType.SUBTITLE]!!.fontSizeSp, 0.01f)
    }

    @Test
    fun `auto fit font size shrinks long text smoothly without dropping below minimum`() {
        val longText = "این یک جمله بسیار طولانی است که برای آزمایش کوچک شدن خودکار اندازه فونت درون کادر زیرنویس تلویزیون ارسال می‌شود تا مطمئن شویم متن از کادر بیرون نمی‌زند."
        val fitted = TvOverlayService.computeAutoFitFontSizeSp(
            text = longText,
            maxFontSizeSp = 48f,
            minFontSizeSp = 10f,
            innerWidthPx = 420,
            innerMaxHeightPx = 90,
            scaledDensity = 2.0f
        )
        assertTrue(fitted < 48f)
        assertTrue(fitted >= 10f)
    }

    @Test
    fun `stale sequence numbers are rejected per group independently`() {
        val r1 = TvReceiverManager.handleIncomingOverlay(TvGroupType.SUBTITLE, "اولین جمله", sequence = 5, ttlMs = 3000)
        assertTrue(r1.getBoolean("ok"))

        // Older sequence on SUBTITLE must be ignored
        val rStale = TvReceiverManager.handleIncomingOverlay(TvGroupType.SUBTITLE, "جمله قدیمی", sequence = 3, ttlMs = 3000)
        assertFalse(rStale.getBoolean("ok"))
        assertTrue(rStale.getBoolean("ignored"))
        assertEquals("اولین جمله", TvReceiverManager.activeSubtitles.value[TvGroupType.SUBTITLE]?.text)

        // Sequence 2 on GUIDE is completely independent and accepted
        val rGuide = TvReceiverManager.handleIncomingOverlay(TvGroupType.GUIDE, "راهنمای دکمه", sequence = 2, ttlMs = 3000)
        assertTrue(rGuide.getBoolean("ok"))
        assertEquals("راهنمای دکمه", TvReceiverManager.activeSubtitles.value[TvGroupType.GUIDE]?.text)
    }

    @Test
    fun `watchdog clears stale subtitles after 25 seconds of no heartbeat`() {
        val t0 = 1_000_000L
        TvReceiverManager.handleIncomingOverlay(
            group = TvGroupType.SUBTITLE,
            text = "متن فعال",
            sequence = 1,
            ttlMs = 30_000,
            nowMs = t0
        )
        assertNotNull(TvReceiverManager.activeSubtitles.value[TvGroupType.SUBTITLE])

        // At +20s, should NOT clear
        assertFalse(TvReceiverManager.checkWatchdogNow(t0 + 20_000L))
        assertNotNull(TvReceiverManager.activeSubtitles.value[TvGroupType.SUBTITLE])

        // At +26s, MUST clear and enter STALE_CLEARED
        assertTrue(TvReceiverManager.checkWatchdogNow(t0 + 26_000L))
        assertNull(TvReceiverManager.activeSubtitles.value[TvGroupType.SUBTITLE])
        assertEquals(TvConnectionState.STALE_CLEARED, TvReceiverManager.connectionState.value)
    }

    @Test
    fun `group settings persistence and isolation`() {
        val store = TvPreferencesStore(context)
        TvReceiverManager.updateGroupConfig(TvGroupType.OBJECTIVE) {
            it.copy(fontSizeSp = 44f, textColorHex = 0xFF00E5FF, hasBorder = false)
        }
        val reloaded = store.loadAllGroupConfigs()
        assertEquals(44f, reloaded[TvGroupType.OBJECTIVE]!!.fontSizeSp, 0.01f)
        assertEquals(0xFF00E5FF, reloaded[TvGroupType.OBJECTIVE]!!.textColorHex)
        assertFalse(reloaded[TvGroupType.OBJECTIVE]!!.hasBorder)

        // Ensure SUBTITLE was not touched
        assertEquals(30f, reloaded[TvGroupType.SUBTITLE]!!.fontSizeSp, 0.01f)
    }

    @Test
    fun `malformed json and unknown endpoint return clean errors`() {
        val badJson = TvHttpServer.routeRequest("POST", "/overlay", "{not valid json")
        assertEquals(400, badJson.statusCode)
        assertFalse(JSONObject(badJson.bodyJson).getBoolean("ok"))

        val notFound = TvHttpServer.routeRequest("GET", "/unknown_route", "")
        assertEquals(404, notFound.statusCode)
    }

    @Test
    fun `auto overlay defaults to true and dual text background colors persist independently`() {
        val store = TvPreferencesStore(context)
        assertTrue(store.isAutoOverlayEnabled())
        store.setAutoOverlayEnabled(false)
        assertFalse(store.isAutoOverlayEnabled())
        store.setAutoOverlayEnabled(true)
        assertTrue(store.isAutoOverlayEnabled())

        val res = TvHttpServer.routeRequest(
            "POST",
            "/settings",
            """{"group":"SUBTITLE","textColorHex":4278255462,"bgColorHex":4280299842,"bgOpacity":0.62}"""
        )
        assertEquals(200, res.statusCode)
        val sub = TvReceiverManager.groupConfigs.value[TvGroupType.SUBTITLE]!!
        assertEquals(0xFF00FF66, sub.textColorHex)
        assertEquals(0xFF203142, sub.bgColorHex)
        assertEquals(0.62f, sub.bgOpacity, 0.01f)
    }

    @Test
    fun `sticky ttlMs zero never expires prematurely and skips unchanged overlay churn`() {
        val t0 = 2_000_000L
        val r1 = TvReceiverManager.handleIncomingOverlay(
            group = TvGroupType.SUBTITLE,
            text = "متن ثابت روی صفحه",
            sequence = 10,
            ttlMs = 0L,
            nowMs = t0
        )
        assertTrue(r1.getBoolean("ok"))
        assertFalse(r1.optBoolean("unchanged", false))
        assertEquals(1, TvReceiverManager.receivedCount.value)
        assertEquals(Long.MAX_VALUE, TvReceiverManager.activeSubtitles.value[TvGroupType.SUBTITLE]?.expiresAtMs)

        // Identical live text re-sent without isTest=true -> unchanged, no counter increment
        val rDup = TvReceiverManager.handleIncomingOverlay(
            group = TvGroupType.SUBTITLE,
            text = "متن ثابت روی صفحه",
            sequence = 11,
            ttlMs = 0L,
            isTest = false,
            nowMs = t0 + 500L
        )
        assertTrue(rDup.getBoolean("ok"))
        assertTrue(rDup.getBoolean("unchanged"))
        assertEquals(1, TvReceiverManager.receivedCount.value)
    }

    @Test
    fun `border width and fine shadow radius persist and survive partial remote settings`() {
        val store = TvPreferencesStore(context)
        TvReceiverManager.updateGroupConfig(TvGroupType.SUBTITLE) {
            it.copy(borderWidthDp = 3.5f, shadowRadiusDp = 1.5f, borderColorHex = 0xFFFF1744, hasBorder = false)
        }

        // Partial remote /settings only changes fontSizeSp -> must preserve border/shadow/hasBorder
        val res = TvHttpServer.routeRequest(
            "POST",
            "/settings",
            """{"group":"SUBTITLE","fontSizeSp":38}"""
        )
        assertEquals(200, res.statusCode)

        val reloaded = store.loadAllGroupConfigs()[TvGroupType.SUBTITLE]!!
        assertEquals(38f, reloaded.fontSizeSp, 0.01f)
        assertEquals(3.5f, reloaded.borderWidthDp, 0.01f)
        assertEquals(1.5f, reloaded.shadowRadiusDp, 0.01f)
        assertEquals(0xFFFF1744, reloaded.borderColorHex)
        assertFalse(reloaded.hasBorder)
    }

    @Test
    fun `subtitle render cache prevents unnecessary re-renders until underlying text changes`() {
        val cache = TvSubtitleRenderCache()
        val cfg = TvGroupStyleConfig.defaultFor(TvGroupType.SUBTITLE)

        val sub1 = TvGroupSubtitleState(
            group = TvGroupType.SUBTITLE,
            text = "Defend the perimeter!",
            sequence = 1L,
            timestampMs = 1000L,
            expiresAtMs = 5000L
        )
        // 1. First appearance -> Render (textChanged=true, styleChanged=true)
        val d1 = cache.evaluateGroup(TvGroupType.SUBTITLE, sub1, cfg, 1920, 1080, 2f, 2f, actualViewVisible = false)
        assertTrue(d1 is TvOverlayRenderDecision.Render)
        val r1 = d1 as TvOverlayRenderDecision.Render
        assertTrue(r1.textChanged)
        assertTrue(r1.styleChanged)
        cache.recordFittedFontSize(TvGroupType.SUBTITLE, r1.contentHash, r1.geometrySignature, 28.5f)

        // 2. Identical text or extra whitespace jitter -> SkipUnchanged (0 View mutations)
        val subJitter = sub1.copy(text = "  Defend   the\u200B  perimeter! ", sequence = 2L, expiresAtMs = 9000L)
        val d2 = cache.evaluateGroup(TvGroupType.SUBTITLE, subJitter, cfg, 1920, 1080, 2f, 2f, actualViewVisible = true)
        assertTrue(d2 === TvOverlayRenderDecision.SkipUnchanged)
        assertEquals(1L, cache.getStats().cacheHits)
        assertEquals(1L, cache.getStats().rendersTriggered)

        // 3. Color-only tweak with same text -> Render(textChanged=false, styleChanged=true), reuses cachedFittedFontSizeSp
        val recolored = cfg.copy(textColorHex = 0xFF00E5FF)
        val d3 = cache.evaluateGroup(TvGroupType.SUBTITLE, subJitter, recolored, 1920, 1080, 2f, 2f, actualViewVisible = true)
        assertTrue(d3 is TvOverlayRenderDecision.Render)
        val r3 = d3 as TvOverlayRenderDecision.Render
        assertFalse(r3.textChanged)
        assertTrue(r3.styleChanged)
        assertEquals(28.5f, r3.cachedFittedFontSizeSp!!, 0.01f)

        // 4. Actual text content change -> Render(textChanged=true, styleChanged=false)
        val sub2 = sub1.copy(text = "Retreat to the dropship!", sequence = 3L)
        val d4 = cache.evaluateGroup(TvGroupType.SUBTITLE, sub2, recolored, 1920, 1080, 2f, 2f, actualViewVisible = true)
        assertTrue(d4 is TvOverlayRenderDecision.Render)
        val r4 = d4 as TvOverlayRenderDecision.Render
        assertTrue(r4.textChanged)
        assertFalse(r4.styleChanged)

        // 5. Clear -> Hide once, subsequent null stays SkipUnchanged
        val dHide = cache.evaluateGroup(TvGroupType.SUBTITLE, null, recolored, 1920, 1080, 2f, 2f, actualViewVisible = true)
        assertTrue(dHide === TvOverlayRenderDecision.Hide)
        val dStillHidden = cache.evaluateGroup(TvGroupType.SUBTITLE, null, recolored, 1920, 1080, 2f, 2f, actualViewVisible = false)
        assertTrue(dStillHidden === TvOverlayRenderDecision.SkipUnchanged)
    }

    @Test
    fun `receiver manager renews timed ttl without replacing activeSubtitles state on unchanged text`() {
        val t0 = 5_000_000L
        TvReceiverManager.handleIncomingOverlay(
            group = TvGroupType.SUBTITLE,
            text = "Hold the line!",
            sequence = 1L,
            ttlMs = 3000L,
            nowMs = t0
        )
        val firstRef = TvReceiverManager.activeSubtitles.value

        // Keepalive with whitespace variation and extended TTL must NOT emit a new map instance
        val dup = TvReceiverManager.handleIncomingOverlay(
            group = TvGroupType.SUBTITLE,
            text = "  Hold   the line! ",
            sequence = 2L,
            ttlMs = 3000L,
            isTest = false,
            nowMs = t0 + 1000L
        )
        assertTrue(dup.getBoolean("unchanged"))
        assertTrue(dup.getBoolean("cached"))
        assertTrue(TvReceiverManager.activeSubtitles.value === firstRef)
        assertEquals(t0 + 4000L, TvReceiverManager.getEffectiveExpiryMs(TvGroupType.SUBTITLE))
    }

    @Test
    fun `locally saved tv display settings remain permanent across subtitle changes and theme syncs`() {
        val store = TvPreferencesStore(context)

        // 1. User customizes and saves subtitle display settings on the TV
        TvReceiverManager.updateGroupConfig(TvGroupType.SUBTITLE) {
            it.copy(
                fontSizeSp = 42f,
                textColorHex = 0xFF00E5FF,
                bgColorHex = 0xFF1E1B4B,
                bgOpacity = 0.45f,
                hasBorder = false,
                shadowRadiusDp = 1.2f
            )
        }
        assertTrue(store.hasLocalStyleCustomization())

        // 2. Multiple subtitle text changes arrive via POST /overlay
        val s1 = TvHttpServer.routeRequest("POST", "/overlay", """{"group":"SUBTITLE","text":"خط اول زیرنویس","sequence":101,"ttlMs":0}""")
        val s2 = TvHttpServer.routeRequest("POST", "/overlay", """{"group":"SUBTITLE","text":"خط دوم زیرنویس جدید","sequence":102,"ttlMs":0}""")
        assertEquals(200, s1.statusCode)
        assertEquals(200, s2.statusCode)

        // 3. Phone sends theme-only or preserveTvLocalStyles remote /settings upon connect/theme change
        val themeOnly = TvHttpServer.routeRequest(
            "POST",
            "/settings",
            """{"protocolVersion":1,"themePreset":"CRIMSON_MYTH","preserveTvLocalStyles":true,"groups":{"SUBTITLE":{"fontSizeSp":18,"hasBorder":true}}}"""
        )
        assertEquals(200, themeOnly.statusCode)
        assertEquals(TvThemePreset.CRIMSON_MYTH, TvReceiverManager.themePreset.value)

        // 4. Saved TV styles must NOT have been reset
        val activeCfg = TvReceiverManager.groupConfigs.value[TvGroupType.SUBTITLE]!!
        assertEquals(42f, activeCfg.fontSizeSp, 0.01f)
        assertEquals(0xFF00E5FF, activeCfg.textColorHex)
        assertEquals(0xFF1E1B4B, activeCfg.bgColorHex)
        assertEquals(0.45f, activeCfg.bgOpacity, 0.01f)
        assertFalse(activeCfg.hasBorder)
        assertEquals(1.2f, activeCfg.shadowRadiusDp, 0.01f)

        // 5. Simulate background service restart reloading from disk
        val reloaded = store.loadAllGroupConfigs()[TvGroupType.SUBTITLE]!!
        assertEquals(42f, reloaded.fontSizeSp, 0.01f)
        assertEquals(0xFF00E5FF, reloaded.textColorHex)
        assertFalse(reloaded.hasBorder)
    }

    @Test
    fun `overlay permission launcher and startOverlay never crash on Android TVs lacking settings activity`() {
        // In Robolectric (mirroring Android TVs without ACTION_MANAGE_OVERLAY_PERMISSION),
        // openOverlayPermissionSettings must NEVER throw ActivityNotFoundException.
        val launchRes = TvOverlayService.openOverlayPermissionSettings(context)
        assertTrue(launchRes.messageFa.isNotBlank())
        assertFalse(TvReceiverManager.overlayStatusMessage.value.isNullOrBlank())

        // Without SYSTEM_ALERT_WINDOW permission, startOverlay must gracefully refuse without crashing
        val started = TvOverlayService.startOverlay(context)
        assertFalse(started)
        assertFalse(TvReceiverManager.isOverlayServiceRunning.value)
        assertFalse(TvReceiverManager.overlayStatusMessage.value.isNullOrBlank())
    }

    @Test
    fun `tv group heightPercent, GTA V preset, GET settings, and profile layout override work cleanly`() {
        val store = TvPreferencesStore(context)

        // Apply GTA V layout preset (Michael's vertical smartphone box on OBJECTIVE + map help on GUIDE + bottom SUBTITLE)
        TvReceiverManager.applyLayoutPreset(TvLayoutPreset.GTA_V)
        val phoneBox = TvReceiverManager.groupConfigs.value[TvGroupType.OBJECTIVE]!!
        assertTrue("Expected narrow vertical phone box width <= 0.30f", phoneBox.widthPercent <= 0.30f)
        assertTrue("Expected tall vertical phone box height >= 0.40f", phoneBox.heightPercent >= 0.40f)
        assertTrue("Expected phone box positioned bottom-right", phoneBox.xPercent >= 0.65f)

        // GET /settings snapshot must expose heightPercent & widthPercent for synced profile saving
        val getSettingsRes = TvHttpServer.routeRequest("GET", "/settings", "")
        assertEquals(200, getSettingsRes.statusCode)
        val groupsArr = JSONObject(getSettingsRes.bodyJson).getJSONArray("groups")
        var objJson: JSONObject? = null
        for (i in 0 until groupsArr.length()) {
            val item = groupsArr.getJSONObject(i)
            if (item.optString("group").equals("OBJECTIVE", ignoreCase = true)) {
                objJson = item
                break
            }
        }
        assertNotNull(objJson)
        assertEquals(phoneBox.widthPercent.toDouble(), objJson!!.getDouble("widthPercent"), 0.01)
        assertEquals(phoneBox.heightPercent.toDouble(), objJson.getDouble("heightPercent"), 0.01)

        // Remote applyProfileLayout=true overrides box geometry even when local style customization is active
        val profilePush = TvHttpServer.routeRequest(
            "POST",
            "/settings",
            """{"applyProfileLayout":true,"groups":[{"group":"GUIDE","enabled":true,"xPercent":0.04,"yPercent":0.06,"widthPercent":0.34,"heightPercent":0.22}]}"""
        )
        assertEquals(200, profilePush.statusCode)
        val guideAfter = store.loadAllGroupConfigs()[TvGroupType.GUIDE]!!
        assertEquals(0.34f, guideAfter.widthPercent, 0.01f)
        assertEquals(0.22f, guideAfter.heightPercent, 0.01f)
    }

    @Test
    fun `tv overlay stop endpoint triggers stop callback and launch re-enables overlay`() {
        var stopCallbackCalled = false
        var forceStartCallbackCalled = false
        TvReceiverManager.onOverlayStopRequested = { stopCallbackCalled = true }
        TvReceiverManager.onForceOverlayStartRequested = { forceStartCallbackCalled = true }

        val stopRes = TvHttpServer.routeRequest("POST", "/overlay/stop", "{}")
        assertEquals(200, stopRes.statusCode)
        assertTrue(stopCallbackCalled)

        val startRes = TvHttpServer.routeRequest("POST", "/launch", """{"forceStartOverlay":true}""")
        assertEquals(200, startRes.statusCode)
        assertTrue(forceStartCallbackCalled)
    }

    @Test
    fun `tv game profiles save, mess up settings, and restore exact coordinates and style in one tap`() {
        val store = TvPreferencesStore(context)

        // 1. Configure preferred GTA V layout + style + theme
        TvReceiverManager.setThemePreset(TvThemePreset.GTA_VI)
        TvReceiverManager.updateGroupConfig(TvGroupType.SUBTITLE) {
            it.copy(
                xPercent = 0.08f,
                yPercent = 0.79f,
                widthPercent = 0.84f,
                heightPercent = 0.16f,
                fontSizeSp = 34f,
                textColorHex = 0xFFFFD600L,
                bgOpacity = 0.55f,
                hasBorder = false
            )
        }
        val saved = TvReceiverManager.saveCurrentAsProfile("GTA V تست من", "تنظیم نهایی")
        assertNotNull(saved)
        assertEquals(saved!!.id, TvReceiverManager.activeProfileId.value)

        // 2. Mess up settings completely
        TvReceiverManager.setThemePreset(TvThemePreset.STEALTH_OLED)
        TvReceiverManager.updateGroupConfig(TvGroupType.SUBTITLE) {
            it.copy(
                xPercent = 0.45f,
                yPercent = 0.10f,
                widthPercent = 0.25f,
                heightPercent = 0.30f,
                fontSizeSp = 16f,
                textColorHex = 0xFFEF4444L,
                hasBorder = true
            )
        }
        assertEquals(16f, TvReceiverManager.groupConfigs.value[TvGroupType.SUBTITLE]!!.fontSizeSp, 0.01f)

        // 3. One-tap restore brings everything back identically
        val restored = TvReceiverManager.restoreActiveProfile()
        assertNotNull(restored)
        assertEquals(TvThemePreset.GTA_VI, TvReceiverManager.themePreset.value)
        val sub = TvReceiverManager.groupConfigs.value[TvGroupType.SUBTITLE]!!
        assertEquals(0.08f, sub.xPercent, 0.001f)
        assertEquals(0.79f, sub.yPercent, 0.001f)
        assertEquals(0.84f, sub.widthPercent, 0.001f)
        assertEquals(0.16f, sub.heightPercent, 0.001f)
        assertEquals(34f, sub.fontSizeSp, 0.01f)
        assertEquals(0.55f, sub.bgOpacity, 0.01f)
        assertFalse(sub.hasBorder)

        // 4. Reload from preferences confirms durability
        assertTrue(store.loadGameProfiles().any { it.id == saved.id && it.name == "GTA V تست من" })
    }

    @Test
    fun `tv game profiles HTTP endpoints support list, save, apply, delete and protect built-in profiles`() {
        val listRes = TvHttpServer.routeRequest("GET", "/profiles", "")
        assertEquals(200, listRes.statusCode)
        val listJson = JSONObject(listRes.bodyJson)
        assertTrue(listJson.getBoolean("ok"))
        assertTrue(listJson.getJSONArray("profiles").length() >= 6)

        val saveRes = TvHttpServer.routeRequest(
            "POST",
            "/profiles/save",
            """{"name":"Cyberpunk 2077","note":"HTTP saved"}"""
        )
        assertEquals(200, saveRes.statusCode)
        val createdId = JSONObject(saveRes.bodyJson).getJSONObject("profile").getString("id")

        // Apply built-in GTA V profile then switch back to Cyberpunk 2077
        val applyBuiltIn = TvHttpServer.routeRequest("POST", "/profiles/apply", """{"id":"builtin_gtav"}""")
        assertEquals(200, applyBuiltIn.statusCode)
        assertEquals("builtin_gtav", TvReceiverManager.activeProfileId.value)

        val pingJson = JSONObject(TvHttpServer.routeRequest("GET", "/ping", "").bodyJson)
        assertEquals("builtin_gtav", pingJson.getString("activeProfileId"))
        assertEquals("GTA V", pingJson.getString("activeProfileName"))

        // Built-in profile cannot be deleted
        val delBuiltIn = TvHttpServer.routeRequest("POST", "/profiles/delete", """{"id":"builtin_gtav"}""")
        assertEquals(400, delBuiltIn.statusCode)

        // Custom profile can be renamed and deleted
        assertTrue(TvReceiverManager.renameProfile(createdId, "Cyberpunk DLC"))
        assertTrue(TvReceiverManager.gameProfiles.value.any { it.id == createdId && it.name == "Cyberpunk DLC" })

        val delCustom = TvHttpServer.routeRequest("POST", "/profiles/delete", """{"id":"$createdId"}""")
        assertEquals(200, delCustom.statusCode)
        assertFalse(TvReceiverManager.gameProfiles.value.any { it.id == createdId })
    }

    @Test
    fun `tv speaker formatter uses zero-alloc fast path for plain text and highlights speakers`() {
        val plain = "سلام خوبی رفیق بریم سراغ ماموریت بعدی"
        val formattedPlain = TvSpeakerFormatter.format(plain, 0xFFFFFFFF.toInt())
        assertTrue(formattedPlain === plain)

        val dialogue = "آرتور: وقت نداریم، همین الان خارج می‌شویم!"
        val formattedDialogue = TvSpeakerFormatter.format(dialogue, 0xFFFFFFFF.toInt())
        assertTrue(formattedDialogue is android.text.Spanned)
        assertTrue(formattedDialogue.toString().contains("آرتور:"))
    }

    @Test
    fun `auto fit layout shrinks text cleanly inside micro boxes including 2x3 px without clipping`() {
        // Extreme 2x3 px box with a full sentence
        val microRes = TvAutoFitLayout.fitText(
            text = "این یک دیالوگ کامل است که باید بدون بریدگی جا شود",
            maxFontSizeSp = 32f,
            minFontSizeSp = 1f,
            boxWidthPx = 2,
            boxHeightPx = 3,
            requestedPadPx = 16,
            scaledDensity = 2.0f
        )
        assertTrue(microRes.fitsStrictly)
        assertEquals(0, microRes.horizontalPadPx)
        assertEquals(0, microRes.verticalPadPx)
        assertFalse(microRes.allowsShadow)
        assertTrue(microRes.fittedPx <= 1.0f)

        // Compact 40x20 px box
        val tinyRes = TvAutoFitLayout.fitText(
            text = "سلام دوست من",
            maxFontSizeSp = 30f,
            minFontSizeSp = 1f,
            boxWidthPx = 40,
            boxHeightPx = 20,
            requestedPadPx = 14,
            scaledDensity = 2.0f
        )
        assertTrue(tinyRes.fitsStrictly)
        assertTrue(tinyRes.fittedPx < 30f * 2.0f)
        assertTrue(tinyRes.horizontalPadPx <= 5)

        // Bold speaker Spannable inside a compact 120x36 px box
        val dialogue = TvSpeakerFormatter.format(
            "آرتور: وقت نداریم، الان حرکت می‌کنیم!",
            0xFFFFFFFF.toInt()
        )
        val spannedRes = TvAutoFitLayout.fitText(
            text = dialogue,
            maxFontSizeSp = 34f,
            minFontSizeSp = 1f,
            boxWidthPx = 120,
            boxHeightPx = 36,
            requestedPadPx = 12,
            scaledDensity = 2.0f
        )
        assertTrue(spannedRes.fitsStrictly)
        assertTrue(spannedRes.fittedSp < 34f)
    }

    @Test
    fun `watchdog delay sleeps 10s when idle or sticky and wakes precisely for expiring subtitles`() {
        val now = 1_000_000L

        // Idle & standby -> 10s
        assertEquals(
            10_000L,
            TvReceiverManager.computeWatchdogDelayMs(
                nowMs = now,
                activeSubtitles = emptyMap(),
                connectionState = TvConnectionState.STANDBY,
                lastHeartbeatMs = 0L
            )
        )

        // Sticky subtitle with fresh heartbeat -> 10s
        val sticky = mapOf(
            TvGroupType.SUBTITLE to TvGroupSubtitleState(
                group = TvGroupType.SUBTITLE,
                text = "ثابت",
                sequence = 1L,
                timestampMs = now,
                expiresAtMs = Long.MAX_VALUE
            )
        )
        assertEquals(
            10_000L,
            TvReceiverManager.computeWatchdogDelayMs(
                nowMs = now,
                activeSubtitles = sticky,
                connectionState = TvConnectionState.CONNECTED,
                lastHeartbeatMs = now
            )
        )

        // Timed subtitle expiring in 1800ms -> wakes at 1800ms
        val expiring = mapOf(
            TvGroupType.SUBTITLE to TvGroupSubtitleState(
                group = TvGroupType.SUBTITLE,
                text = "زمان‌دار",
                sequence = 2L,
                timestampMs = now,
                expiresAtMs = now + 1_800L
            )
        )
        assertEquals(
            1_800L,
            TvReceiverManager.computeWatchdogDelayMs(
                nowMs = now,
                activeSubtitles = expiring,
                connectionState = TvConnectionState.CONNECTED,
                lastHeartbeatMs = now
            )
        )

        // Already expired subtitle -> clamped to 250ms minimum
        val expired = mapOf(
            TvGroupType.SUBTITLE to TvGroupSubtitleState(
                group = TvGroupType.SUBTITLE,
                text = "منقضی",
                sequence = 3L,
                timestampMs = now - 5_000L,
                expiresAtMs = now - 100L
            )
        )
        assertEquals(
            250L,
            TvReceiverManager.computeWatchdogDelayMs(
                nowMs = now,
                activeSubtitles = expired,
                connectionState = TvConnectionState.CONNECTED,
                lastHeartbeatMs = now
            )
        )
    }

    @Test
    fun `speaker formatter ignores clock times and urls while rtl detection handles mixed persian english lines`() {
        val timeLine = "12:30 حرکت به سمت پایگاه"
        val formattedTime = TvSpeakerFormatter.format(timeLine, 0xFFFFFFFF.toInt())
        assertFalse("Clock time must not be highlighted as a speaker", formattedTime is android.text.Spanned)

        val persianTime = "۱۲:۴۵ آماده حمله باشید"
        val formattedPersianTime = TvSpeakerFormatter.format(persianTime, 0xFFFFFFFF.toInt())
        assertFalse("Persian clock time must not be highlighted as a speaker", formattedPersianTime is android.text.Spanned)

        assertTrue(TvAutoFitLayout.containsRtlScript("X را بزنید"))
        assertTrue(TvAutoFitLayout.containsRtlScript("مایکل: بیا اینجا!"))
        assertFalse(TvAutoFitLayout.containsRtlScript("Press R2 to shoot"))

        val res = TvHttpServer.routeRequest(
            "POST",
            "/overlay",
            """{"group":"SUBTITLE","text":"تست غیر چسبان","sequence":10,"ttlMs":null}"""
        )
        assertEquals(200, res.statusCode)
        val expiry = TvReceiverManager.getEffectiveExpiryMs(TvGroupType.SUBTITLE)!!
        assertTrue("Explicit JSON ttlMs:null must use default finite TTL instead of sticky Long.MAX_VALUE", expiry < Long.MAX_VALUE)
    }
}

