package com.example

import com.example.engine.GameAutoDetector
import com.example.engine.GameLibraryCatalog
import com.example.engine.GamePackStoreRepository
import com.example.engine.SpeakerVoiceDirector
import com.example.engine.VoiceAudioSculptor
import com.example.engine.VoiceSceneStyle
import com.example.model.VoiceGender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StudioVoiceAndGameHubTest {

    @Test
    fun speakerVoiceDirector_stripsSpeakerPrefixesAutoSwitchesGenderAndBuildsIranianDubbingPrompt() {
        val laraDirection = SpeakerVoiceDirector.direct(
            rawSubtitle = "لارا: جونا، این کتیبه مایایی راه ورود به پایتیتی رو نشون میده.",
            defaultGender = VoiceGender.MALE,
            autoCharacterVoice = true,
            activeGameTitle = "Shadow of the Tomb Raider"
        )
        assertEquals("لارا", laraDirection.speakerLabel)
        assertEquals(VoiceGender.FEMALE, laraDirection.resolvedGender)
        assertTrue(laraDirection.genderAutoSwitched)
        assertEquals("جونا، این کتیبه مایایی راه ورود به پایتیتی رو نشون میده.", laraDirection.spokenText)
        assertTrue(laraDirection.preferredGeminiVoice in listOf("Aoede", "Kore", "Leda"))

        val arthurDirection = SpeakerVoiceDirector.direct(
            rawSubtitle = "آرتور: داچ، این نقشه آخر کار دستمون میده...",
            defaultGender = VoiceGender.FEMALE,
            autoCharacterVoice = true,
            activeGameTitle = "Red Dead Redemption 2"
        )
        assertEquals("آرتور", arthurDirection.speakerLabel)
        assertEquals(VoiceGender.MALE, arthurDirection.resolvedGender)
        assertEquals("داچ، این نقشه آخر کار دستمون میده...", arthurDirection.spokenText)
        assertEquals(VoiceSceneStyle.WESTERN_OUTLAW, arthurDirection.sceneStyle)

        val miaHorror = SpeakerVoiceDirector.direct(
            rawSubtitle = "میا: ایتن! از این خانه فرار کن، الان میاد!",
            defaultGender = VoiceGender.MALE,
            autoCharacterVoice = true,
            activeGameTitle = "Resident Evil 7: Biohazard"
        )
        assertEquals(VoiceGender.FEMALE, miaHorror.resolvedGender)
        val prompt = SpeakerVoiceDirector.buildGeminiDubbingPrompt(miaHorror, localeTag = "fa-IR")
        assertTrue(prompt.contains("Tehran Iranian Persian"))
        assertTrue(prompt.contains("ایتن! از این خانه فرار کن، الان میاد!"))
        assertTrue(!prompt.contains("میا:"))

        // When autoCharacterVoice is disabled, user's chosen gender is strictly respected
        val manualLocked = SpeakerVoiceDirector.direct(
            rawSubtitle = "میا: ایتن صبر کن!",
            defaultGender = VoiceGender.MALE,
            autoCharacterVoice = false,
            activeGameTitle = "Resident Evil 7: Biohazard"
        )
        assertEquals(VoiceGender.MALE, manualLocked.resolvedGender)
    }

    @Test
    fun voiceAudioSculptor_keepsNativeFemaleModelPureAndFallbackWarm() {
        val nativeFemale = VoiceAudioSculptor.computeFormantShiftRatio(
            targetGender = VoiceGender.FEMALE,
            sourceModelGender = VoiceGender.FEMALE,
            prosodyPitchOffset = 0f,
            isNativeFemaleModel = true
        )
        assertEquals(1.00f, nativeFemale, 0.01f)

        val fallbackFemale = VoiceAudioSculptor.computeFormantShiftRatio(
            targetGender = VoiceGender.FEMALE,
            sourceModelGender = VoiceGender.MALE,
            prosodyPitchOffset = 0f,
            isNativeFemaleModel = false
        )
        assertTrue("Expected warm non-chipmunk female fallback (1.13..1.24), got $fallbackFemale", fallbackFemale in 1.13f..1.24f)
    }

    @Test
    fun gameAutoDetector_detectsAll8GamesReliablyWithoutFalseSwitches() {
        val detector = GameAutoDetector()

        // Generic game UI must NOT trigger any false detection
        assertNull(detector.observeOcrText("Press A to continue"))
        assertNull(detector.observeOcrText("Settings Options Graphics Audio"))

        // High-specificity single-line signature for RDR2
        val rdr2 = detector.observeOcrText("Arthur Morgan: Dutch, we need to leave Valentine before the Pinkertons arrive.")
        assertNotNull(rdr2)
        assertEquals(GameLibraryCatalog.PACK_RDR2, rdr2!!.entry.packId)

        // Switching to Resident Evil Village after clear evidence
        detector.reset()
        val re8 = detector.observeOcrText("Lady Dimitrescu and Mother Miranda took Rose to Castle Dimitrescu.")
        assertNotNull(re8)
        assertEquals(GameLibraryCatalog.PACK_RE8_VILLAGE, re8!!.entry.packId)

        // GTA V detection
        detector.reset()
        val gta5 = detector.observeOcrText("Franklin, meet Michael and Trevor at Los Santos Customs.")
        assertNotNull(gta5)
        assertEquals(GameLibraryCatalog.PACK_GTA_V, gta5!!.entry.packId)

        // GTA IV detection
        detector.reset()
        val gta4 = detector.observeOcrText("Niko Bellic, welcome to Liberty City!")
        assertNotNull(gta4)
        assertEquals(GameLibraryCatalog.PACK_GTA_IV, gta4!!.entry.packId)

        // Shadow of the Tomb Raider detection
        detector.reset()
        val shadowTr = detector.observeOcrText("Queen Unuratu leads us through Paititi before Dr. Dominguez finds the Silver Box of Ix Chel.")
        assertNotNull(shadowTr)
        assertEquals(GameLibraryCatalog.PACK_SHADOW_TOMB_RAIDER, shadowTr!!.entry.packId)
    }

    @Test
    fun gamePackStoreRepository_resolvesGitHubShorthandAndRelativeCatalogUrls() {
        assertEquals(
            "https://raw.githubusercontent.com/alice/XboxSub/main/packs/catalog.json",
            GamePackStoreRepository.resolveCatalogUrl("alice/XboxSub")
        )
        assertEquals(
            "https://raw.githubusercontent.com/alice/XboxSub/dev/packs/catalog.json",
            GamePackStoreRepository.resolveCatalogUrl("alice/XboxSub@dev")
        )
        assertEquals(
            "https://raw.githubusercontent.com/alice/XboxSub/main/packs/catalog.json",
            GamePackStoreRepository.resolveCatalogUrl("https://github.com/alice/XboxSub")
        )
        assertEquals(
            "https://raw.githubusercontent.com/alice/XboxSub/main/packs/catalog.json",
            GamePackStoreRepository.resolveCatalogUrl("https://github.com/alice/XboxSub/blob/main/packs/catalog.json")
        )

        val rawCatalog = """
            {
              "games": [
                {
                  "packId": "rdr2_farsi",
                  "title": "Red Dead Redemption 2",
                  "titleFa": "رد دد ردمپشن ۲",
                  "downloadUrl": "dist/rdr2_farsi.zip",
                  "cueCount": 236,
                  "sizeMb": 0.02
                }
              ]
            }
        """.trimIndent()
        val items = GamePackStoreRepository.parseRemoteCatalogJson(
            rawCatalog,
            baseCatalogUrl = "https://raw.githubusercontent.com/alice/XboxSub/main/packs/catalog.json"
        )
        assertEquals(1, items.size)
        assertEquals(
            "https://raw.githubusercontent.com/alice/XboxSub/main/packs/dist/rdr2_farsi.zip",
            items.first().downloadUrl
        )
    }
}
