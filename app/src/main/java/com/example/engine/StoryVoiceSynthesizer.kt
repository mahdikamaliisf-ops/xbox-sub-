package com.example.engine

import android.util.Log
import com.example.model.VoiceGender
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.generationConfig
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout

data class SynthesizedAudioChunk(
    val pcmBytes: ByteArray,
    val sampleRateHz: Int = SynthesizedAudio.DEFAULT_SAMPLE_RATE_HZ,
    val mimeType: String = "audio/pcm"
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SynthesizedAudioChunk) return false
        return sampleRateHz == other.sampleRateHz &&
            mimeType == other.mimeType &&
            pcmBytes.contentEquals(other.pcmBytes)
    }

    override fun hashCode(): Int {
        var result = pcmBytes.contentHashCode()
        result = 31 * result + sampleRateHz
        result = 31 * result + mimeType.hashCode()
        return result
    }
}

data class SynthesizedAudio(
    val pcmBytes: ByteArray,
    val sampleRateHz: Int = DEFAULT_SAMPLE_RATE_HZ,
    val mimeType: String = "audio/pcm"
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SynthesizedAudio) return false
        return sampleRateHz == other.sampleRateHz &&
            mimeType == other.mimeType &&
            pcmBytes.contentEquals(other.pcmBytes)
    }

    override fun hashCode(): Int {
        var result = pcmBytes.contentHashCode()
        result = 31 * result + sampleRateHz
        result = 31 * result + mimeType.hashCode()
        return result
    }

    companion object {
        const val DEFAULT_SAMPLE_RATE_HZ = 24_000
    }
}

interface StoryVoiceSynthesizer {
    suspend fun synthesizeStorySpeech(
        text: String,
        gender: VoiceGender,
        speed: Float,
        localeTag: String,
        actingDirection: VoiceActingDirection? = null
    ): SynthesizedAudio

    fun streamStorySpeech(
        text: String,
        gender: VoiceGender,
        speed: Float,
        localeTag: String,
        actingDirection: VoiceActingDirection? = null
    ): Flow<SynthesizedAudioChunk> = flow {
        val full = synthesizeStorySpeech(text, gender, speed, localeTag, actingDirection)
        emit(
            SynthesizedAudioChunk(
                pcmBytes = full.pcmBytes,
                sampleRateHz = full.sampleRateHz,
                mimeType = full.mimeType
            )
        )
    }

    fun warmUp(gender: VoiceGender) = Unit
}

/**
 * Generates expressive, cinematic storytelling narration via Firebase AI Logic
 * using Gemini 3.1 Flash TTS.
 *
 * Uses fast chunked streaming when supported by the active network/endpoint, and automatically
 * switches to unary `generateContent` if SSE streaming fails or returns an HTML/proxy error
 * so both Male and Female voices remain reliable without long retry stalls.
 */
@OptIn(PublicPreviewAPI::class)
class FirebaseStoryVoiceSynthesizer : StoryVoiceSynthesizer {

    private val cachedModels = ConcurrentHashMap<String, GenerativeModel>()

    @Volatile
    private var preferUnaryMode: Boolean = false

    private fun getOrCreateModel(voiceName: String): GenerativeModel {
        return cachedModels.getOrPut(voiceName) {
            val config = generationConfig {
                responseModalities = listOf(ResponseModality.AUDIO)
                speechConfig = SpeechConfig(voice = Voice(voiceName))
            }
            Firebase.ai(backend = GenerativeBackend.googleAI())
                .generativeModel(
                    modelName = MODEL_NAME,
                    generationConfig = config
                )
        }
    }

    override fun warmUp(gender: VoiceGender) {
        runCatching { getOrCreateModel(gender.geminiVoiceName) }
    }

    override fun streamStorySpeech(
        text: String,
        gender: VoiceGender,
        speed: Float,
        localeTag: String,
        actingDirection: VoiceActingDirection?
    ): Flow<SynthesizedAudioChunk> = flow {
        val effectiveDirection = actingDirection ?: SpeakerVoiceDirector.direct(
            rawSubtitle = text,
            defaultGender = gender,
            autoCharacterVoice = false
        )
        val prompt = buildStoryPrompt(effectiveDirection, speed, localeTag)
        var lastError: Throwable? = null
        var emittedAnyGlobal = false

        // Limit to at most 2 voices per character/gender (primary + 1 backup) so failures never stall
        val voicesToTry = buildList {
            add(effectiveDirection.preferredGeminiVoice)
            addAll(effectiveDirection.fallbackGeminiVoices)
            addAll(gender.candidateVoiceNames)
        }.distinct().take(2)

        for (voiceName in voicesToTry) {
            val model = getOrCreateModel(voiceName)
            var emittedForVoice = false
            var streamErr: Throwable? = null

            // 1. Try low-latency streaming first unless this session already saw streaming fail
            if (!preferUnaryMode) {
                try {
                    withTimeout(STREAM_ATTEMPT_TIMEOUT_MS) {
                        model.generateContentStream(prompt).collect { chunk ->
                            val parts = extractAudioParts(chunk.candidates)
                            for (part in parts) {
                                val raw = part.inlineData
                                if (raw.isNotEmpty()) {
                                    emittedForVoice = true
                                    emittedAnyGlobal = true
                                    emit(
                                        SynthesizedAudioChunk(
                                            pcmBytes = raw,
                                            sampleRateHz = parseSampleRateHz(part.mimeType),
                                            mimeType = part.mimeType
                                        )
                                    )
                                }
                            }
                        }
                    }
                } catch (ce: CancellationException) {
                    if (ce is TimeoutCancellationException) {
                        streamErr = ce
                        lastError = ce
                        Log.w(TAG, "Stream TTS timed out for $voiceName; switching to unary generateContent")
                    } else {
                        throw ce
                    }
                } catch (t: Throwable) {
                    streamErr = t
                    lastError = t
                    Log.w(TAG, "Stream TTS failed for $voiceName: ${t.javaClass.simpleName}")
                    if (emittedForVoice) {
                        return@flow
                    }
                    if (shouldDisableStreamingAfterError(t)) {
                        preferUnaryMode = true
                    }
                }

                if (emittedForVoice) {
                    return@flow
                }
            }

            // 2. Reliable unary generateContent path (worked cleanly for storytelling PCM synthesis)
            var unaryErr: Throwable? = null
            try {
                val unaryResponse = withTimeout(UNARY_ATTEMPT_TIMEOUT_MS) {
                    model.generateContent(prompt)
                }
                val parts = extractAudioParts(unaryResponse.candidates)
                for (part in parts) {
                    val raw = part.inlineData
                    if (raw.isNotEmpty()) {
                        emittedForVoice = true
                        emittedAnyGlobal = true
                        emit(
                            SynthesizedAudioChunk(
                                pcmBytes = raw,
                                sampleRateHz = parseSampleRateHz(part.mimeType),
                                mimeType = part.mimeType
                            )
                        )
                    }
                }
            } catch (ce: CancellationException) {
                if (ce is TimeoutCancellationException) {
                    unaryErr = ce
                    lastError = ce
                    Log.w(TAG, "Unary TTS timed out for $voiceName")
                } else {
                    throw ce
                }
            } catch (t: Throwable) {
                unaryErr = t
                lastError = t
                Log.e(TAG, "Unary TTS failed for $voiceName", t)
            }

            if (emittedForVoice) {
                return@flow
            }

            // If the unary call itself hit a global transport / HTML / auth / quota error,
            // trying another voice name won't help — fail fast with a clean user-facing error.
            val authoritativeError = unaryErr ?: streamErr
            if (authoritativeError != null && isGlobalTransportOrAuthError(authoritativeError)) {
                throw IllegalStateException(formatUserFriendlyErrorFa(authoritativeError), authoritativeError)
            }
        }

        if (!emittedAnyGlobal) {
            throw IllegalStateException(
                formatUserFriendlyErrorFa(lastError),
                lastError
            )
        }
    }

    override suspend fun synthesizeStorySpeech(
        text: String,
        gender: VoiceGender,
        speed: Float,
        localeTag: String,
        actingDirection: VoiceActingDirection?
    ): SynthesizedAudio {
        val out = ByteArrayOutputStream()
        var sampleRate = SynthesizedAudio.DEFAULT_SAMPLE_RATE_HZ
        var mimeType = "audio/pcm"
        streamStorySpeech(text, gender, speed, localeTag, actingDirection).collect { chunk ->
            sampleRate = chunk.sampleRateHz
            mimeType = chunk.mimeType
            out.write(chunk.pcmBytes)
        }
        val mergedPcm = out.toByteArray()
        if (mergedPcm.isEmpty()) {
            throw IllegalStateException("داده صوتی تولیدشده خالی است.")
        }
        return SynthesizedAudio(
            pcmBytes = mergedPcm,
            sampleRateHz = sampleRate,
            mimeType = mimeType
        )
    }

    private fun extractAudioParts(
        candidates: List<com.google.firebase.ai.type.Candidate>
    ): List<InlineDataPart> {
        if (candidates.isEmpty()) return emptyList()
        val found = mutableListOf<InlineDataPart>()
        for (candidate in candidates) {
            for (part in candidate.content.parts) {
                if (part is InlineDataPart && part.inlineData.isNotEmpty()) {
                    found.add(part)
                }
            }
        }
        return found
    }

    companion object {
        private const val TAG = "StoryVoiceSynth"
        const val MODEL_NAME = "gemini-3.1-flash-tts-preview"
        private const val STREAM_ATTEMPT_TIMEOUT_MS = 4_500L
        private const val UNARY_ATTEMPT_TIMEOUT_MS = 18_000L

        private val HTML_TAG_STRIP_REGEX = Regex("<[^>]+>")
        private val HTML_TITLE_REGEX = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val HTTP_CODE_REGEX = Regex("\\b(400|401|403|404|408|429|500|502|503|504)\\b")

        private fun buildStoryPrompt(
            direction: VoiceActingDirection,
            speed: Float,
            localeTag: String
        ): String {
            val paceHint = when {
                speed <= 0.82f -> "Pace: slightly slow, deliberate, and dramatic."
                speed >= 1.25f -> "Pace: brisk and energetic while staying completely natural."
                else -> "Pace: natural cinematic dubbing cadence."
            }
            return SpeakerVoiceDirector.buildGeminiDubbingPrompt(direction, localeTag) + "\n$paceHint"
        }

        fun shouldDisableStreamingAfterError(t: Throwable): Boolean {
            val msg = t.message.orEmpty().lowercase(Locale.US)
            return msg.contains("<!doctype") ||
                msg.contains("<html") ||
                msg.contains("404") ||
                msg.contains("400") ||
                msg.contains("unimplemented") ||
                msg.contains("not supported") ||
                msg.contains("stream")
        }

        fun isGlobalTransportOrAuthError(t: Throwable): Boolean {
            if (t is UnknownHostException || t is ConnectException || t is SocketTimeoutException) {
                return true
            }
            val cause = t.cause
            if (cause is UnknownHostException || cause is ConnectException || cause is SocketTimeoutException) {
                return true
            }
            val msg = t.message.orEmpty().lowercase(Locale.US)
            return msg.contains("<!doctype") ||
                msg.contains("<html") ||
                msg.contains("app check") ||
                msg.contains("appcheck") ||
                msg.contains("attestation") ||
                msg.contains("403") ||
                msg.contains("401") ||
                msg.contains("429") ||
                msg.contains("502") ||
                msg.contains("503") ||
                msg.contains("quota") ||
                msg.contains("resource_exhausted") ||
                msg.contains("unable to resolve host") ||
                msg.contains("failed to connect") ||
                msg.contains("network is unreachable")
        }

        /**
         * Converts raw Firebase/HTTP/HTML exceptions into a clean, concise single-line Persian error
         * so raw `<!DOCTYPE html>` error pages are never dumped into the user interface.
         */
        fun formatUserFriendlyErrorFa(throwable: Throwable?): String {
            if (throwable == null) {
                return "پاسخ صوتی از سرویس گوینده داستانی دریافت نشد."
            }
            if (throwable is TimeoutCancellationException || throwable is SocketTimeoutException) {
                return "زمان انتظار برای دریافت صدای داستانی به پایان رسید؛ اتصال اینترنت یا فیلترشکن را بررسی کنید."
            }
            if (throwable is UnknownHostException || throwable.cause is UnknownHostException ||
                throwable is ConnectException || throwable.cause is ConnectException
            ) {
                return "اتصال به سرور گوینده داستانی برقرار نشد؛ اینترنت یا فیلترشکن دستگاه را بررسی کنید."
            }

            val raw = throwable.message.orEmpty().trim()
            if (raw.isEmpty()) {
                return if (throwable is IOException) {
                    "خطای شبکه هنگام دریافت صدای داستانی؛ اتصال اینترنت را بررسی کنید."
                } else {
                    "پاسخ صوتی از سرویس گوینده داستانی دریافت نشد."
                }
            }

            val lower = raw.lowercase(Locale.US)
            val looksHtml = lower.contains("<!doctype") ||
                lower.contains("<html") ||
                lower.contains("<head") ||
                lower.contains("<body") ||
                lower.contains("<style")

            val httpCode = HTTP_CODE_REGEX.find(raw)?.groupValues?.getOrNull(1)
            val htmlTitle = if (looksHtml) {
                HTML_TITLE_REGEX.find(raw)?.groupValues?.getOrNull(1)
                    ?.replace(HTML_TAG_STRIP_REGEX, " ")
                    ?.replace(Regex("\\s{2,}"), " ")
                    ?.trim()
            } else {
                null
            }

            return when {
                lower.contains("app check") || lower.contains("appcheck") || lower.contains("attestation") ->
                    "تأیید امنیتی سرویس گوینده (App Check) برقرار نشد؛ برنامه را ببندید و دوباره باز کنید."

                httpCode == "403" || lower.contains("permission_denied") || lower.contains("forbidden") ->
                    "دسترسی به سرویس گوینده داستانی محدود شد (کد ۴۰۳)؛ لطفاً اتصال فیلترشکن (VPN) را بررسی کنید."

                httpCode == "429" || lower.contains("quota") || lower.contains("resource_exhausted") ->
                    "محدودیت لحظه‌ای درخواست‌های صوتی پر شده است (کد ۴۲۹)؛ چند ثانیه بعد دوباره تلاش کنید."

                httpCode == "502" || httpCode == "503" || httpCode == "504" || httpCode == "500" ->
                    "سرور گوینده داستانی موقتاً پاسخ نداد (کد $httpCode)؛ چند ثانیه بعد دوباره تلاش کنید."

                httpCode == "404" ->
                    "آدرس سرویس صوتی در دسترس نبود (کد ۴۰۴)؛ اتصال اینترنت یا فیلترشکن را بررسی کنید."

                looksHtml -> {
                    val detail = htmlTitle?.take(48)?.takeIf { it.isNotBlank() }
                    if (detail != null) {
                        "سرور گوینده پاسخ صفحه‌ای نامعتبر برگرداند ($detail)؛ لطفاً اتصال فیلترشکن (VPN) را بررسی کنید."
                    } else {
                        "سرور گوینده پاسخ نامعتبر HTML برگرداند؛ لطفاً اتصال اینترنت و فیلترشکن (VPN) را بررسی کنید."
                    }
                }

                lower.contains("unable to resolve host") || lower.contains("failed to connect") || lower.contains("network") ->
                    "ارتباط با سرور گوینده داستانی قطع است؛ اتصال اینترنت یا فیلترشکن را بررسی کنید."

                else -> {
                    val sanitized = raw
                        .replace(HTML_TAG_STRIP_REGEX, " ")
                        .replace(Regex("\\s{2,}"), " ")
                        .trim()
                    if (sanitized.length > 140) sanitized.take(140) + "…" else sanitized
                }
            }
        }

        fun parseSampleRateHz(mimeType: String?): Int {
            if (mimeType.isNullOrBlank()) return SynthesizedAudio.DEFAULT_SAMPLE_RATE_HZ
            val match = Regex("rate\\s*=\\s*(\\d+)", RegexOption.IGNORE_CASE)
                .find(mimeType.lowercase(Locale.US))
            val parsed = match?.groupValues?.getOrNull(1)?.toIntOrNull()
            return parsed?.coerceIn(8_000, 48_000) ?: SynthesizedAudio.DEFAULT_SAMPLE_RATE_HZ
        }
    }
}
