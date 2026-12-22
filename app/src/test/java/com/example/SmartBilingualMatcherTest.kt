package com.example

import com.example.engine.BilingualMatchRule
import com.example.engine.SubtitleScriptCue
import com.example.engine.SubtitleScriptEngine
import com.example.model.ZoneGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SmartBilingualMatcherTest {

    private lateinit var engine: SubtitleScriptEngine

    @Before
    fun setup() {
        engine = SubtitleScriptEngine()
    }

    @Test
    fun `all 10 intelligent bilingual rules are defined with unique numbers`() {
        val rules = BilingualMatchRule.entries
        assertEquals(10, rules.size)
        assertEquals((1..10).toList(), rules.map { it.number })
        assertTrue(rules.all { it.titleFa.isNotBlank() && it.shortSummaryFa.isNotBlank() })
    }

    @Test
    fun `rule 1 hot LRU cache hits immediately on repeated OCR frame`() {
        engine.loadRawScriptForTest(
            "demo.tsv",
            "Watch your flank near the bridge\tمراقب پهلوی خودت نزدیک پل باش\n" +
                "Move to the safehouse now\tالان به مخفیگاه برو"
        )
        val first = engine.matchOcrText("Watch your flank near the bridge", ZoneGroup.SUBTITLE)
        assertNotNull(first)
        assertEquals(BilingualMatchRule.EXACT_NORMALIZED, first!!.matchedRule)

        val second = engine.matchOcrText("Watch your flank near the bridge", ZoneGroup.SUBTITLE)
        assertNotNull(second)
        assertEquals(BilingualMatchRule.HOT_LRU_CACHE, second!!.matchedRule)
        assertTrue(second.isInstantPackVerified)
    }

    @Test
    fun `rule 2 sequential lookahead resolves upcoming line from just 2-3 simple words`() {
        engine.loadRawScriptForTest(
            "story.tsv",
            "We need to reach the harbor before sunrise\tباید قبل از طلوع به بندر برسیم\n" +
                "Keep your weapons holstered near the guards\tنزدیک نگهبان‌ها سلاح را غلاف کنید\n" +
                "Stay silent inside the warehouse\tداخل انبار ساکت بمانید"
        )
        // Anchor on line 1
        val m1 = engine.matchOcrText("We need to reach the harbor before sunrise", ZoneGroup.SUBTITLE)
        assertNotNull(m1)
        assertEquals(0, m1!!.cue.index)

        // Line 2 recognized from only 3 simple starting words (no full sentence needed!)
        val m2 = engine.matchOcrText("Keep your weapons", ZoneGroup.SUBTITLE)
        assertNotNull(m2)
        assertEquals(1, m2!!.cue.index)
        assertEquals("نزدیک نگهبان‌ها سلاح را غلاف کنید", m2.cue.translatedText)
        assertEquals(BilingualMatchRule.SEQUENTIAL_LOOKAHEAD, m2.matchedRule)
        assertTrue(m2.isInstantPackVerified)
    }

    @Test
    fun `rule 3 head anchor prefix matches line when OCR captures only opening words`() {
        val filler = (1..20).joinToString("\n") { i ->
            "Filler mission line number $i in camp\tخط تمرینی شماره $i"
        }
        val target = "Emergency evacuation protocol initiated near reactor deck\tپروتکل تخلیه اضطراری نزدیک عرشه راکتور فعال شد"
        engine.loadRawScriptForTest("ship.tsv", "$filler\n$target")

        // First query jumps straight to the target far beyond the anchor using just opening words
        val hit = engine.matchOcrText("Emergency evacuation protocol initiated", ZoneGroup.SUBTITLE)
        assertNotNull(hit)
        assertEquals("پروتکل تخلیه اضطراری نزدیک عرشه راکتور فعال شد", hit!!.cue.translatedText)
        assertEquals(BilingualMatchRule.HEAD_ANCHOR_PREFIX, hit.matchedRule)
    }

    @Test
    fun `rule 4 rare keyword IDF fingerprint identifies line even with missing opening words`() {
        val filler = (1..25).joinToString("\n") { i ->
            "The crew waited for the signal $i\tخدمه منتظر علامت $i ماندند"
        }
        val target = "Grab the titanium decryptor from the laboratory vault\tرمزگشای تیتانیومی را از گاوصندوق آزمایشگاه بردار"
        engine.loadRawScriptForTest("vault.tsv", "$filler\n$target")

        // Query uses rare keywords from the middle/end without matching the head prefix
        val hit = engine.matchOcrText("titanium decryptor laboratory vault", ZoneGroup.SUBTITLE)
        assertNotNull(hit)
        assertEquals("رمزگشای تیتانیومی را از گاوصندوق آزمایشگاه بردار", hit!!.cue.translatedText)
        assertTrue(
            hit.matchedRule == BilingualMatchRule.RARE_KEYWORD_FINGERPRINT ||
                hit.matchedRule == BilingualMatchRule.SLIDING_SUBSTRING
        )
    }

    @Test
    fun `rule 6 OCR confusion folding and speaker prefix stripping match exact Persian line`() {
        engine.loadRawScriptForTest(
            "folded.tsv",
            "Come on move quickly down the hall\tزود باش سریع در راهرو حرکت کن"
        )
        // 'rn'->'m', 'vv'->'w', '0'->'o', '1'->'l', speaker label stripped
        val hit = engine.matchOcrText("Arthur: C0rne on rno1ve quick1y dovvn the ha11", ZoneGroup.SUBTITLE)
        assertNotNull(hit)
        assertEquals("زود باش سریع در راهرو حرکت کن", hit!!.cue.translatedText)
    }

    @Test
    fun `rule 7 sliding substring rescues clipped middle fragment of subtitle`() {
        engine.loadRawScriptForTest(
            "clip.tsv",
            "Listen carefully because the extraction chopper leaves in ninety seconds\tبا دقت گوش کن چون هلی‌کوپتر نجات تا نود ثانیه دیگر می‌رود"
        )
        val hit = engine.matchOcrText("because the extraction chopper leaves", ZoneGroup.SUBTITLE)
        assertNotNull(hit)
        assertEquals("با دقت گوش کن چون هلی‌کوپتر نجات تا نود ثانیه دیگر می‌رود", hit!!.cue.translatedText)
    }

    @Test
    fun `rule 8 scene cluster branch prefers nearest duplicate dialogue line`() {
        val filler = (1..11).joinToString("\n") { i ->
            "Walking down corridor section $i\tراهرو بخش $i"
        }
        engine.loadRawScriptForTest(
            "branches.tsv",
            "Are you sure about this\tمطمئنی درباره این؟ (ابتدای بازی)\n" +
                "$filler\n" +
                "Are you sure about this\tمطمئنی درباره این؟ (پایان بازی)\n" +
                "Check the locked basement door\tدر قفل‌شده زیرزمین را بررسی کن\n" +
                "Unlock the upper iron gate\tدروازه آهنی بالا را باز کن"
        )
        // Anchor at index 14 (behind neither duplicate's 1..8 forward lookahead, but closest to index 12)
        assertNotNull(engine.matchOcrText("Unlock the upper iron gate", ZoneGroup.SUBTITLE))

        val duplicate = engine.matchOcrText("Are you sure about this", ZoneGroup.SUBTITLE)
        assertNotNull(duplicate)
        assertEquals(12, duplicate!!.cue.index)
        assertEquals("مطمئنی درباره این؟ (پایان بازی)", duplicate.cue.translatedText)
        assertEquals(BilingualMatchRule.SCENE_CLUSTER_BRANCH, duplicate.matchedRule)
    }

    @Test
    fun `rule 9 time rhythm bias prefers timed cue closest to current scene clock`() {
        val cues = listOf(
            SubtitleScriptCue(
                index = 0,
                startMs = 5_000L,
                endMs = 8_000L,
                sourceText = "Open the gate now",
                translatedText = "الان دروازه را باز کن (شروع)"
            ),
            SubtitleScriptCue(
                index = 1,
                startMs = 10_000L,
                endMs = 14_000L,
                sourceText = "We reached the outer wall",
                translatedText = "به دیوار بیرونی رسیدیم"
            ),
            SubtitleScriptCue(
                index = 2,
                startMs = 300_000L,
                endMs = 304_000L,
                sourceText = "Open the gate now",
                translatedText = "الان دروازه را باز کن (پایان)"
            )
        )
        engine.loadCuesForTest(gameName = "Timed Scene Test", testCues = cues)
        // Lock timeline near 00:00:10 relative to current wall clock
        val now = System.currentTimeMillis()
        engine.recordTimedSyncAnchor(5_000L, now - 5_000L)
        engine.matchOcrText("We reached the outer wall", ZoneGroup.SUBTITLE)

        val chosen = engine.matchOcrText("Open the gate now", ZoneGroup.SUBTITLE)
        assertNotNull(chosen)
        assertEquals("الان دروازه را باز کن (شروع)", chosen!!.cue.translatedText)
        assertEquals(BilingualMatchRule.TIME_RHYTHM_BIAS, chosen.matchedRule)
    }

    @Test
    fun `rule 10 anti-hijack guard prevents tiny cue from hijacking long dialogue`() {
        engine.loadRawScriptForTest(
            "guard.tsv",
            "No\tنه\n" +
                "Okay\tباشه\n" +
                "Look out\tمراقب باش"
        )
        // Long unrelated sentence must NOT be hijacked by "No" or "Okay"
        val hijack = engine.matchOcrText("No okay we should definitely inspect the eastern tower tomorrow", ZoneGroup.SUBTITLE)
        assertNull(hijack)
    }
}
