package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.HistoryRepository
import com.example.data.PreferencesRepository
import com.example.engine.AudioPlayerBackend
import com.example.engine.GamingDictionary
import com.example.engine.PersianTtsManager
import com.example.engine.StoryVoiceSynthesizer
import com.example.engine.SynthesizedAudio
import com.example.engine.TranslationEngineManager
import com.example.engine.TtsPlaybackResult
import com.example.engine.TtsTextCleanup
import com.example.engine.VoicePackStatus
import com.example.model.AppSettingsState
import com.example.model.TargetLanguageOption
import com.example.model.TtsEngineMode
import com.example.model.TtsQueueMode
import com.example.model.VoiceGender
import com.example.model.XboxThemePreset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TtsSanitizerAndStateTest {

    @Test
    fun `tts regex cleanup strips brackets html tags isolated symbols and nonsensical punctuation`() {
        val raw = "[A] <b>سلام فرمانده!</b> (نجوا) مسیر شما باز شد!!! ```"
        assertEquals("سلام فرمانده! مسیر شما باز شد", PersianTtsManager.sanitizePersianForSpeech(raw))

        assertEquals("", PersianTtsManager.sanitizePersianForSpeech("[LT+RT] *** --- !!!"))

        val noisyOcr = "?! سلام ? ! # * فرمانده ؟!؟! آماده شو ... ??!!"
        val cleaned = TtsTextCleanup.sanitizeForSpeech(noisyOcr)
        assertEquals("سلام فرمانده آماده شو", cleaned)

        assertEquals(
            "سلام فرمانده، آماده شو",
            TtsTextCleanup.sanitizeForSpeech("سلام فرمانده؟!؟! آماده شو... ??!!")
        )
    }

    @Test
    fun `single server urls resolve sherpa onnx archives and tar bz2 extraction validates ready corrupt and zip slip`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val tts = PersianTtsManager(ctx)
        tts.deleteVoicePack(VoiceGender.MALE)

        val maleUrls = PersianTtsManager.resolveArchiveDownloadUrls(VoiceGender.MALE)
        val femaleUrls = PersianTtsManager.resolveArchiveDownloadUrls(VoiceGender.FEMALE)
        assertTrue(maleUrls.first().endsWith("/vits-piper-fa_IR-amir-medium.tar.bz2"))
        assertTrue(femaleUrls.first().endsWith("/vits-piper-fa_IR-ganji_adabi-medium.tar.bz2"))
        assertTrue(femaleUrls.any { it.endsWith("/vits-piper-fa_IR-amir-medium.tar.bz2") })
        assertTrue("Non-Iranian gyro model must never appear in candidate URLs", (maleUrls + femaleUrls).none { it.contains("gyro", ignoreCase = true) })

        assertEquals(VoicePackStatus.MISSING, tts.refreshPackState(VoiceGender.MALE).status)

        // HTML 404 masquerading as archive -> extraction fails cleanly
        val htmlArchive = java.io.File(ctx.cacheDir, "fake_404.tar.bz2")
        htmlArchive.writeText("<html><body>404 Not Found</body></html>")
        assertTrue(com.example.engine.SherpaOnnxArchiveExtractor.extractTarBz2(htmlArchive, tts.genderDir(VoiceGender.MALE)).isFailure)

        // Malicious zip-slip archive -> rejected with SecurityException
        val slipArchive = java.io.File(ctx.cacheDir, "zip_slip.tar.bz2")
        createTestTarBz2(
            slipArchive,
            mapOf("../evil.txt" to "pwned".toByteArray())
        )
        assertTrue(com.example.engine.SherpaOnnxArchiveExtractor.extractTarBz2(slipArchive, tts.genderDir(VoiceGender.MALE)).isFailure)

        // Corrupt leftover directory without valid onnx + tokens + espeak-ng-data -> CORRUPT
        val dir = tts.genderDir(VoiceGender.MALE)
        dir.mkdirs()
        java.io.File(dir, "broken.onnx").writeText("<html>404</html>")
        assertEquals(VoicePackStatus.CORRUPT, tts.refreshPackState(VoiceGender.MALE).status)

        // Valid Sherpa-ONNX .tar.bz2 archive -> extracts cleanly and reports READY
        val validArchive = java.io.File(ctx.cacheDir, "valid_amir.tar.bz2")
        createTestTarBz2(
            validArchive,
            mapOf(
                "vits-piper-fa_IR-amir-medium/fa_IR-amir-medium.onnx" to ByteArray(256) { 0x08 },
                "vits-piper-fa_IR-amir-medium/tokens.txt" to "a 1\nb 2\nc 3\nd 4\ne 5\n".toByteArray(),
                "vits-piper-fa_IR-amir-medium/espeak-ng-data/phontab" to ByteArray(64) { 0x11 }
            )
        )
        val extracted = com.example.engine.SherpaOnnxArchiveExtractor.extractTarBz2(validArchive, dir)
        assertTrue("Expected valid tar.bz2 extraction to succeed: ${extracted.exceptionOrNull()}", extracted.isSuccess)
        val state = tts.refreshPackState(VoiceGender.MALE)
        assertEquals(VoicePackStatus.READY, state.status)

        htmlArchive.delete()
        slipArchive.delete()
        validArchive.delete()
        tts.deleteVoicePack(VoiceGender.MALE)
        tts.release()
    }

    @Test
    fun `datastore settings and room history categorize cleanly by game`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = PreferencesRepository(ctx)
        val custom = AppSettingsState(
            selectedTheme = XboxThemePreset.CYBER_EDGE,
            currentGameTitle = "Halo Infinite",
            ttsSpeechSpeed = 1.25f,
            transientHoldDurationMs = 3100L,
            voiceServerBaseUrl = "https://cdn.example.org/voices/fa_IR"
        )
        prefs.saveSettings(custom)
        val loaded = prefs.settingsFlow.first()
        assertEquals(XboxThemePreset.CYBER_EDGE, loaded.selectedTheme)
        assertEquals("Halo Infinite", loaded.currentGameTitle)
        assertEquals(1.25f, loaded.ttsSpeechSpeed, 0.01f)
        assertEquals(3100L, loaded.transientHoldDurationMs)
        assertEquals("https://cdn.example.org/voices/fa_IR", loaded.voiceServerBaseUrl)
        assertEquals(TtsEngineMode.ONLINE_HYBRID_FEEL, loaded.ttsEngineMode)

        val memDb = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val repo = HistoryRepository(memDb)
        repo.recordApprovedTranslation("Halo Infinite", "SUBTITLE", "کورتانا کجاست؟", "Where is Cortana?", saveRaw = true, sequenceNumber = 1)
        repo.recordApprovedTranslation("God of War", "OBJECTIVE", "به قله کوه برسید", "Reach the peak", saveRaw = false, sequenceNumber = 2)

        val all = repo.allHistory.first()
        assertEquals(2, all.size)
        val titles = repo.gameTitles.first()
        assertTrue(titles.contains("Halo Infinite") && titles.contains("God of War"))

        repo.deleteGameHistory("Halo Infinite")
        assertEquals(1, repo.allHistory.first().size)
        memDb.close()
    }

    @Test
    fun `ttsQueueMode persists cleanly in datastore`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = PreferencesRepository(ctx)
        prefs.saveSettings(
            AppSettingsState(
                ttsEnabled = true,
                ttsEngineMode = TtsEngineMode.STORY_VOICE_AI,
                ttsQueueMode = TtsQueueMode.QUEUE_FLUSH
            )
        )
        val loaded = prefs.settingsFlow.first()
        assertEquals(TtsQueueMode.QUEUE_FLUSH, loaded.ttsQueueMode)
        assertEquals(TtsEngineMode.STORY_VOICE_AI, loaded.ttsEngineMode)
    }

    @Test
    fun `storytelling synthesizer caches wav handles flush and suppresses repeats cleanly`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val fakeSynth = FakeStoryVoiceSynthesizer()
        val fakePlayer = FakeAudioPlayerBackend()
        val tts = PersianTtsManager(
            context = ctx,
            synthesizer = fakeSynth,
            audioPlayerBackendFactory = { fakePlayer }
        )

        val settings = AppSettingsState(
            ttsEnabled = true,
            voiceGender = VoiceGender.FEMALE,
            targetLanguage = TargetLanguageOption.PERSIAN.id,
            ttsEngineMode = TtsEngineMode.STORY_VOICE_AI,
            ttsQueueMode = TtsQueueMode.QUEUE_ADD,
            ttsSpeechSpeed = 1.1f
        )

        val first = tts.speakSubtitle("سلام فرمانده! به ماموریت خوش آمدی.", settings)
        assertTrue(first is TtsPlaybackResult.Spoken)
        assertEquals(TtsEngineMode.STORY_VOICE_AI, (first as TtsPlaybackResult.Spoken).mode)
        assertEquals(1, fakeSynth.calls.size)
        assertEquals(VoiceGender.FEMALE, fakeSynth.calls.first().gender)

        // Identical/jitter text within dedup window -> Skipped
        val dup = tts.speakSubtitle("سلام فرمانده به ماموریت خوش آمدی", settings)
        assertTrue(dup is TtsPlaybackResult.Skipped)
        assertEquals(1, fakeSynth.calls.size)

        // Forced test playback bypasses dedup and hits WAV cache without double synthesis
        val forced = tts.speakSubtitle("سلام فرمانده! به ماموریت خوش آمدی.", settings, forceSpeak = true)
        assertTrue(forced is TtsPlaybackResult.Spoken)
        assertEquals(1, fakeSynth.calls.size)

        // QUEUE_FLUSH interrupts active audio cleanly
        fakePlayer.holdPlayback = true
        val flushRes = tts.speakSubtitle(
            "هشدار دشمن نزدیک است!",
            settings.copy(ttsQueueMode = TtsQueueMode.QUEUE_FLUSH)
        )
        assertTrue(flushRes is TtsPlaybackResult.Spoken)
        delay(40)
        assertTrue(fakePlayer.stopCalls >= 1)

        tts.stopPlayback()
        assertFalse(tts.runtimeState.value.isSpeaking)
        assertEquals(0, tts.runtimeState.value.queuedCount)

        // After stopPlayback, previous text can speak again when appearing freshly
        fakePlayer.holdPlayback = false
        val afterStop = tts.speakSubtitle("سلام فرمانده! به ماموریت خوش آمدی.", settings)
        assertTrue(afterStop is TtsPlaybackResult.Spoken)

        tts.release()
    }

    @Test
    fun `synthesizer failure propagates honest Failed result and diagnostic error`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val failingSynth = FakeStoryVoiceSynthesizer(shouldFail = true)
        val fakePlayer = FakeAudioPlayerBackend()
        val tts = PersianTtsManager(
            context = ctx,
            synthesizer = failingSynth,
            audioPlayerBackendFactory = { fakePlayer }
        )

        val res = tts.speakSubtitle(
            "یک متن آزمایشی کاملا جدید برای تست خطا",
            AppSettingsState(
                ttsEnabled = true,
                targetLanguage = TargetLanguageOption.PERSIAN.id,
                ttsEngineMode = TtsEngineMode.STORY_VOICE_AI
            ),
            forceSpeak = true
        )
        assertTrue(res is TtsPlaybackResult.Failed)
        assertTrue((res as TtsPlaybackResult.Failed).errorFa.contains("سرویس"))
        assertTrue(tts.runtimeState.value.lastErrorFa.isNotBlank())
        assertFalse(tts.runtimeState.value.isSynthesizing)

        tts.release()
    }

    @Test
    fun `splitTextForSpeech breaks long dialogue at natural boundaries`() {
        val longDialogue = "First sentence is here! Second sentence follows right after. Third sentence wraps up the scene cleanly."
        val chunks = PersianTtsManager.splitTextForSpeech(longDialogue, maxChunkLength = 50)
        assertTrue(chunks.size >= 2)
        assertTrue(chunks.all { it.length <= 50 })
        assertEquals(longDialogue, chunks.joinToString(" "))
    }

    @Test
    fun `translation pre and post processing normalize ocr artifacts and apply persian zwnj`() {
        val cleaned = TranslationEngineManager.preprocessOcrInputForTranslation("Don ’ t move , Commander — it ' s a trap !")
        assertEquals("Don't move, Commander - it's a trap!", cleaned)

        val formatted = TranslationEngineManager.postProcessTranslatedSubtitle("«این مأموریت می شود و بازی ها آماده است !»", "Persian")
        assertEquals("این مأموریت می‌شود و بازی‌ها آماده است!", formatted)
    }

    @Test
    fun `gaming dictionary prioritizes multi-word terms and distinguishes matched vs unmatched text`() {
        val matched = GamingDictionary.translateOfflineWithMatchInfo("Low Ammo")
        assertTrue(matched.second)
        assertEquals("کمبود مهمات", matched.first)

        val unmatched = GamingDictionary.translateOfflineWithMatchInfo("Unrecognized obscure dialogue fragment")
        assertFalse(unmatched.second)
        assertEquals("«Unrecognized obscure dialogue fragment»", unmatched.first)
    }

    @Test
    fun `tts strictly strips english words numbers and skips pure english when target is persian`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val fakeSynth = FakeStoryVoiceSynthesizer()
        val fakePlayer = FakeAudioPlayerBackend()
        val tts = PersianTtsManager(
            context = ctx,
            synthesizer = fakeSynth,
            audioPlayerBackendFactory = { fakePlayer }
        )
        val settings = AppSettingsState(
            ttsEnabled = true,
            targetLanguage = TargetLanguageOption.PERSIAN.id,
            ttsEngineMode = TtsEngineMode.STORY_VOICE_AI
        )

        assertEquals("سلام و فرمانده", PersianTtsManager.sanitizePersianForSpeech("سلام HP 100 و FPS 60 فرمانده"))
        assertEquals("سلام آماده شو", PersianTtsManager.sanitizePersianForSpeech("سلام Commander?! آماده 123 شو"))
        assertEquals("", PersianTtsManager.sanitizePersianForSpeech("Press X to continue"))

        // Pure English input must NOT invoke synthesizer or speak in English
        val skipped = tts.speakSubtitle("Press E to interact with terminal", settings, forceSpeak = true)
        assertTrue(skipped is TtsPlaybackResult.Skipped)
        assertEquals(0, fakeSynth.calls.size)

        // Mixed Persian + English strips English & numbers before calling synthesizer
        val spoken = tts.speakSubtitle("سلام Commander 999 حرکت کن", settings, forceSpeak = true)
        assertTrue(spoken is TtsPlaybackResult.Spoken)
        assertEquals("سلام حرکت کن", (spoken as TtsPlaybackResult.Spoken).spokenText)
        assertEquals(1, fakeSynth.calls.size)
        assertEquals("سلام حرکت کن", fakeSynth.calls.first().text)

        tts.release()
    }

    @Test
    fun `streaming tts starts playback on first chunk without waiting for remaining chunks`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val firstChunk = com.example.engine.SynthesizedAudioChunk(ByteArray(800) { 1 }, 24_000)
        val secondChunk = com.example.engine.SynthesizedAudioChunk(ByteArray(800) { 2 }, 24_000)
        val streamingSynth = object : StoryVoiceSynthesizer {
            override suspend fun synthesizeStorySpeech(
                text: String,
                gender: VoiceGender,
                speed: Float,
                localeTag: String,
                actingDirection: com.example.engine.VoiceActingDirection?
            ): SynthesizedAudio = SynthesizedAudio(firstChunk.pcmBytes + secondChunk.pcmBytes, 24_000)

            override fun streamStorySpeech(
                text: String,
                gender: VoiceGender,
                speed: Float,
                localeTag: String,
                actingDirection: com.example.engine.VoiceActingDirection?
            ) = kotlinx.coroutines.flow.flow {
                emit(firstChunk)
                delay(450)
                emit(secondChunk)
            }
        }
        val fakePlayer = FakeAudioPlayerBackend()
        val tts = PersianTtsManager(
            context = ctx,
            synthesizer = streamingSynth,
            audioPlayerBackendFactory = { fakePlayer }
        )

        val startMs = System.currentTimeMillis()
        val res = tts.speakSubtitle(
            "به سرعت به سمت نقطه خروج حرکت کنید!",
            AppSettingsState(
                ttsEnabled = true,
                targetLanguage = TargetLanguageOption.PERSIAN.id,
                ttsEngineMode = TtsEngineMode.STORY_VOICE_AI
            ),
            forceSpeak = true
        )
        val firstChunkElapsedMs = System.currentTimeMillis() - startMs

        assertTrue(res is TtsPlaybackResult.Spoken)
        // Must return right after chunk 1 without waiting 450ms for chunk 2
        assertTrue("Expected < 350ms return after first chunk, took ${firstChunkElapsedMs}ms", firstChunkElapsedMs < 350L)

        // Allow second chunk to finish streaming & flush Robolectric main looper so playbackScope finishes
        delay(550)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(1, fakePlayer.playedWavSizes.size)
        assertEquals(44 + 1600, fakePlayer.playedWavSizes.first())
        tts.release()
    }

    @Test
    fun `gaming dictionary never produces mixed english-persian partial strings and post-processor cleans leaks`() {
        val mixedSentence = GamingDictionary.translateOfflineWithMatchInfo("Where did the boss go with your weapon?")
        assertFalse(mixedSentence.second)
        assertEquals("«Where did the boss go with your weapon?»", mixedSentence.first)

        val cleanPrompt = GamingDictionary.translateOfflineWithMatchInfo("Press A to continue")
        assertTrue(cleanPrompt.second)
        assertEquals("برای ادامه دکمه را فشار دهید", cleanPrompt.first)

        val cleanedPersian = TranslationEngineManager.postProcessTranslatedSubtitle(
            "سلام فرمانده ok 123 __XSUBN0__ آماده شو !",
            "Persian"
        )
        assertEquals("سلام فرمانده آماده شو!", cleanedPersian)
    }

    @Test
    fun `female voice uses flagship Aoede voice with resilient fallbacks and pipelined queue overlaps under 400ms`() = runBlocking {
        assertEquals("Aoede", VoiceGender.FEMALE.geminiVoiceName)
        assertTrue(VoiceGender.FEMALE.candidateVoiceNames.contains("Kore"))
        assertTrue(VoiceGender.FEMALE.candidateVoiceNames.size >= 4)
        assertTrue(VoiceGender.FEMALE.fallbackPackPathSuffix?.contains("amir-medium.tar.bz2") == true)

        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val synthCalls = java.util.concurrent.CopyOnWriteArrayList<String>()
        val slowNetworkSynth = object : StoryVoiceSynthesizer {
            override suspend fun synthesizeStorySpeech(
                text: String,
                gender: VoiceGender,
                speed: Float,
                localeTag: String,
                actingDirection: com.example.engine.VoiceActingDirection?
            ): SynthesizedAudio {
                synthCalls.add(text)
                return SynthesizedAudio(ByteArray(1200) { 3 }, 24_000)
            }

            override fun streamStorySpeech(
                text: String,
                gender: VoiceGender,
                speed: Float,
                localeTag: String,
                actingDirection: com.example.engine.VoiceActingDirection?
            ) = kotlinx.coroutines.flow.flow {
                synthCalls.add(text)
                delay(220)
                emit(com.example.engine.SynthesizedAudioChunk(ByteArray(1200) { 4 }, 24_000))
            }
        }
        val fakePlayer = FakeAudioPlayerBackend()
        fakePlayer.holdPlayback = true
        val tts = PersianTtsManager(
            context = ctx,
            synthesizer = slowNetworkSynth,
            audioPlayerBackendFactory = { fakePlayer }
        )
        val settings = AppSettingsState(
            ttsEnabled = true,
            voiceGender = VoiceGender.FEMALE,
            targetLanguage = TargetLanguageOption.PERSIAN.id,
            ttsEngineMode = TtsEngineMode.STORY_VOICE_AI,
            ttsQueueMode = TtsQueueMode.QUEUE_ADD
        )

        // Utterance 1 starts playing and holds the player
        val r1 = tts.speakSubtitle("دشمن در راه است، آماده باش!", settings)
        assertTrue(r1 is TtsPlaybackResult.Spoken)
        delay(60)

        // Utterance 2 arrives while #1 is still playing -> MUST enqueue non-blockingly (< 150ms) and prefetch in parallel!
        val t0 = System.currentTimeMillis()
        val r2 = tts.speakSubtitle("دروازه شمالی باز شد، حرکت کن!", settings)
        val enqueueElapsedMs = System.currentTimeMillis() - t0
        assertTrue(r2 is TtsPlaybackResult.Spoken)
        assertTrue("Expected pipelined non-blocking enqueue < 200ms, took ${enqueueElapsedMs}ms", enqueueElapsedMs < 200L)

        // Wait briefly to confirm Utterance 2's producer already started prefetching concurrently
        delay(80)
        assertEquals(2, synthCalls.size)

        fakePlayer.holdPlayback = false
        tts.stopPlayback()
        tts.release()
    }

    @Test
    fun formatUserFriendlyErrorFa_stripsRawDoctypeHtmlAndReturnsConcisePersianMessage() {
        val rawHtml502 = IllegalStateException(
            "<!DOCTYPE html><html lang=en><head><title>Error 502 (Server Error)!!1</title>" +
                "<style>*{margin:0}</style></head><body><p><b>502.</b> That's an error.</p></body></html>"
        )
        val formatted502 = com.example.engine.FirebaseStoryVoiceSynthesizer.formatUserFriendlyErrorFa(rawHtml502)
        assertFalse("Formatted error must never contain <!DOCTYPE", formatted502.contains("DOCTYPE", ignoreCase = true))
        assertFalse("Formatted error must never contain <html", formatted502.contains("<html", ignoreCase = true))
        assertTrue("Expected HTTP 502 reference in Persian message, got: $formatted502", formatted502.contains("502"))

        val rawHtmlGeneric = IllegalStateException(
            "<!DOCTYPE html><html><head><title>Access Blocked</title></head><body>Blocked</body></html>"
        )
        val formattedGeneric = com.example.engine.FirebaseStoryVoiceSynthesizer.formatUserFriendlyErrorFa(rawHtmlGeneric)
        assertFalse(formattedGeneric.contains("<html", ignoreCase = true))
        assertFalse(formattedGeneric.contains("<!DOCTYPE", ignoreCase = true))
        assertTrue("Expected title or VPN guidance, got: $formattedGeneric", formattedGeneric.contains("VPN"))

        assertTrue(com.example.engine.FirebaseStoryVoiceSynthesizer.shouldDisableStreamingAfterError(rawHtml502))
        assertTrue(com.example.engine.FirebaseStoryVoiceSynthesizer.isGlobalTransportOrAuthError(rawHtml502))
    }

    @Test
    fun ttsManager_whenSynthesizerThrowsRawHtml_surfacesCleanPersianErrorWithoutHtml() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val htmlFailingSynth = object : StoryVoiceSynthesizer {
            override suspend fun synthesizeStorySpeech(
                text: String,
                gender: VoiceGender,
                speed: Float,
                localeTag: String,
                actingDirection: com.example.engine.VoiceActingDirection?
            ): SynthesizedAudio {
                throw IllegalStateException("<!DOCTYPE html><html><head><title>403 Forbidden</title></head><body>Denied</body></html>")
            }
        }
        val tts = PersianTtsManager(
            context = ctx,
            synthesizer = htmlFailingSynth,
            audioPlayerBackendFactory = { FakeAudioPlayerBackend() }
        )
        val settings = AppSettingsState(
            ttsEnabled = true,
            voiceGender = VoiceGender.FEMALE,
            targetLanguage = TargetLanguageOption.PERSIAN.id,
            ttsEngineMode = TtsEngineMode.STORY_VOICE_AI
        )

        val result = tts.speakSubtitle("ماموریت جدید آغاز شد.", settings, forceSpeak = true)
        assertTrue(result is TtsPlaybackResult.Failed)
        val err = tts.runtimeState.value.lastErrorFa.orEmpty()
        assertTrue("Expected non-empty Persian error message", err.isNotBlank())
        assertFalse("Error state must not leak HTML tags: $err", err.contains("<html", ignoreCase = true) || err.contains("DOCTYPE", ignoreCase = true))
        assertTrue("Expected 403 / VPN guidance in error: $err", err.contains("۴۰۳") || err.contains("VPN"))
        tts.release()
    }

    @Test
    fun ocrZoneVisualFingerprint_isStableForIdenticalBitmapsAndChangesOnPixelDiff() {
        val b1 = android.graphics.Bitmap.createBitmap(64, 32, android.graphics.Bitmap.Config.ARGB_8888)
        b1.eraseColor(android.graphics.Color.BLACK)
        val b2 = android.graphics.Bitmap.createBitmap(64, 32, android.graphics.Bitmap.Config.ARGB_8888)
        b2.eraseColor(android.graphics.Color.BLACK)

        val h1 = com.example.engine.OcrTextPipeline.computeZoneVisualFingerprint(b1)
        val h2 = com.example.engine.OcrTextPipeline.computeZoneVisualFingerprint(b2)
        assertEquals(h1, h2)

        b2.eraseColor(android.graphics.Color.WHITE)
        val h3 = com.example.engine.OcrTextPipeline.computeZoneVisualFingerprint(b2)
        assertTrue("Expected different visual fingerprint after pixel change", h1 != h3)

        b1.recycle()
        b2.recycle()
    }

    @Test
    fun storyProsodyAnalyzer_detectsLocalMoodsSkipsShortHudAndParsesCompactOnlineCue() {
        val urgent = com.example.engine.StoryProsodyAnalyzer.analyze("مراقب باش دشمن پشت سرت حمله کرد!")
        assertEquals(com.example.engine.SpeechMood.URGENT_ACTION, urgent.mood)
        assertTrue(urgent.rateMultiplier > 1.0f)
        assertTrue(com.example.engine.StoryProsodyAnalyzer.needsOnlineEmotionAnalysis("مراقب باش دشمن پشت سرت حمله کرد!"))

        val dramatic = com.example.engine.StoryProsodyAnalyzer.analyze("متاسفم... دیگر راه برگشتی نداریم")
        assertEquals(com.example.engine.SpeechMood.DRAMATIC_WHISPER, dramatic.mood)
        assertTrue(dramatic.rateMultiplier < 1.0f)

        val question = com.example.engine.StoryProsodyAnalyzer.analyze("کجا می‌روی فرمانده؟")
        assertEquals(com.example.engine.SpeechMood.QUESTION_MYSTERY, question.mood)

        val shortHud = com.example.engine.StoryProsodyAnalyzer.analyze("ذخیره شد")
        assertEquals(com.example.engine.SpeechMood.HUD_SHORT, shortHud.mood)
        assertFalse(com.example.engine.StoryProsodyAnalyzer.needsOnlineEmotionAnalysis("ذخیره شد"))

        val parsed = com.example.engine.StoryProsodyAnalyzer.parseCompactOnlineCue(
            "DRAMATIC|-0.09|0.88",
            "دیگر هیچ امیدی در این شهر تاریک باقی نمانده است"
        )
        assertTrue(parsed != null)
        assertEquals(com.example.engine.SpeechMood.DRAMATIC_WHISPER, parsed!!.mood)
        assertEquals(-0.09f, parsed.pitchOffset, 0.001f)
        assertEquals(0.88f, parsed.rateMultiplier, 0.001f)
        assertEquals("online_feel", parsed.sourceTag)
    }

    @Test
    fun offlineLocalAndHybridFeelModes_useLocalEngineWithMinimalBandwidthAndAutomaticCloudFallback() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val fakeCloudSynth = FakeStoryVoiceSynthesizer(shouldFail = true)
        val fakeLocal = FakeLocalTtsBackend()
        val emotionCalls = mutableListOf<String>()
        val fakeEmotionFetcher = object : com.example.engine.EmotionCueFetcher {
            override suspend fun fetchProsodyCue(text: String, localeTag: String): com.example.engine.SpeechProsodyPlan? {
                emotionCalls.add(text)
                return com.example.engine.SpeechProsodyPlan(
                    mood = com.example.engine.SpeechMood.DRAMATIC_WHISPER,
                    pitchOffset = -0.08f,
                    rateMultiplier = 0.90f,
                    enhancedText = text,
                    sourceTag = "online_feel"
                )
            }
        }

        val tts = PersianTtsManager(
            context = ctx,
            synthesizer = fakeCloudSynth,
            localBackend = fakeLocal,
            emotionCueFetcher = fakeEmotionFetcher,
            audioPlayerBackendFactory = { FakeAudioPlayerBackend() }
        )

        // 1. Default OFFLINE_LOCAL mode: zero cloud calls, zero emotion calls, instant local speak for Male & Female
        val offlineSettings = AppSettingsState(
            ttsEnabled = true,
            voiceGender = VoiceGender.FEMALE,
            targetLanguage = TargetLanguageOption.PERSIAN.id,
            ttsEngineMode = TtsEngineMode.OFFLINE_LOCAL
        )
        val t0 = System.currentTimeMillis()
        val offlineRes = tts.speakSubtitle("سلام فرمانده آماده حرکت به سمت پایگاه هستیم!", offlineSettings)
        val elapsedMs = System.currentTimeMillis() - t0
        assertTrue(offlineRes is TtsPlaybackResult.Spoken)
        assertEquals(TtsEngineMode.OFFLINE_LOCAL, (offlineRes as TtsPlaybackResult.Spoken).mode)
        assertTrue("Offline local enqueue should be near-instant (<150ms), took ${elapsedMs}ms", elapsedMs < 150L)
        assertEquals(0, emotionCalls.size)
        assertEquals(0, fakeCloudSynth.calls.size)
        delay(50)
        assertEquals(1, fakeLocal.spokenCalls.size)
        assertEquals(VoiceGender.FEMALE, fakeLocal.spokenCalls.last().gender)

        // 2. ONLINE_HYBRID_FEEL mode: skips online call for short HUD prompt, uses ~200B emotion cue for long dialogue
        val hybridSettings = offlineSettings.copy(
            voiceGender = VoiceGender.MALE,
            ttsEngineMode = TtsEngineMode.ONLINE_HYBRID_FEEL
        )
        val hudRes = tts.speakSubtitle("ذخیره شد", hybridSettings)
        assertTrue(hudRes is TtsPlaybackResult.Spoken)
        assertEquals(0, emotionCalls.size) // 0 bytes network for short HUD!

        val storyRes = tts.speakSubtitle("دیگر راهی برای فرار از این قلعه تاریک باقی نمانده است", hybridSettings)
        assertTrue(storyRes is TtsPlaybackResult.Spoken)
        assertEquals(TtsEngineMode.ONLINE_HYBRID_FEEL, (storyRes as TtsPlaybackResult.Spoken).mode)
        delay(80)
        assertEquals(1, emotionCalls.size) // Tiny online cue fetched for narrative line
        assertEquals("online_feel", fakeLocal.spokenCalls.last().prosody.sourceTag)

        // 3. STORY_VOICE_AI during live gameplay (forceSpeak = false) auto-falls back to ready local backend when cloud fails
        val cloudSettings = hybridSettings.copy(ttsEngineMode = TtsEngineMode.STORY_VOICE_AI)
        val liveFallback = tts.speakSubtitle("نیروهای دشمن در حال نزدیک شدن به دروازه هستند", cloudSettings, forceSpeak = false)
        assertTrue(liveFallback is TtsPlaybackResult.Spoken)
        assertEquals(TtsEngineMode.OFFLINE_LOCAL, (liveFallback as TtsPlaybackResult.Spoken).mode)
        assertTrue(tts.runtimeState.value.lastErrorFa.contains("موتور داخلی"))

        tts.release()
    }

    @Test
    fun sherpaOnnxOfflineTtsBackend_synthesizesPcmWavCachesPhrasesAndAppliesFormantSculpting() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val rootDir = java.io.File(ctx.cacheDir, "sherpa_backend_test_${System.nanoTime()}")
        val maleDir = java.io.File(rootDir, "male").apply { mkdirs() }
        val femaleDir = java.io.File(rootDir, "female").apply { mkdirs() }
        for (dir in listOf(maleDir, femaleDir)) {
            java.io.File(dir, "fa_IR-model.onnx").writeBytes(ByteArray(256) { 0x08 })
            java.io.File(dir, "tokens.txt").writeText("a 1\nb 2\nc 3\nd 4\ne 5\n")
            java.io.File(dir, "espeak-ng-data").apply {
                mkdirs()
                java.io.File(this, "phontab").writeBytes(ByteArray(32) { 1 })
            }
        }

        val recordedGenSpeeds = mutableListOf<Float>()
        val fakeFactory = object : com.example.engine.SherpaNativeTtsFactory {
            override fun create(files: com.example.engine.SherpaVoiceModelFiles): com.example.engine.SherpaNativeTtsHandle {
                return object : com.example.engine.SherpaNativeTtsHandle {
                    override fun generate(text: String, sid: Int, speed: Float): Pair<FloatArray, Int> {
                        recordedGenSpeeds.add(speed)
                        // Realistic 140Hz fundamental + 280Hz harmonic male voice-like waveform
                        val sr = 22_050
                        val samples = FloatArray(4000) { i ->
                            val t = i.toDouble() / sr
                            (0.45 * kotlin.math.sin(2.0 * kotlin.math.PI * 140.0 * t) +
                                0.25 * kotlin.math.sin(2.0 * kotlin.math.PI * 280.0 * t)).toFloat()
                        }
                        return samples to sr
                    }

                    override fun release() = Unit
                }
            }
        }
        val fakePlayer = FakeAudioPlayerBackend()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        val backend = com.example.engine.SherpaOnnxOfflineTtsBackend(
            voiceDirProvider = { g -> if (g == VoiceGender.MALE) maleDir else femaleDir },
            audioPlayerProvider = { fakePlayer },
            scope = scope,
            nativeFactory = fakeFactory
        )

        assertTrue(backend.status.value.isReady)
        assertTrue(backend.status.value.hasPersianVoice)
        assertEquals(2, backend.status.value.installedPersianVoicesCount)

        val prosody = com.example.engine.StoryProsodyAnalyzer.analyze("سلام فرمانده آماده حرکت هستم")
        val maleRes = backend.speak("سلام فرمانده آماده حرکت هستم", VoiceGender.MALE, 1.0f, "fa-IR", prosody, true)
        assertTrue(maleRes.isSuccess)
        assertEquals(1, recordedGenSpeeds.size)

        // Repeat same phrase with same voice -> hits WAV memory cache (no duplicate synthesis)
        val cachedRes = backend.speak("سلام فرمانده آماده حرکت هستم", VoiceGender.MALE, 1.0f, "fa-IR", prosody, true)
        assertTrue(cachedRes.isSuccess)
        assertEquals(1, recordedGenSpeeds.size)

        // Female voice generates slower via VITS duration predictor so cubic resampling shifts BOTH pitch & formants upward
        val femaleRes = backend.speak("سلام فرمانده آماده حرکت هستم", VoiceGender.FEMALE, 1.0f, "fa-IR", prosody, true)
        assertTrue(femaleRes.isSuccess)
        assertEquals(2, recordedGenSpeeds.size)
        assertTrue(
            "Expected female compensated VITS speed < male speed so resampling lifts formants cleanly, got $recordedGenSpeeds",
            recordedGenSpeeds[1] < recordedGenSpeeds[0]
        )
        // AudioTrack plays pure 1.0f pitch (bypassing Android Sonic artifacts)
        assertEquals(1.0f, fakePlayer.playedPitches.last(), 0.001f)

        backend.release()
        rootDir.deleteRecursively()
        Unit
    }

    @Test
    fun repetitionFilter_collapsesRepeatedWordsPhrasesClausesAndConsecutiveFrames() = runBlocking {
        // 1. 10x repeated exclamation with commas -> read ONLY once
        assertEquals(
            "آهای!",
            TtsTextCleanup.sanitizeForSpeech("آهای، آهای، آهای، آهای، آهای، آهای، آهای، آهای، آهای، آهای!")
        )

        // 2. 3x repeated sound effect with commas or spaces -> read ONLY once
        assertEquals("بنگ", TtsTextCleanup.sanitizeForSpeech("بنگ، بنگ، بنگ"))
        assertEquals("بنگ", TtsTextCleanup.sanitizeForSpeech("بنگ بنگ بنگ"))

        // 3. Repeated 2-word phrase -> read ONLY once
        assertEquals("زود باش!", TtsTextCleanup.sanitizeForSpeech("زود باش، زود باش، زود باش!"))
        assertEquals("بیا اینجا", TtsTextCleanup.sanitizeForSpeech("بیا اینجا بیا اینجا بیا اینجا"))

        // 4. Repeated full sentences -> read ONLY once
        assertEquals(
            "دشمن نزدیک است!",
            TtsTextCleanup.sanitizeForSpeech("دشمن نزدیک است! دشمن نزدیک است! دشمن نزدیک است!")
        )

        // 5. Cross-frame repetition suppression across consecutive speakSubtitle() calls
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val fakeLocal = FakeLocalTtsBackend()
        val tts = PersianTtsManager(
            context = ctx,
            synthesizer = FakeStoryVoiceSynthesizer(shouldFail = true),
            localBackend = fakeLocal,
            audioPlayerBackendFactory = { FakeAudioPlayerBackend() }
        )
        val settings = AppSettingsState(
            ttsEnabled = true,
            voiceGender = VoiceGender.FEMALE,
            targetLanguage = TargetLanguageOption.PERSIAN.id,
            ttsEngineMode = TtsEngineMode.OFFLINE_LOCAL
        )

        val firstHey = tts.speakSubtitle("آهای، آهای، آهای!", settings)
        assertTrue(firstHey is TtsPlaybackResult.Spoken)
        assertEquals("آهای!", (firstHey as TtsPlaybackResult.Spoken).spokenText)

        // Next 4 frames repeating "آهای" with varying punctuation -> all skipped
        assertTrue(tts.speakSubtitle("آهای!", settings) is TtsPlaybackResult.Skipped)
        assertTrue(tts.speakSubtitle("آهای", settings) is TtsPlaybackResult.Skipped)
        assertTrue(tts.speakSubtitle("آهای...", settings) is TtsPlaybackResult.Skipped)
        assertTrue(tts.speakSubtitle("آهای، آهای", settings) is TtsPlaybackResult.Skipped)

        // Next frame has previously spoken "آهای!" followed by a fresh sentence -> speaks ONLY the fresh sentence!
        val mixed = tts.speakSubtitle("آهای! دشمن پشت دروازه است.", settings)
        assertTrue(mixed is TtsPlaybackResult.Spoken)
        assertEquals("دشمن پشت دروازه است.", (mixed as TtsPlaybackResult.Spoken).spokenText)

        // Repeated "بنگ" across frames -> spoken ONLY once
        val firstBang = tts.speakSubtitle("بنگ، بنگ، بنگ", settings)
        assertTrue(firstBang is TtsPlaybackResult.Spoken)
        assertEquals("بنگ", (firstBang as TtsPlaybackResult.Spoken).spokenText)
        assertTrue(tts.speakSubtitle("بنگ!", settings) is TtsPlaybackResult.Skipped)
        assertTrue(tts.speakSubtitle("بنگ بنگ", settings) is TtsPlaybackResult.Skipped)

        tts.release()
    }

    @Test
    fun voiceAudioSculptor_liftsFemaleSpectralRegisterAndHandlesEdgeCasesSafely() {
        val sr = 22_050
        val raw = FloatArray(4410) { i ->
            val t = i.toDouble() / sr
            (0.4f * kotlin.math.sin(2.0 * kotlin.math.PI * 135.0 * t).toFloat() +
                0.2f * kotlin.math.sin(2.0 * kotlin.math.PI * 270.0 * t).toFloat())
        }

        val maleRatio = com.example.engine.VoiceAudioSculptor.computeFormantShiftRatio(
            VoiceGender.MALE, VoiceGender.MALE, 0f
        )
        val femaleFallbackRatio = com.example.engine.VoiceAudioSculptor.computeFormantShiftRatio(
            VoiceGender.FEMALE, VoiceGender.FEMALE, 0f, isNativeFemaleModel = false
        )
        val nativeFemaleRatio = com.example.engine.VoiceAudioSculptor.computeFormantShiftRatio(
            VoiceGender.FEMALE, VoiceGender.FEMALE, 0f, isNativeFemaleModel = true
        )
        assertTrue(
            "Fallback female ratio ($femaleFallbackRatio) must lift cleanly without chipmunk screech (1.13..1.24)",
            femaleFallbackRatio in 1.13f..1.24f && femaleFallbackRatio > maleRatio
        )
        assertEquals(1.00f, nativeFemaleRatio, 0.01f)

        val maleOut = com.example.engine.VoiceAudioSculptor.sculptSamples(raw, sr, VoiceGender.MALE, maleRatio)
        val femaleOut = com.example.engine.VoiceAudioSculptor.sculptSamples(raw, sr, VoiceGender.FEMALE, femaleFallbackRatio)

        assertTrue(com.example.engine.VoiceAudioSculptor.hasAudibleSignal(maleOut))
        assertTrue(com.example.engine.VoiceAudioSculptor.hasAudibleSignal(femaleOut))
        assertTrue(femaleOut.all { it.isFinite() && it in -1.0f..1.0f })
        assertTrue(maleOut.all { it.isFinite() && it in -1.0f..1.0f })

        // Verify higher zero-crossing rate (warmer natural female register) for female fallback output
        fun zeroCrossingRate(arr: FloatArray): Double {
            var crossings = 0
            for (i in 1 until arr.size) {
                if ((arr[i - 1] < 0f && arr[i] >= 0f) || (arr[i - 1] >= 0f && arr[i] < 0f)) crossings++
            }
            return crossings.toDouble() / arr.size.coerceAtLeast(1)
        }
        assertTrue(
            "Expected female zero-crossing rate > male",
            zeroCrossingRate(femaleOut) > zeroCrossingRate(maleOut) * 1.08
        )

        // Edge cases: empty / all-NaN / all-zero never crash
        assertFalse(com.example.engine.VoiceAudioSculptor.hasAudibleSignal(FloatArray(0)))
        assertFalse(com.example.engine.VoiceAudioSculptor.hasAudibleSignal(FloatArray(64) { Float.NaN }))
        assertFalse(com.example.engine.VoiceAudioSculptor.hasAudibleSignal(FloatArray(64) { 0f }))
    }

    @Test
    fun sherpaOnnxRuntimeErrors_neverCrashTriggerFallbackAndPublishDismissibleUiAlert() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()

        // 1. Offline backend throws UnsatisfiedLinkError -> never crashes, auto-falls back to cloud synthesizer + emits UI notice
        val crashingLocalBackend = object : com.example.engine.LocalTtsBackend {
            override val status = kotlinx.coroutines.flow.MutableStateFlow(
                com.example.engine.LocalTtsStatus(isReady = true, hasPersianVoice = true, installedPersianVoicesCount = 1)
            )
            override fun warmUp() = Unit
            override suspend fun speak(
                text: String,
                gender: VoiceGender,
                baseSpeed: Float,
                localeTag: String,
                prosody: com.example.engine.SpeechProsodyPlan,
                flushQueue: Boolean
            ): Result<Unit> {
                throw UnsatisfiedLinkError("Simulated missing native sherpa symbol")
            }
            override fun stop() = Unit
            override fun release() = Unit
        }

        val workingCloudSynth = FakeStoryVoiceSynthesizer(shouldFail = false)
        val fakePlayer = FakeAudioPlayerBackend()
        val ttsWithCloudFallback = PersianTtsManager(
            context = ctx,
            synthesizer = workingCloudSynth,
            localBackend = crashingLocalBackend,
            audioPlayerBackendFactory = { fakePlayer }
        )
        val offlineSettings = AppSettingsState(
            ttsEnabled = true,
            voiceGender = VoiceGender.FEMALE,
            targetLanguage = TargetLanguageOption.PERSIAN.id,
            ttsEngineMode = TtsEngineMode.OFFLINE_LOCAL
        )

        val fallbackRes = ttsWithCloudFallback.speakSubtitle("دشمن در حال پیشروی است!", offlineSettings, forceSpeak = true)
        assertTrue("Expected graceful fallback Spoken result, got $fallbackRes", fallbackRes is TtsPlaybackResult.Spoken)
        assertEquals(1, workingCloudSynth.calls.size)
        assertEquals(1, fakePlayer.playedWavSizes.size)
        assertTrue("Expected fallback UI notice", ttsWithCloudFallback.runtimeState.value.lastErrorFa.contains("پشتیبان ابری"))
        assertTrue(ttsWithCloudFallback.runtimeState.value.lastNoticeIsFallback)

        // Dismiss UI alert cleanly
        ttsWithCloudFallback.dismissTtsError()
        assertEquals("", ttsWithCloudFallback.runtimeState.value.lastErrorFa)
        assertFalse(ttsWithCloudFallback.runtimeState.value.lastNoticeIsFallback)
        ttsWithCloudFallback.release()

        // 2. BOTH offline AND cloud fail -> NEVER crashes, returns Failed, shows red error alert in UI state
        val ttsBothFail = PersianTtsManager(
            context = ctx,
            synthesizer = FakeStoryVoiceSynthesizer(shouldFail = true),
            localBackend = crashingLocalBackend,
            audioPlayerBackendFactory = { FakeAudioPlayerBackend() }
        )
        val failedRes = ttsBothFail.speakSubtitle("سلام فرمانده آماده نبرد هستی؟", offlineSettings, forceSpeak = true)
        assertTrue("Expected graceful Failed result instead of crash, got $failedRes", failedRes is TtsPlaybackResult.Failed)
        assertTrue(ttsBothFail.runtimeState.value.lastErrorFa.contains("خطای موتور صوتی آفلاین"))
        assertFalse(ttsBothFail.runtimeState.value.lastNoticeIsFallback)
        assertFalse(ttsBothFail.runtimeState.value.isSpeaking)
        assertFalse(ttsBothFail.runtimeState.value.isSynthesizing)
        ttsBothFail.release()
    }

    @Test
    fun persianTranslation_neverLeaksEnglishOutputAndTransliteratesHudAndGameNames() = runBlocking {
        // Pure untranslated English input in post-processor for Persian target -> must return empty (never English or word-salad!)
        assertEquals("", TranslationEngineManager.postProcessTranslatedSubtitle("Press X to continue", "Persian"))
        assertEquals("", TranslationEngineManager.postProcessTranslatedSubtitle("Loading...", "Persian"))
        assertEquals("", TranslationEngineManager.postProcessTranslatedSubtitle("Completely untranslated sentence", "Persian"))

        // Mixed game names + HUD words + Persian -> pure Persian with zero Latin letters
        val cleaned = TranslationEngineManager.postProcessTranslatedSubtitle(
            "Kratos HP 100 آماده نبرد با Boss شو!",
            "Persian"
        )
        assertFalse("Output must not contain any Latin letters: $cleaned", cleaned.any { it in 'A'..'Z' || it in 'a'..'z' })
        assertTrue("Expected کریتوس in output: $cleaned", cleaned.contains("کریتوس"))
        assertTrue("Expected سلامتی in output: $cleaned", cleaned.contains("سلامتی"))
        assertTrue("Expected باس in output: $cleaned", cleaned.contains("باس"))

        // Offline pack mode on untranslatable English must return Error, NEVER raw English Success
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val manager = TranslationEngineManager(ctx)
        val res = manager.translate(
            sourceText = "Completely obscure untranslatable dialogue sentence xyz",
            settings = AppSettingsState(
                translationEngine = com.example.model.TranslationEngineType.OFFLINE_PACK,
                targetLanguage = TargetLanguageOption.PERSIAN.id
            ),
            customGlossary = emptyList()
        )
        assertTrue("Expected Error instead of English leak, got $res", res is com.example.engine.TranslationResult.Error)
    }

    @Test
    fun legacyNonIranianGyroPack_isFlaggedCorruptAndBypassedForAuthenticIranianVoice() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val tts = PersianTtsManager(ctx)
        tts.deleteVoicePack(VoiceGender.FEMALE)
        val femaleDir = tts.genderDir(VoiceGender.FEMALE).apply { mkdirs() }
        java.io.File(femaleDir, "fa_IR-gyro-medium.onnx").writeBytes(ByteArray(256) { 0x08 })
        java.io.File(femaleDir, "tokens.txt").writeText("a 1\nb 2\nc 3\nd 4\ne 5\n")
        java.io.File(femaleDir, "espeak-ng-data").apply {
            mkdirs()
            java.io.File(this, "phontab").writeBytes(ByteArray(32) { 1 })
        }

        val state = tts.refreshPackState(VoiceGender.FEMALE)
        assertEquals(VoicePackStatus.CORRUPT, state.status)
        assertTrue("Expected Iranian accent replacement notice, got: ${state.messageFa}", state.messageFa.contains("ایرانی"))

        // Also verify SherpaOnnxOfflineTtsBackend bypasses gyro directory and falls back to Iranian amir directory
        val rootDir = java.io.File(ctx.cacheDir, "sherpa_gyro_bypass_${System.nanoTime()}")
        val maleDir = java.io.File(rootDir, "male").apply { mkdirs() }
        val legacyFemaleDir = java.io.File(rootDir, "female").apply { mkdirs() }
        java.io.File(maleDir, "fa_IR-amir-medium.onnx").writeBytes(ByteArray(256) { 0x08 })
        java.io.File(maleDir, "tokens.txt").writeText("a 1\nb 2\nc 3\nd 4\ne 5\n")
        java.io.File(maleDir, "espeak-ng-data").apply {
            mkdirs()
            java.io.File(this, "phontab").writeBytes(ByteArray(32) { 1 })
        }
        java.io.File(legacyFemaleDir, "fa_IR-gyro-medium.onnx").writeBytes(ByteArray(256) { 0x08 })
        java.io.File(legacyFemaleDir, "tokens.txt").writeText("a 1\nb 2\nc 3\nd 4\ne 5\n")
        java.io.File(legacyFemaleDir, "espeak-ng-data").apply {
            mkdirs()
            java.io.File(this, "phontab").writeBytes(ByteArray(32) { 1 })
        }

        val loadedModelNames = mutableListOf<String>()
        val fakeFactory = object : com.example.engine.SherpaNativeTtsFactory {
            override fun create(files: com.example.engine.SherpaVoiceModelFiles): com.example.engine.SherpaNativeTtsHandle {
                loadedModelNames.add(files.onnxFile.name)
                return object : com.example.engine.SherpaNativeTtsHandle {
                    override fun generate(text: String, sid: Int, speed: Float): Pair<FloatArray, Int> {
                        val sr = 22_050
                        val samples = FloatArray(3000) { i ->
                            (0.45 * kotlin.math.sin(2.0 * kotlin.math.PI * 150.0 * i / sr)).toFloat()
                        }
                        return samples to sr
                    }
                    override fun release() = Unit
                }
            }
        }
        val fakePlayer = FakeAudioPlayerBackend()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        val backend = com.example.engine.SherpaOnnxOfflineTtsBackend(
            voiceDirProvider = { g -> if (g == VoiceGender.MALE) maleDir else legacyFemaleDir },
            audioPlayerProvider = { fakePlayer },
            scope = scope,
            nativeFactory = fakeFactory
        )

        val prosody = com.example.engine.StoryProsodyAnalyzer.analyze("سلام فرمانده آماده شروع مأموریت هستی؟")
        val speakRes = backend.speak("سلام فرمانده آماده شروع مأموریت هستی؟", VoiceGender.FEMALE, 1.0f, "fa-IR", prosody, true)
        assertTrue("Expected female playback via Iranian fallback model to succeed: ${speakRes.exceptionOrNull()}", speakRes.isSuccess)
        assertEquals(listOf("fa_IR-amir-medium.onnx"), loadedModelNames)

        backend.release()
        rootDir.deleteRecursively()
        tts.deleteVoicePack(VoiceGender.FEMALE)
        tts.release()
    }

    @Test
    fun `crashing mana pack and native sentinel lock are quarantined and auto deleted without calling native factory`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val loadedModels = java.util.concurrent.CopyOnWriteArrayList<String>()
        val testScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
        val tts = PersianTtsManager(ctx)
        val femaleDir = tts.genderDir(VoiceGender.FEMALE)
        val maleDir = tts.genderDir(VoiceGender.MALE)
        femaleDir.deleteRecursively()
        maleDir.deleteRecursively()

        try {
            // Seed a valid male amir pack and a poisoned female mana pack (mirrors Poco X3 GT logcat)
            val maleRoot = java.io.File(maleDir, "vits-piper-fa_IR-amir-medium").apply { mkdirs() }
            val maleOnnx = java.io.File(maleRoot, "fa_IR-amir-medium.onnx").apply { writeBytes(ByteArray(256) { 0x08 }) }
            val maleTokens = java.io.File(maleRoot, "tokens.txt").apply {
                writeText("a 1\nb 2\nc 3\nd 4\ne 5\nf 6\n")
            }
            val maleEspeak = java.io.File(maleRoot, "espeak-ng-data").apply { mkdirs() }
            java.io.File(maleEspeak, "phontab").writeBytes(ByteArray(64) { 0x11 })

            val femaleRoot = java.io.File(femaleDir, "vits-piper-fa_IR-ganji_adabi-medium").apply { mkdirs() }
            val manaOnnx = java.io.File(femaleRoot, "fa_IR-mana-medium.onnx").apply { writeBytes(ByteArray(256) { 0x08 }) }
            val manaTokens = java.io.File(femaleRoot, "tokens.txt").apply {
                writeText("a 1\nb 2\nc 3\nd 4\ne 5\nf 6\n")
            }
            val femaleEspeak = java.io.File(femaleRoot, "espeak-ng-data").apply { mkdirs() }
            java.io.File(femaleEspeak, "phontab").writeBytes(ByteArray(64) { 0x11 })

            val manaModelFiles = com.example.engine.SherpaVoiceModelFiles(manaOnnx, manaTokens, femaleEspeak)
            assertTrue(com.example.engine.SherpaOnnxArchiveExtractor.isIncompatibleCrashingPack(manaModelFiles))
            assertFalse(com.example.engine.SherpaOnnxOfflineTtsBackend.isNativeFemaleCheckpoint(manaModelFiles))

            // DefaultSherpaNativeTtsFactory must reject mana ONNX before calling JNI
            val factoryReject = runCatching {
                com.example.engine.DefaultSherpaNativeTtsFactory.create(manaModelFiles)
            }
            assertTrue(factoryReject.isFailure)

            // DefaultSherpaNativeTtsFactory must reject active native crash sentinel lock
            val maleModelFiles = com.example.engine.SherpaVoiceModelFiles(maleOnnx, maleTokens, maleEspeak)
            val sentinel = com.example.engine.SherpaOnnxArchiveExtractor.nativeCrashSentinelFile(maleOnnx)
            sentinel.writeText("123456")
            assertTrue(com.example.engine.SherpaOnnxArchiveExtractor.hasNativeCrashSentinel(maleModelFiles))
            val sentinelReject = runCatching {
                com.example.engine.DefaultSherpaNativeTtsFactory.create(maleModelFiles)
            }
            assertTrue(sentinelReject.isFailure)
            sentinel.delete()

            // DefaultSherpaNativeTtsFactory must reject malformed tokens.txt
            val badTokensFile = java.io.File(maleRoot, "tokens_bad.txt").apply { writeText("not_valid_tokens_content_here") }
            assertFalse(com.example.engine.SherpaOnnxArchiveExtractor.hasValidTokensFormat(badTokensFile))

            // Backend warmUp() with null must NOT eagerly load either model; warmUp(MALE) loads only MALE
            val backend = com.example.engine.SherpaOnnxOfflineTtsBackend(
                voiceDirProvider = { if (it == VoiceGender.MALE) maleDir else femaleDir },
                audioPlayerProvider = { FakeAudioPlayerBackend() },
                scope = testScope,
                nativeFactory = com.example.engine.SherpaNativeTtsFactory { files ->
                    loadedModels.add(files.onnxFile.name)
                    object : com.example.engine.SherpaNativeTtsHandle {
                        override fun generate(text: String, sid: Int, speed: Float): Pair<FloatArray, Int> =
                            FloatArray(800) { 0.25f } to 22050
                        override fun release() = Unit
                    }
                }
            )
            backend.warmUp()
            kotlinx.coroutines.delay(120L)
            assertTrue("warmUp() without target must not preload native models", loadedModels.isEmpty())

            backend.warmUp(VoiceGender.MALE)
            kotlinx.coroutines.delay(200L)
            assertEquals(listOf("fa_IR-amir-medium.onnx"), loadedModels)

            // PersianTtsManager.refreshPackState(FEMALE) must auto-delete the poisoned mana directory
            val femaleState = tts.refreshPackState(VoiceGender.FEMALE)
            assertEquals(VoicePackStatus.CORRUPT, femaleState.status)
            assertFalse("Poisoned mana directory should be auto-removed", femaleDir.exists())
            assertTrue("Valid male directory must remain untouched", maleOnnx.exists())
            assertEquals(VoicePackStatus.READY, tts.refreshPackState(VoiceGender.MALE).status)
        } finally {
            testScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            tts.deleteVoicePack(VoiceGender.MALE)
            tts.deleteVoicePack(VoiceGender.FEMALE)
            tts.release()
        }
    }

    private fun createTestTarBz2(dest: java.io.File, entries: Map<String, ByteArray>) {
        java.io.FileOutputStream(dest).use { fos ->
            org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream(fos).use { bzOut ->
                org.apache.commons.compress.archivers.tar.TarArchiveOutputStream(bzOut).use { tarOut ->
                    tarOut.setLongFileMode(org.apache.commons.compress.archivers.tar.TarArchiveOutputStream.LONGFILE_POSIX)
                    entries.forEach { (name, bytes) ->
                        val entry = org.apache.commons.compress.archivers.tar.TarArchiveEntry(name)
                        entry.size = bytes.size.toLong()
                        tarOut.putArchiveEntry(entry)
                        tarOut.write(bytes)
                        tarOut.closeArchiveEntry()
                    }
                    tarOut.finish()
                }
            }
        }
    }

    private class FakeLocalTtsBackend : com.example.engine.LocalTtsBackend {
        data class LocalCall(
            val text: String,
            val gender: VoiceGender,
            val speed: Float,
            val localeTag: String,
            val prosody: com.example.engine.SpeechProsodyPlan
        )

        override val status = kotlinx.coroutines.flow.MutableStateFlow(
            com.example.engine.LocalTtsStatus(
                isReady = true,
                hasPersianVoice = true,
                installedPersianVoicesCount = 2,
                hasDistinctMaleAndFemale = true,
                activeVoiceSummaryFa = "موتور داخلی آزمایشی آماده"
            )
        )
        val spokenCalls = java.util.concurrent.CopyOnWriteArrayList<LocalCall>()
        var stopCalls = 0

        override fun warmUp() = Unit

        override suspend fun speak(
            text: String,
            gender: VoiceGender,
            baseSpeed: Float,
            localeTag: String,
            prosody: com.example.engine.SpeechProsodyPlan,
            flushQueue: Boolean
        ): Result<Unit> {
            spokenCalls.add(LocalCall(text, gender, baseSpeed, localeTag, prosody))
            return Result.success(Unit)
        }

        override fun stop() {
            stopCalls += 1
        }

        override fun release() = Unit
    }

    private class FakeStoryVoiceSynthesizer(
        private val shouldFail: Boolean = false
    ) : StoryVoiceSynthesizer {
        data class Call(val text: String, val gender: VoiceGender, val speed: Float, val localeTag: String)

        val calls = mutableListOf<Call>()

        override suspend fun synthesizeStorySpeech(
            text: String,
            gender: VoiceGender,
            speed: Float,
            localeTag: String,
            actingDirection: com.example.engine.VoiceActingDirection?
        ): SynthesizedAudio {
            if (shouldFail) {
                throw IllegalStateException("خطای آزمایشی اتصال به سرویس")
            }
            calls.add(Call(text, gender, speed, localeTag))
            return SynthesizedAudio(
                pcmBytes = ByteArray(1600) { (it % 64).toByte() },
                sampleRateHz = 24_000,
                mimeType = "audio/pcm"
            )
        }
    }

    private class FakeAudioPlayerBackend : AudioPlayerBackend {
        @Volatile
        var holdPlayback: Boolean = false
        var stopCalls: Int = 0
        val playedWavSizes = mutableListOf<Int>()
        val playedPitches = mutableListOf<Float>()
        @Volatile
        private var blocker: CompletableDeferred<Unit>? = null

        override suspend fun playWav(wavBytes: ByteArray, speed: Float, pitch: Float) {
            playedWavSizes.add(wavBytes.size)
            playedPitches.add(pitch)
            assertTrue(wavBytes.size > 44)
            assertEquals('R'.code.toByte(), wavBytes[0])
            if (holdPlayback) {
                val d = CompletableDeferred<Unit>()
                blocker = d
                d.await()
            }
        }

        override fun stopActive() {
            stopCalls += 1
            blocker?.complete(Unit)
            blocker = null
        }
    }
}
