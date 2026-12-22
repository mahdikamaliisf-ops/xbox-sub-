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
}
