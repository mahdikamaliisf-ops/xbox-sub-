package com.example

import com.example.engine.SpeakerVoiceDirector
import com.example.engine.VoiceAudioSculptor
import com.example.engine.VoiceSceneStyle
import com.example.model.VoiceGender
import org.junit.Assert.assertEquals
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
}
