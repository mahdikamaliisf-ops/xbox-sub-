package com.example

import com.example.engine.SubtitleScriptEngine
import com.example.engine.XsubDocument
import com.example.engine.XsubEntry
import com.example.engine.XsubFormatCodec
import com.example.engine.XsubHeader
import com.example.engine.XsubLibraryRepository
import com.example.model.ZoneGroup
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class XsubFormatAndLibraryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `serialize and parse roundtrip preserves header optional columns and escapes`() {
        val original = XsubDocument(
            header = XsubHeader(
                gameId = "gta_v",
                gameName = "GTA V",
                version = "2.1",
                language = "en-fa",
                author = "XboxSub Team",
                updated = "2026-12-20"
            ),
            entries = listOf(
                XsubEntry(
                    en = "Follow the damn train!\nDon't lose it.",
                    fa = "دنبال اون قطار لعنتی برو!\nگمش نکن.",
                    zone = ZoneGroup.SUBTITLE,
                    speaker = "Michael",
                    note = "Opening chase"
                ),
                XsubEntry(
                    en = "Press L1\tto open weapon wheel",
                    fa = "برای باز کردن منوی سلاح\tL1 را بزن",
                    zone = ZoneGroup.GUIDE,
                    speaker = "",
                    note = "HUD tip"
                ),
                XsubEntry(
                    en = "Meet Lester at C:\\Garment",
                    fa = "لستر را در مسیر C:\\Garment ببین",
                    zone = ZoneGroup.OBJECTIVE,
                    speaker = "Lester"
                )
            )
        )

        val serialized = XsubFormatCodec.serialize(original)
        assertTrue(serialized.startsWith("#XSUB v1"))
        assertTrue(serialized.contains("#game_id: gta_v"))
        assertTrue(serialized.contains("#game_name: GTA V"))

        val parsed = XsubFormatCodec.parse(serialized, fallbackGameName = "gta_v.xsub").getOrThrow()
        assertEquals("gta_v", parsed.header.gameId)
        assertEquals("GTA V", parsed.header.gameName)
        assertEquals("2.1", parsed.header.version)
        assertEquals("XboxSub Team", parsed.header.author)
        assertEquals(3, parsed.entries.size)

        assertEquals(original.entries[0].en, parsed.entries[0].en)
        assertEquals(original.entries[0].fa, parsed.entries[0].fa)
        assertEquals(ZoneGroup.SUBTITLE, parsed.entries[0].zone)
        assertEquals("Michael", parsed.entries[0].speaker)
        assertEquals("Opening chase", parsed.entries[0].note)

        assertEquals(original.entries[1].en, parsed.entries[1].en)
        assertEquals(original.entries[1].fa, parsed.entries[1].fa)
        assertEquals(ZoneGroup.GUIDE, parsed.entries[1].zone)

        assertEquals(original.entries[2].en, parsed.entries[2].en)
        assertEquals(original.entries[2].fa, parsed.entries[2].fa)
        assertEquals(ZoneGroup.OBJECTIVE, parsed.entries[2].zone)
        assertEquals("Lester", parsed.entries[2].speaker)
    }

    @Test
    fun `plain headerless tsv auto-upgrades to XSUB v1 and handles UTF-8 BOM`() {
        val rawBomTsv = "\uFEFFen\tfa\n" +
            "We need to move now!\tباید همین الان حرکت کنیم!\n" +
            "Cover me from the balcony.\tاز روی بالکن منو پوشش بده.\n"

        val parsed = XsubFormatCodec.parse(rawBomTsv, fallbackGameName = "Red_Dead_2.tsv").getOrThrow()
        assertEquals("red_dead_2", parsed.header.gameId)
        assertTrue(parsed.header.gameName.contains("Red Dead 2"))
        assertEquals(2, parsed.entries.size)
        assertEquals("باید همین الان حرکت کنیم!", parsed.entries[0].fa)

        val tsvOut = XsubFormatCodec.serializeToTsv(parsed)
        assertTrue(tsvOut.startsWith("en\tfa"))
        assertTrue(!tsvOut.contains("#XSUB"))
    }

    @Test
    fun `repository saves loads lists and deletes isolated xsub files atomically`() {
        val baseDir: File = tempFolder.newFolder("files")
        val docA = XsubFormatCodec.parse(
            "Hello Arthur!\tسلام آرتور!\nFollow me.\tدنبالم بیا.",
            fallbackGameName = "Red Dead 2",
            preferredGameId = "rdr2"
        ).getOrThrow()
        val docB = XsubFormatCodec.parse(
            "Welcome to the family!\tبه خانواده خوش اومدی!",
            fallbackGameName = "RE7",
            preferredGameId = "re7"
        ).getOrThrow()

        val savedA = XsubLibraryRepository.saveDocument(baseDir, docA).getOrThrow()
        val savedB = XsubLibraryRepository.saveDocument(baseDir, docB).getOrThrow()

        val list = XsubLibraryRepository.listDocuments(baseDir)
        assertEquals(2, list.size)
        assertTrue(list.any { it.gameId == savedA.header.gameId && it.cueCount == 2 })
        assertTrue(list.any { it.gameId == savedB.header.gameId && it.cueCount == 1 })

        val loadedA = XsubLibraryRepository.loadDocument(baseDir, savedA.header.gameId)
        assertNotNull(loadedA)
        assertEquals("Red Dead 2", loadedA!!.header.gameName)
        assertEquals(2, loadedA.entries.size)

        // Switching games isolates dialogue sets completely
        val engine = SubtitleScriptEngine()
        engine.activateDocument(loadedA, enabled = true)
        assertNotNull(engine.matchOcrText("Hello Arthur!", ZoneGroup.SUBTITLE))
        assertNull(engine.matchOcrText("Welcome to the family!", ZoneGroup.SUBTITLE))

        assertTrue(XsubLibraryRepository.deleteDocument(baseDir, savedA.header.gameId))
        assertNull(XsubLibraryRepository.loadDocument(baseDir, savedA.header.gameId))
        assertEquals(1, XsubLibraryRepository.listDocuments(baseDir).size)
    }

    @Test
    fun `strict offline engine returns null for unmatched OCR text and formats speaker prefix`() {
        val doc = XsubDocument(
            header = XsubHeader(gameId = "demo", gameName = "Demo Game"),
            entries = listOf(
                XsubEntry(
                    en = "Drop your weapon right now!",
                    fa = "همین الان اسلحه رو بنداز!",
                    zone = ZoneGroup.SUBTITLE,
                    speaker = "Franklin"
                )
            )
        )
        val engine = SubtitleScriptEngine()
        engine.activateDocument(doc, enabled = true)

        val matched = engine.matchOcrText("Drop your weapon right now!", ZoneGroup.SUBTITLE)
        assertNotNull(matched)
        assertEquals("Franklin: همین الان اسلحه رو بنداز!", matched!!.cue.formattedDisplayText())

        // Unknown text MUST return null (never passed to translator when XSUB strict mode is ON)
        assertNull(engine.matchOcrText("Completely unknown cutscene dialogue line", ZoneGroup.SUBTITLE))

        // Disabled engine MUST also return null
        engine.setEnabled(false)
        assertNull(engine.matchOcrText("Drop your weapon right now!", ZoneGroup.SUBTITLE))
    }

    @Test
    fun `smart detector parses real gta gxt2 4-column sample accurately and preserves roundtrip`() {
        val sample = """
            acultau.gxt2	036FBC93	So you keep saying.	حالا هی بگو.
            acultau.gxt2	08799FBC	Come, my children! Come! Come this way! Gather round!	بیایید فرزندانم! بیایید! ازینطرف! جمع شوید.
            acultau.gxt2	087E087D	Ban clothes!	لباس ممنوع است!
            acultau.gxt2	0B6DBD74	Drink his youth!	جوونیش رو بمکید!
            acultau.gxt2	0FF6D54D	Come on! Move... move! Come on! Come on!	بدو! حرکت کن...حرکت کن! بدو، بدو!
            acultau.gxt2	10A12987	Just a couple more lonely hitchhikers for you to...	چند تا مسافر تنها آوردم تا شما...
            acultau.gxt2	123359C2	Hail, fellow, what have you got? What have you got?	سلام رفیق، چی داری برامون، چی داری؟
            acultau.gxt2	17C42080	and make him pure!	نفسشو پاک کن!
            acultau.gxt2	18EA1F84	Hello, finder! Hello, finder!	سلام یابنده!
            acultau.gxt2	1A60D856	We will leave you with nothing!	هیچی براش باقی نمیذاریم!
            acultau.gxt2	1A9E4405	A sign, a sign! Someone has been brought!	نشانه! نشانه! یکی دیگه رو آوردن!
            acultau.gxt2	1D910673	Come on! Move! Move! Move! Move it! Move! Move!	سریع باش! حرکت کن! حرکت کن! حرکت کن!
            acultau.gxt2	1E41696F	Someone has been brought! It is a sign!	یکیو آوردن، این یک نشونه س!
            acultau.gxt2	1EB234E5	Ban lies!	دروغ ممنوع!
            acultau.gxt2	203B78DE	All you do is take, take, take! Typical baby boomers.	شما فقط هی میگیرین، میگیرین، میگیرین! کاره نسل شما همینه.
            acultau.gxt2	2452974B	Someone has been brought! The tide is turning. Come this way!	یکی رو آوردن! همه چیز در حال تغییر است. از اینطرف بیا!
            acultau.gxt2	26799D98	Youth! Youth!	جوان!
            acultau.gxt2	2B8F1278	Ban deceit!	نیرنگ ممنوع!
            acultau.gxt2	2FCF3639	I'm doing history a favor!	من دارم به تاریخ لطف میکنم!
            acultau.gxt2	30264E00	We kneel before you.	ما جلوی تو زانو میزنیم.
            acultau.gxt2	323861B3	Altruism!	آلتوریزم!
            acultau.gxt2	32DE1B7B	Someone has been brought! It is a sign!	یکیو آوردن! این یک نشونه س!
            acultau.gxt2	347A3999	Altruism! Altruism!	آلتوریزم!
        """.trimIndent()

        val doc = XsubFormatCodec.parse(sample, fallbackGameName = "GTA V Altruist.tsv").getOrThrow()
        assertEquals(23, doc.entries.size)
        assertEquals("acultau.gxt2", doc.entries[0].sourceFile)
        assertEquals("036FBC93", doc.entries[0].entryId)
        assertEquals("So you keep saying.", doc.entries[0].en)
        assertEquals("حالا هی بگو.", doc.entries[0].fa)
        assertEquals(ZoneGroup.SUBTITLE, doc.entries[0].zone)
        assertEquals("Altruism! Altruism!", doc.entries.last().en)
        assertEquals("347A3999", doc.entries.last().entryId)
        assertTrue(doc.header.detectedSchemaSummaryFa.contains("فایل منبع"))
        assertTrue(doc.header.detectedSchemaSummaryFa.contains("انگلیسی"))
        assertTrue(doc.header.detectedSchemaSummaryFa.contains("فارسی"))

        // Roundtrip serialize -> parse preserves file & id columns
        val serialized = XsubFormatCodec.serialize(doc)
        val reparsed = XsubFormatCodec.parse(serialized).getOrThrow()
        assertEquals(23, reparsed.entries.size)
        assertEquals("acultau.gxt2", reparsed.entries[0].sourceFile)
        assertEquals("036FBC93", reparsed.entries[0].entryId)
        assertEquals("حالا هی بگو.", reparsed.entries[0].fa)

        // Summary also detects schema accurately
        val summary = XsubFormatCodec.parseSummary("acultau.tsv", sample.length.toLong(), sample)
        assertEquals(23, summary.cueCount)
        assertTrue(summary.sectionsSummaryFa.contains("زیرنویس: 23"))

        // Live matcher finds exact OCR text instantly
        val engine = SubtitleScriptEngine()
        engine.activateDocument(doc, enabled = true)
        val matched = engine.matchOcrText("We kneel before you.", ZoneGroup.SUBTITLE)
        assertNotNull(matched)
        assertEquals("ما جلوی تو زانو میزنیم.", matched!!.cue.translatedText)
    }

    @Test
    fun `smart detector handles timestamps, shuffled columns, reversed fa-en, and zone inference`() {
        // 1. Time range + file + en + fa
        val timedSample = """
            00:01:02,500 --> 00:01:05,000	help_hud.gxt2	Press ~INPUT_CONTEXT~ to interact	برای تعامل دکمه را بزنید
            00:01:06,200 --> 00:01:09,800	cellphone.gxt2	New message from Lester	پیام جدید از لستر
            00:01:10,000 --> 00:01:12,000	pausemenu.oxt	Graphics Settings	تنظیمات گرافیک
        """.trimIndent()

        val timedDoc = XsubFormatCodec.parse(timedSample, fallbackGameName = "timed.tsv").getOrThrow()
        assertEquals(3, timedDoc.entries.size)
        assertEquals(62_500L, timedDoc.entries[0].startMs)
        assertEquals(65_000L, timedDoc.entries[0].endMs)
        assertEquals(ZoneGroup.GUIDE, timedDoc.entries[0].zone)
        assertEquals(ZoneGroup.OBJECTIVE, timedDoc.entries[1].zone)
        assertEquals(ZoneGroup.FREE, timedDoc.entries[2].zone)

        // 2. Reversed headerless `id | fa | en` with pipe delimiter
        val reversedPipe = """
            0A1B2C3D | مراقب پشت سرت باش! | Watch your back!
            0A1B2C3E | سریع حرکت کن! | Move quickly!
        """.trimIndent()
        val revDoc = XsubFormatCodec.parse(reversedPipe, fallbackGameName = "reversed.txt").getOrThrow()
        assertEquals(2, revDoc.entries.size)
        assertEquals("0A1B2C3D", revDoc.entries[0].entryId)
        assertEquals("Watch your back!", revDoc.entries[0].en)
        assertEquals("مراقب پشت سرت باش!", revDoc.entries[0].fa)

        // 3. Separate start & end columns + explicit zone + semicolon delimiter
        val separateTimes = """
            start;end;zone;en;fa;speaker
            10.5s;13.0s;guide;Hold L1 to aim;برای نشانه‌گیری L1 را نگه دارید;System
            00:15.0;00:18.5;objective;Escape the warehouse;از انبار فرار کنید;Arthur
        """.trimIndent()
        val sepDoc = XsubFormatCodec.parse(separateTimes, fallbackGameName = "sep.tsv").getOrThrow()
        assertEquals(2, sepDoc.entries.size)
        assertEquals(10_500L, sepDoc.entries[0].startMs)
        assertEquals(13_000L, sepDoc.entries[0].endMs)
        assertEquals(ZoneGroup.GUIDE, sepDoc.entries[0].zone)
        assertEquals("System", sepDoc.entries[0].speaker)
        assertEquals(ZoneGroup.OBJECTIVE, sepDoc.entries[1].zone)
        assertEquals("Arthur", sepDoc.entries[1].speaker)
    }
}
