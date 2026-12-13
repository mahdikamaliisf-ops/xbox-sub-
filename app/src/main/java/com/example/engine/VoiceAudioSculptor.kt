package com.example.engine

import com.example.model.VoiceGender
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Pure-Kotlin real-time studio DSP voice sculptor for offline Sherpa-ONNX PCM audio.
 *
 * Because all official Piper `fa_IR` checkpoints (`amir`, `gyro`, `ganji`, etc.) are male speakers,
 * simply raising `AudioTrack.playbackParams.pitch` sounds like a slightly higher male voice with
 * Sonic artifacts. Instead, [VoiceAudioSculptor]:
 * 1. Computes a coupled formant+pitch ratio (`~1.30x–1.34x` for Female, `~0.92x–0.98x` for Male)
 *    so Sherpa-ONNX VITS generates slightly slower (`effectiveSpeed / ratio`) using its clean
 *    neural duration predictor.
 * 2. Applies Catmull-Rom 4-point cubic resampling by `ratio` — shifting BOTH fundamental pitch
 *    AND vocal-tract formants (F1/F2/F3) upward together into an authentic feminine Persian register
 *    while preserving exact natural speaking speed and zero Sonic buzziness.
 * 3. Applies gender-tailored EQ (chest-bass high-pass + silky presence boost + soft de-harshness),
 *    DC offset removal, RMS loudness normalization, soft-knee `tanh` limiting, and cosine edge fades.
 */
object VoiceAudioSculptor {

    private const val MIN_SIGNAL_RMS = 1e-4f

    /**
     * Computes the target vocal-tract formant/pitch shift ratio for the requested [targetGender]
     * synthesized from [sourceModelGender], modulated gently by [prosodyPitchOffset].
     *
     * When [isNativeFemaleModel] is true (e.g., genuine Iranian female Mana-Persian-Piper ONNX),
     * keeps ratio centered at 1.0x with zero artificial pitch shifting!
     * When falling back to a male base model for female output, uses a gentle warm lift (~1.18x)
     * instead of harsh chipmunk resampling.
     */
    fun computeFormantShiftRatio(
        targetGender: VoiceGender,
        sourceModelGender: VoiceGender,
        prosodyPitchOffset: Float,
        isNativeFemaleModel: Boolean = false
    ): Float {
        return when (targetGender) {
            VoiceGender.FEMALE -> {
                if (isNativeFemaleModel) {
                    (1.00f + prosodyPitchOffset * 0.22f).coerceIn(0.95f, 1.06f)
                } else {
                    val base = if (sourceModelGender == VoiceGender.FEMALE) 1.18f else 1.19f
                    (base + prosodyPitchOffset * 0.28f).coerceIn(1.13f, 1.24f)
                }
            }
            VoiceGender.MALE -> {
                if (isNativeFemaleModel) {
                    (0.84f + prosodyPitchOffset * 0.22f).coerceIn(0.80f, 0.90f)
                } else {
                    val base = if (sourceModelGender == VoiceGender.MALE) 0.98f else 0.96f
                    (base + prosodyPitchOffset * 0.28f).coerceIn(0.90f, 1.05f)
                }
            }
        }
    }

    /**
     * Compensated Sherpa-ONNX VITS generation speed so that after resampling by [formantShiftRatio],
     * the perceived speaking speed matches [desiredEffectiveSpeed] accurately.
     */
    fun computeCompensatedGenerationSpeed(
        desiredEffectiveSpeed: Float,
        formantShiftRatio: Float
    ): Float {
        val safeRatio = formantShiftRatio.coerceIn(0.80f, 1.50f)
        return (desiredEffectiveSpeed / safeRatio).coerceIn(0.55f, 1.45f)
    }

    /**
     * Checks whether [samples] contains actual audible finite audio (guards against corrupted
     * silent or NaN-only native buffers).
     */
    fun hasAudibleSignal(samples: FloatArray): Boolean {
        if (samples.isEmpty()) return false
        var sumSq = 0.0
        var finiteCount = 0
        for (v in samples) {
            if (v.isFinite()) {
                sumSq += (v * v).toDouble()
                finiteCount++
            }
        }
        if (finiteCount == 0) return false
        val rms = sqrt(sumSq / finiteCount).toFloat()
        return rms >= MIN_SIGNAL_RMS
    }

    /**
     * Runs the complete voice sculpting and mastering chain on [rawSamples] and returns clean,
     * peak-safe normalized float32 samples in `[-0.95f, 0.95f]`.
     */
    fun sculptSamples(
        rawSamples: FloatArray,
        sampleRateHz: Int,
        targetGender: VoiceGender,
        formantShiftRatio: Float
    ): FloatArray {
        if (rawSamples.isEmpty()) return FloatArray(0)
        val safeRate = sampleRateHz.coerceIn(8_000, 48_000)

        // 1. Sanitize non-finite values & remove DC offset
        val clean = FloatArray(rawSamples.size)
        var mean = 0.0
        for (i in rawSamples.indices) {
            val s = rawSamples[i]
            val safe = if (s.isFinite()) s.coerceIn(-2.0f, 2.0f) else 0f
            clean[i] = safe
            mean += safe
        }
        val dc = (mean / clean.size).toFloat()
        for (i in clean.indices) {
            clean[i] -= dc
        }

        // 2. Trim excessive leading/trailing silence while preserving natural breath padding
        val trimmed = trimExcessSilence(clean, safeRate)
        if (trimmed.isEmpty()) return FloatArray(0)

        // 3. Coupled formant + pitch shift via Catmull-Rom 4-point cubic spline resampling
        val resampled = if (abs(formantShiftRatio - 1.0f) > 0.005f) {
            resampleCatmullRom(trimmed, formantShiftRatio.coerceIn(0.80f, 1.50f))
        } else {
            trimmed
        }
        if (resampled.isEmpty()) return FloatArray(0)

        // 4. Gender-specific tonal EQ sculpting
        when (targetGender) {
            VoiceGender.FEMALE -> applyFemaleVoiceEq(resampled, safeRate)
            VoiceGender.MALE -> applyMaleVoiceEq(resampled, safeRate)
        }

        // 5. RMS loudness normalization + soft-knee tanh limiter
        normalizeAndSoftLimit(
            samples = resampled,
            targetRms = if (targetGender == VoiceGender.FEMALE) 0.195f else 0.185f,
            maxGain = 3.2f
        )

        // 6. Smooth cosine fade-in / fade-out (prevents AudioTrack clicks/pops)
        applyCosineEdgeFades(
            samples = resampled,
            fadeInSamples = (safeRate * 0.008f).toInt(),
            fadeOutSamples = (safeRate * 0.012f).toInt()
        )

        return resampled
    }

    private fun trimExcessSilence(samples: FloatArray, sampleRateHz: Int): FloatArray {
        val threshold = 0.006f
        var first = 0
        while (first < samples.size && abs(samples[first]) < threshold) {
            first++
        }
        if (first >= samples.size) return samples

        var last = samples.lastIndex
        while (last > first && abs(samples[last]) < threshold) {
            last--
        }

        val leadPad = (sampleRateHz * 0.030f).toInt()
        val tailPad = (sampleRateHz * 0.060f).toInt()
        val start = (first - leadPad).coerceAtLeast(0)
        val end = (last + tailPad).coerceAtMost(samples.lastIndex)
        if (start == 0 && end == samples.lastIndex) return samples
        return samples.copyOfRange(start, end + 1)
    }

    /**
     * High-quality 4-point Catmull-Rom cubic interpolation resampler.
     * `ratio > 1.0f` shifts pitch & formants upward smoothly; `ratio < 1.0f` shifts downward.
     */
    private fun resampleCatmullRom(input: FloatArray, ratio: Float): FloatArray {
        val inLen = input.size
        if (inLen < 4) return input
        val outLen = (inLen / ratio).toInt().coerceAtLeast(1)
        val out = FloatArray(outLen)
        val lastIdx = inLen - 1

        for (i in 0 until outLen) {
            val pos = i * ratio
            val idx = pos.toInt()
            val t = pos - idx

            val p0 = input[(idx - 1).coerceIn(0, lastIdx)]
            val p1 = input[idx.coerceIn(0, lastIdx)]
            val p2 = input[(idx + 1).coerceIn(0, lastIdx)]
            val p3 = input[(idx + 2).coerceIn(0, lastIdx)]

            val t2 = t * t
            val t3 = t2 * t
            val sample = 0.5f * (
                (2f * p1) +
                    (-p0 + p2) * t +
                    (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 +
                    (-p0 + 3f * p1 - 3f * p2 + p3) * t3
                )
            out[i] = if (sample.isFinite()) sample else 0f
        }
        return out
    }

    /**
     * Sculpting EQ for warm, natural female Persian dubbing voice:
     * - 145 Hz high-pass gently cleans heavy chest rumble without sounding thin
     * - Smooth air/presence sheen (+16% above 2.3 kHz) for crisp dialogue clarity
     * - 7.2 kHz soft low-pass removes digital fizz/sibilance
     */
    private fun applyFemaleVoiceEq(samples: FloatArray, sampleRateHz: Int) {
        applyOnePoleHighPass(samples, cutoffHz = 145f, sampleRateHz = sampleRateHz)

        val splitAlpha = exp(-2.0 * PI * 2300.0 / sampleRateHz).toFloat()
        var lowState = 0f
        for (i in samples.indices) {
            val x = samples[i]
            lowState = (1f - splitAlpha) * x + splitAlpha * lowState
            val high = x - lowState
            samples[i] = lowState * 0.96f + high * 1.16f
        }

        applyOnePoleLowPass(samples, cutoffHz = 7200f, sampleRateHz = sampleRateHz)
    }

    /**
     * Cinematic studio mastering EQ for Male voice:
     * - 70 Hz high-pass removes sub-bass rumble while keeping warm baritone body
     * - Gentle speech intelligibility presence (+14% above 2.2 kHz) + 8.5 kHz smoothness
     */
    private fun applyMaleVoiceEq(samples: FloatArray, sampleRateHz: Int) {
        applyOnePoleHighPass(samples, cutoffHz = 70f, sampleRateHz = sampleRateHz)

        val splitAlpha = exp(-2.0 * PI * 2200.0 / sampleRateHz).toFloat()
        var lowState = 0f
        for (i in samples.indices) {
            val x = samples[i]
            lowState = (1f - splitAlpha) * x + splitAlpha * lowState
            val high = x - lowState
            samples[i] = lowState * 1.03f + high * 1.14f
        }

        applyOnePoleLowPass(samples, cutoffHz = 8500f, sampleRateHz = sampleRateHz)
    }

    private fun applyOnePoleHighPass(samples: FloatArray, cutoffHz: Float, sampleRateHz: Int) {
        val alpha = exp(-2.0 * PI * cutoffHz.toDouble() / sampleRateHz.toDouble()).toFloat()
        var prevIn = 0f
        var prevOut = 0f
        for (i in samples.indices) {
            val x = samples[i]
            val y = alpha * (prevOut + x - prevIn)
            prevIn = x
            prevOut = y
            samples[i] = y
        }
    }

    private fun applyOnePoleLowPass(samples: FloatArray, cutoffHz: Float, sampleRateHz: Int) {
        val clampedCutoff = cutoffHz.coerceAtMost(sampleRateHz * 0.45f)
        val alpha = exp(-2.0 * PI * clampedCutoff.toDouble() / sampleRateHz.toDouble()).toFloat()
        val oneMinusAlpha = 1f - alpha
        var prev = 0f
        for (i in samples.indices) {
            val y = oneMinusAlpha * samples[i] + alpha * prev
            prev = y
            samples[i] = y
        }
    }

    private fun normalizeAndSoftLimit(samples: FloatArray, targetRms: Float, maxGain: Float) {
        var sumSq = 0.0
        for (s in samples) {
            sumSq += (s * s).toDouble()
        }
        val rms = sqrt(sumSq / samples.size).toFloat()
        val gain = if (rms > MIN_SIGNAL_RMS) {
            (targetRms / rms).coerceIn(0.35f, maxGain)
        } else {
            1.0f
        }

        for (i in samples.indices) {
            val boosted = samples[i] * gain
            // Soft-knee tanh limiter prevents harsh digital clipping above +/-0.82
            samples[i] = if (abs(boosted) > 0.82f) {
                (0.95 * tanh((boosted / 0.95).toDouble())).toFloat()
            } else {
                boosted
            }
        }
    }

    private fun applyCosineEdgeFades(samples: FloatArray, fadeInSamples: Int, fadeOutSamples: Int) {
        val n = samples.size
        if (n < 8) return
        val fIn = fadeInSamples.coerceIn(0, n / 4)
        for (i in 0 until fIn) {
            val w = 0.5f * (1f - cos(PI * i / fIn).toFloat())
            samples[i] *= w
        }
        val fOut = fadeOutSamples.coerceIn(0, n / 4)
        for (i in 0 until fOut) {
            val w = 0.5f * (1f - cos(PI * i / fOut).toFloat())
            samples[n - 1 - i] *= w
        }
    }
}
