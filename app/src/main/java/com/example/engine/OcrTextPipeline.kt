package com.example.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.Image
import androidx.camera.core.ImageProxy
import com.example.model.ZoneConfig
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

data class PixelCropRect(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int
)

object OcrTextPipeline {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    /**
     * Converts normalized [ZoneConfig] coordinates + system inset margins into safe pixel crop bounds.
     */
    fun computeSafeCropRect(
        bitmapWidth: Int,
        bitmapHeight: Int,
        zone: ZoneConfig,
        topInsetFraction: Float = 0f,
        bottomInsetFraction: Float = 0f
    ): PixelCropRect {
        val safeW = bitmapWidth.coerceAtLeast(1)
        val safeH = bitmapHeight.coerceAtLeast(1)

        val usableTopPx = (topInsetFraction.coerceIn(0f, 0.25f) * safeH).toInt()
        val usableBottomPx = (safeH - (bottomInsetFraction.coerceIn(0f, 0.25f) * safeH).toInt()).coerceAtLeast(usableTopPx + 8)
        val usableHeight = (usableBottomPx - usableTopPx).coerceAtLeast(8)

        val rawLeft = (zone.xPercent.coerceIn(0f, 0.95f) * safeW).toInt()
        val rawTop = usableTopPx + (zone.yPercent.coerceIn(0f, 0.95f) * usableHeight).toInt()
        val rawWidth = (zone.widthPercent.coerceIn(0.05f, 1f) * safeW).toInt()
        val rawHeight = (zone.heightPercent.coerceIn(0.05f, 1f) * usableHeight).toInt()

        val clampedLeft = rawLeft.coerceIn(0, (safeW - 8).coerceAtLeast(0))
        val clampedTop = rawTop.coerceIn(usableTopPx, (usableBottomPx - 8).coerceAtLeast(usableTopPx))
        val maxW = (safeW - clampedLeft).coerceAtLeast(1)
        val maxH = (usableBottomPx - clampedTop).coerceAtLeast(1)

        return PixelCropRect(
            left = clampedLeft,
            top = clampedTop,
            width = rawWidth.coerceIn(1, maxW),
            height = rawHeight.coerceIn(1, maxH)
        )
    }

    fun cropBitmapForZone(
        sourceBitmap: Bitmap,
        zone: ZoneConfig,
        topInsetFraction: Float = 0f,
        bottomInsetFraction: Float = 0f
    ): Bitmap? {
        if (sourceBitmap.width < 16 || sourceBitmap.height < 16) return null
        val rect = computeSafeCropRect(
            bitmapWidth = sourceBitmap.width,
            bitmapHeight = sourceBitmap.height,
            zone = zone,
            topInsetFraction = topInsetFraction,
            bottomInsetFraction = bottomInsetFraction
        )
        if (rect.width < 12 || rect.height < 12) return null
        return try {
            Bitmap.createBitmap(sourceBitmap, rect.left, rect.top, rect.width, rect.height)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Fast (<0.2ms) high-sensitivity 16x8 luma + horizontal contrast + bright-white glyph counter
     * fingerprint using batched row reads (8 JNI calls instead of 128 getPixel calls).
     * Detects even hairline borderless white subtitles (like GTA V) on bright or dark scenes reliably.
     */
    fun computeZoneVisualFingerprint(bitmap: Bitmap): Long {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 8 || h < 4) return 0L
        var hash = -0x340d631b7bdddcdbL
        val cols = 16
        val rows = 8
        var brightWhiteHits = 0
        val rowPixels = IntArray(w)
        for (r in 0 until rows) {
            val y = ((r + 0.5f) * h / rows).toInt().coerceIn(0, h - 1)
            bitmap.getPixels(rowPixels, 0, w, 0, y, w, 1)
            var prevLuma = -1
            for (c in 0 until cols) {
                val x = ((c + 0.5f) * w / cols).toInt().coerceIn(0, w - 1)
                val px = rowPixels[x]
                val red = (px shr 16) and 0xFF
                val green = (px shr 8) and 0xFF
                val blue = px and 0xFF
                val luma = (red * 3 + green * 6 + blue) / 10
                val maxC = maxOf(red, maxOf(green, blue))
                val minC = minOf(red, minOf(green, blue))
                val chroma = maxC - minC
                val isBrightWhiteGlyph = luma >= 192 && chroma <= 52
                if (isBrightWhiteGlyph) brightWhiteHits++
                val lumaBucket = luma ushr 3 // 32 levels
                val edgeDelta = if (prevLuma >= 0) kotlin.math.abs(luma - prevLuma) ushr 4 else 0
                prevLuma = luma
                val mixed = ((lumaBucket shl 5) or ((edgeDelta and 0x0F) shl 1) or (if (isBrightWhiteGlyph) 1 else 0)).toLong()
                hash = (hash xor mixed) * 0x100000001b3L
            }
        }
        hash = (hash xor brightWhiteHits.toLong()) * 0x100000001b3L
        return if (hash == 0L) 1L else hash
    }

    internal data class ZoneTextSignal(
        val hasBrightGlyphs: Boolean,
        val hasDarkOnLightUi: Boolean,
        val contrastRange: Int
    )

    /**
     * Ultra-fast (<0.25ms) strided scan to avoid running expensive multi-pass white/contrast OCR
     * on completely blank or smooth gameplay frames.
     */
    internal fun analyzeZoneTextSignal(bitmap: Bitmap): ZoneTextSignal {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 12 || h < 8) return ZoneTextSignal(false, false, 0)
        val sampleRows = 12.coerceAtMost(h)
        val rowPixels = IntArray(w)
        val colStep = (w / 48).coerceAtLeast(1)

        var minL = 255
        var maxL = 0
        var lumaSum = 0L
        var totalSamples = 0
        var brightLowChromaCount = 0
        var darkPixelCount = 0
        var strongEdgeCount = 0

        for (r in 0 until sampleRows) {
            val y = ((r + 0.5f) * h / sampleRows).toInt().coerceIn(0, h - 1)
            bitmap.getPixels(rowPixels, 0, w, 0, y, w, 1)
            var prevL = -1
            var x = 0
            while (x < w) {
                val px = rowPixels[x]
                val red = (px shr 16) and 0xFF
                val green = (px shr 8) and 0xFF
                val blue = px and 0xFF
                val l = (red * 30 + green * 59 + blue * 11) / 100
                if (l < minL) minL = l
                if (l > maxL) maxL = l
                lumaSum += l
                totalSamples++

                val maxC = maxOf(red, maxOf(green, blue))
                val minC = minOf(red, minOf(green, blue))
                if (l >= 186 && (maxC - minC) <= 68) brightLowChromaCount++
                if (l <= 95) darkPixelCount++
                if (prevL >= 0 && kotlin.math.abs(l - prevL) >= 34) strongEdgeCount++
                prevL = l
                x += colStep
            }
        }
        val avgLuma = if (totalSamples > 0) (lumaSum / totalSamples).toInt() else 0
        val range = (maxL - minL).coerceAtLeast(0)
        val brightRatio = if (totalSamples > 0) brightLowChromaCount.toFloat() / totalSamples else 0f
        val hasBrightGlyphs = brightLowChromaCount >= 4 && brightRatio <= 0.78f && (strongEdgeCount >= 3 || range >= 36)
        val hasDarkOnLightUi = avgLuma >= 122 && darkPixelCount >= 6 && strongEdgeCount >= 4 && range >= 45
        return ZoneTextSignal(
            hasBrightGlyphs = hasBrightGlyphs,
            hasDarkOnLightUi = hasDarkOnLightUi,
            contrastRange = range
        )
    }

    /**
     * Rotates CameraX ImageProxy to upright display orientation before zone cropping.
     */
    fun imageProxyToUprightBitmap(imageProxy: ImageProxy): Bitmap? {
        return try {
            val bitmap = when (imageProxy.format) {
                PixelFormat.RGBA_8888 -> rgbaImageProxyToBitmap(imageProxy)
                ImageFormat.YUV_420_888 -> yuv420ToBitmap(imageProxy)
                else -> {
                    val buffer = imageProxy.planes.firstOrNull()?.buffer ?: return null
                    val bytes = ByteArray(buffer.remaining())
                    buffer.get(bytes)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }
            } ?: return null

            val rotation = imageProxy.imageInfo.rotationDegrees
            if (rotation == 0) {
                bitmap
            } else {
                val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
                // filter = false is ~3x faster for exact 90/180/270 orthogonal rotations
                val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, false)
                if (rotated !== bitmap) bitmap.recycle()
                rotated
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun rgbaImageProxyToBitmap(imageProxy: ImageProxy): Bitmap? {
        val plane = imageProxy.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride.coerceAtLeast(4)
        val rowStride = plane.rowStride
        val rowPadding = (rowStride - pixelStride * imageProxy.width).coerceAtLeast(0)
        val paddedBitmap = Bitmap.createBitmap(
            imageProxy.width + rowPadding / pixelStride,
            imageProxy.height,
            Bitmap.Config.ARGB_8888
        )
        buffer.rewind()
        paddedBitmap.copyPixelsFromBuffer(buffer)
        return if (rowPadding == 0) {
            paddedBitmap
        } else {
            val cropped = Bitmap.createBitmap(paddedBitmap, 0, 0, imageProxy.width, imageProxy.height)
            paddedBitmap.recycle()
            cropped
        }
    }

    /**
     * Converts VirtualDisplay ImageReader RGBA_8888 plane (removing row padding) to Bitmap.
     */
    fun rgbaImageToBitmap(image: Image): Bitmap? {
        return try {
            val plane = image.planes.firstOrNull() ?: return null
            val buffer: ByteBuffer = plane.buffer
            val pixelStride = plane.pixelStride.coerceAtLeast(4)
            val rowStride = plane.rowStride
            val rowPadding = (rowStride - pixelStride * image.width).coerceAtLeast(0)
            val paddedBitmap = Bitmap.createBitmap(
                image.width + rowPadding / pixelStride,
                image.height,
                Bitmap.Config.ARGB_8888
            )
            buffer.rewind()
            paddedBitmap.copyPixelsFromBuffer(buffer)
            if (rowPadding == 0) {
                paddedBitmap
            } else {
                val cropped = Bitmap.createBitmap(paddedBitmap, 0, 0, image.width, image.height)
                paddedBitmap.recycle()
                cropped
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun yuv420ToBitmap(imageProxy: ImageProxy): Bitmap? {
        val yBuffer = imageProxy.planes[0].buffer
        val uBuffer = imageProxy.planes[1].buffer
        val vBuffer = imageProxy.planes[2].buffer

        val ySize = yBuffer.remaining()
        val uSize = uBuffer.remaining()
        val vSize = vBuffer.remaining()

        val nv21 = ByteArray(ySize + uSize + vSize)
        yBuffer.get(nv21, 0, ySize)
        vBuffer.get(nv21, ySize, vSize)
        uBuffer.get(nv21, ySize + vSize, uSize)

        val yuvImage = YuvImage(nv21, ImageFormat.NV21, imageProxy.width, imageProxy.height, null)
        val out = ByteArrayOutputStream()
        yuvImage.compressToJpeg(Rect(0, 0, imageProxy.width, imageProxy.height), 90, out)
        val jpegBytes = out.toByteArray()
        return BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
    }

    private const val QUIET_ZONE_PX = 16

    /**
     * Builds an optimally scaled bitmap for ML Kit (capped at 960x220 so RAM/CPU stay light
     * while small hairline subtitle strips get crisp 24-36px stroke height).
     */
    fun prepareScaledSubtitleBitmap(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return source
        val scale = when {
            h < 64 && w < 520 -> 2.0f
            h < 105 && w < 720 -> 1.5f
            else -> 1.0f
        }
        if (scale <= 1.05f) return source
        val targetW = (w * scale).toInt().coerceAtMost(960)
        val targetH = (h * scale).toInt().coerceAtMost(220)
        return runCatching {
            Bitmap.createScaledBitmap(source, targetW, targetH, true)
        }.getOrDefault(source)
    }

    /**
     * Specialized high-speed preprocessor for borderless white / off-white / light-yellow game subtitles
     * (e.g., GTA V white dialogue over bright sky, asphalt, or headlights without a dark outline):
     * 1. Computes per-row background average AND fast local horizontal neighborhood contrast (prefix-sum O(1)).
     * 2. Isolates crisp bright low-saturation text pixels even on bright daylight scenes.
     * 3. Removes 1-px speckles, mildly thickens hairline strokes, and adds a 16px white quiet-zone border
     *    around all 4 sides so ML Kit reads text right up against crop edges cleanly.
     */
    fun buildWhiteSubtitleEnhancedBitmap(source: Bitmap): Bitmap? {
        val scaled = prepareScaledSubtitleBitmap(source)
        val w = scaled.width
        val h = scaled.height
        if (w < 12 || h < 8) {
            if (scaled !== source) scaled.recycle()
            return null
        }
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== source) scaled.recycle()

        val luma = IntArray(w * h)
        val mask = BooleanArray(w * h)
        val rowPrefix = IntArray(w + 1)
        val localRadius = 7

        var brightCount = 0
        for (y in 0 until h) {
            val rowOff = y * w
            var rowSum = 0
            rowPrefix[0] = 0
            for (x in 0 until w) {
                val px = pixels[rowOff + x]
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                val yVal = (r * 30 + g * 59 + b * 11) / 100
                luma[rowOff + x] = yVal
                rowSum += yVal
                rowPrefix[x + 1] = rowSum
            }
            val rowAvg = rowSum / w
            val brightPeakThreshold = (rowAvg + 30).coerceIn(150, 224)

            for (x in 0 until w) {
                val idx = rowOff + x
                val px = pixels[idx]
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                val yVal = luma[idx]
                val maxC = kotlin.math.max(r, kotlin.math.max(g, b))
                val minC = kotlin.math.min(r, kotlin.math.min(g, b))
                val chroma = maxC - minC

                val left = (x - localRadius).coerceAtLeast(0)
                val right = (x + localRadius + 1).coerceAtMost(w)
                val localAvg = (rowPrefix[right] - rowPrefix[left]) / (right - left)

                // Pure white / soft-white / light-yellow borderless subtitle strokes (GTA V / RDR2 / FPS)
                val isWhiteGlyph = yVal >= 194 && chroma <= 58 && (rowAvg < 206 || yVal >= localAvg + 10)
                val isLocalWhitePop = yVal >= 176 && chroma <= 54 && (yVal - localAvg) >= 24
                val isWarmSubtitleGlyph = yVal >= 184 && r >= 192 && g >= 182 && b >= 110 && (r - b) <= 108 &&
                    (yVal >= brightPeakThreshold || yVal >= localAvg + 22)
                val isStrongLocalPeak = yVal >= brightPeakThreshold && chroma <= 72 && yVal >= localAvg + 16

                if (isWhiteGlyph || isLocalWhitePop || isWarmSubtitleGlyph || isStrongLocalPeak) {
                    mask[idx] = true
                    brightCount++
                }
            }
        }

        // Reject completely empty or blown-out frames (>72% white sky)
        val coverage = brightCount.toFloat() / (w * h).toFloat()
        if (brightCount < 12 || coverage > 0.72f) {
            return null
        }

        val pad = QUIET_ZONE_PX
        val outW = w + pad * 2
        val outH = h + pad * 2
        val outPixels = IntArray(outW * outH) { 0xFFFFFFFF.toInt() }
        for (y in 1 until h - 1) {
            val rowOff = y * w
            val outRowOff = (y + pad) * outW + pad
            for (x in 1 until w - 1) {
                val idx = rowOff + x
                if (mask[idx]) {
                    val hasNeighbor = mask[idx - 1] || mask[idx + 1] || mask[idx - w] || mask[idx + w]
                    if (hasNeighbor) {
                        outPixels[outRowOff + x] = 0xFF000000.toInt()
                        if (!mask[idx + 1] && luma[idx + 1] >= 158) {
                            outPixels[outRowOff + x + 1] = 0xFF1A1A1A.toInt()
                        }
                    }
                }
            }
        }

        return Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888).apply {
            setPixels(outPixels, 0, outW, 0, 0, outW, outH)
        }
    }

    private fun minOf(r: Int, green: Int, b: Int): Int = minOf(r, minOf(green, b))

    /**
     * Secondary fallback for bright-background UI boxes (e.g. GTA V Michael's smartphone messages/menus
     * or light HUD dialogs where dark text sits on a light screen).
     */
    fun buildLocalContrastEnhancedBitmap(source: Bitmap): Bitmap? {
        val scaled = prepareScaledSubtitleBitmap(source)
        val w = scaled.width
        val h = scaled.height
        if (w < 12 || h < 8) {
            if (scaled !== source) scaled.recycle()
            return null
        }
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== source) scaled.recycle()

        var minL = 255
        var maxL = 0
        val luma = IntArray(w * h)
        for (i in pixels.indices) {
            val px = pixels[i]
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            val y = (r * 30 + g * 59 + b * 11) / 100
            luma[i] = y
            if (y < minL) minL = y
            if (y > maxL) maxL = y
        }
        val range = (maxL - minL).coerceAtLeast(1)
        if (range < 20) return null

        val pad = QUIET_ZONE_PX
        val outW = w + pad * 2
        val outH = h + pad * 2
        val outPixels = IntArray(outW * outH) { 0xFFFFFFFF.toInt() }
        for (y in 0 until h) {
            val rowOff = y * w
            val outRowOff = (y + pad) * outW + pad
            for (x in 0 until w) {
                val stretched = (((luma[rowOff + x] - minL) * 255) / range).coerceIn(0, 255)
                val boosted = when {
                    stretched < 65 -> (stretched * 0.52f).toInt()
                    stretched > 190 -> (212 + (stretched - 190) * 0.66f).toInt().coerceAtMost(255)
                    else -> stretched
                }
                outPixels[outRowOff + x] = (0xFF shl 24) or (boosted shl 16) or (boosted shl 8) or boosted
            }
        }
        return Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888).apply {
            setPixels(outPixels, 0, outW, 0, 0, outW, outH)
        }
    }

    private suspend fun runMlKitOnBitmap(bitmap: Bitmap): com.google.mlkit.vision.text.Text {
        val inputImage = InputImage.fromBitmap(bitmap, 0)
        return suspendCancellableCoroutine { cont ->
            recognizer.process(inputImage)
                .addOnSuccessListener { parsed ->
                    if (cont.isActive) cont.resume(parsed)
                }
                .addOnFailureListener { exc ->
                    if (cont.isActive) cont.resumeWithException(exc)
                }
        }
    }

    suspend fun recognizeBitmapText(
        bitmap: Bitmap,
        sourceLanguage: String,
        targetLanguage: String = "Persian",
        whiteSubtitleBoost: Boolean = true
    ): String? {
        // Fast empty-frame gate: skip ML Kit & extra passes on flat/blank gameplay crops
        val signal = analyzeZoneTextSignal(bitmap)
        if (signal.contrastRange < 22) {
            return null
        }

        // Pass 1: Smart-scaled original crop (fastest path for normal & bordered subtitles)
        val scaledPrimary = prepareScaledSubtitleBitmap(bitmap)
        val primaryText = try {
            val visionText = runMlKitOnBitmap(scaledPrimary)
            cleanAndFilterOcrText(extractStableOrderedText(visionText), sourceLanguage, targetLanguage)
        } finally {
            if (scaledPrimary !== bitmap && !scaledPrimary.isRecycled) {
                scaledPrimary.recycle()
            }
        }

        if (!whiteSubtitleBoost || (primaryText != null && primaryText.length >= 6)) {
            return primaryText
        }

        // Pass 2: Borderless white/off-white subtitle isolation (runs ONLY if bright glyph pixels exist)
        var bestCandidate = primaryText
        if (signal.hasBrightGlyphs) {
            val whiteIsolated = buildWhiteSubtitleEnhancedBitmap(bitmap)
            if (whiteIsolated != null) {
                try {
                    val visionWhite = runMlKitOnBitmap(whiteIsolated)
                    val whiteText = cleanAndFilterOcrText(extractStableOrderedText(visionWhite), sourceLanguage, targetLanguage)
                    if (whiteText != null && (bestCandidate == null || whiteText.length > bestCandidate.length)) {
                        bestCandidate = whiteText
                    }
                } finally {
                    if (!whiteIsolated.isRecycled) whiteIsolated.recycle()
                }
            }
        }
        if (bestCandidate != null && bestCandidate.length >= 4) {
            return bestCandidate
        }

        // Pass 3: Local contrast stretch fallback (runs ONLY on bright HUD / in-game phone UI crops)
        if (signal.hasDarkOnLightUi) {
            val contrastEnhanced = buildLocalContrastEnhancedBitmap(bitmap)
            if (contrastEnhanced != null) {
                try {
                    val visionContrast = runMlKitOnBitmap(contrastEnhanced)
                    val contrastText = cleanAndFilterOcrText(extractStableOrderedText(visionContrast), sourceLanguage, targetLanguage)
                    if (contrastText != null && (bestCandidate == null || contrastText.length > bestCandidate.length)) {
                        bestCandidate = contrastText
                    }
                } finally {
                    if (!contrastEnhanced.isRecycled) contrastEnhanced.recycle()
                }
            }
        }

        return bestCandidate
    }

    /**
     * TranslaCat-inspired line normalization:
     * - Filters tiny UI noise fragments when large subtitle text dominates
     * - Sorts lines top-to-bottom, left-to-right cleanly
     * - Strips leading/trailing icon misreads and rejoins hyphenated subtitle wraps
     */
    internal fun extractStableOrderedText(visionText: com.google.mlkit.vision.text.Text): String {
        val allLines = visionText.textBlocks.flatMap { it.lines }
        if (allLines.isEmpty()) return visionText.text

        val heights = allLines.mapNotNull { it.boundingBox?.height()?.takeIf { h -> h > 0 } }.sorted()
        val medianHeight = if (heights.isNotEmpty()) heights[heights.size / 2] else 0

        val keptLines = if (medianHeight >= 18) {
            val minLineHeight = (medianHeight * 0.35f).toInt()
            allLines.filter { line ->
                val h = line.boundingBox?.height() ?: medianHeight
                h >= minLineHeight || line.text.trim().length >= 16
            }.ifEmpty { allLines }
        } else {
            allLines
        }

        val rowTolerance = (medianHeight * 0.45f).toInt().coerceAtLeast(10)
        val sorted = keptLines.sortedWith { a, b ->
            val boxA = a.boundingBox
            val boxB = b.boundingBox
            if (boxA == null || boxB == null) {
                0
            } else if (kotlin.math.abs(boxA.top - boxB.top) <= rowTolerance) {
                boxA.left.compareTo(boxB.left)
            } else {
                boxA.top.compareTo(boxB.top)
            }
        }

        val merged = StringBuilder()
        for (line in sorted) {
            val cleanedLine = stripLeadingUiIconNoise(line.text.trim())
            if (cleanedLine.isEmpty()) continue
            if (merged.isEmpty()) {
                merged.append(cleanedLine)
            } else if (merged.endsWith("-") && cleanedLine.firstOrNull()?.isLowerCase() == true) {
                merged.deleteCharAt(merged.length - 1)
                merged.append(cleanedLine)
            } else {
                merged.append(' ').append(cleanedLine)
            }
        }
        return merged.toString()
            .replace(Regex("\\s{2,}"), " ")
            .trim()
    }

    private fun stripLeadingUiIconNoise(line: String): String {
        return line
            .replace(LEADING_ICON_GLITCH_REGEX, "")
            .replace(TRAILING_ICON_GLITCH_REGEX, "")
            .trim()
    }

    private val LEADING_ICON_GLITCH_REGEX =
        Regex("^(?:[QOqo0cxCX@©®+*•●▪▫>]\\s+(?=[A-Z][a-z]{2,}|[A-Z]{2,}|[a-z]{3,})|Q(?=[A-Z][a-z]{2,}))")

    private val TRAILING_ICON_GLITCH_REGEX =
        Regex("(?:\\s+[|_•●▪▫<>]+)$")
    private val BRACKETED_HUD_KEY_REGEX =
        Regex("\\[[A-Za-z0-9+\\s/]{1,10}]|\\([A-Za-z0-9+\\s/]{1,4}\\)")
    private val HUD_METRIC_REGEX =
        Regex("(?i)\\b(?:\\d+(?:[.,]\\d+)?\\s*(?:fps|ms|hz|ping|mb|gb|kb|xp|hp|mp|dmg|lvl|lv|%)|(?:fps|ping|hp|mp|xp|dmg|lvl)\\s*[:=]?\\s*\\d+)\\b")
    private val CLOCK_TIMER_REGEX = Regex("\\b\\d{1,2}:\\d{2}(?::\\d{2})?\\b")
    private val SLASH_RATIO_REGEX = Regex("\\b\\d+\\s*/\\s*\\d+\\b")

    /**
     * Filters OCR garbage, pure numbers/symbols, HUD timers/metrics, and feedback self-translation loops
     * so non-subtitle noise never triggers translation or speech.
     */
    fun cleanAndFilterOcrText(
        raw: String,
        sourceLanguage: String = "English",
        targetLanguage: String = "Persian"
    ): String? {
        if (raw.isBlank()) return null

        val preNormalized = raw
            .replace("-\n", "")
            .replace('\n', ' ')
            .replace('\r', ' ')
            .replace(BRACKETED_HUD_KEY_REGEX, " ")
            .replace(HUD_METRIC_REGEX, " ")
            .replace(CLOCK_TIMER_REGEX, " ")
            .replace(SLASH_RATIO_REGEX, " ")
            .replace(Regex("[|_~^`•●◆▪▫@#$%&*=+<>\\\\/\\[\\]{}]+"), " ")
            // Collapse runs of repeated ? ! ؟ into at most one character
            .replace(Regex("([?!؟])\\1+"), "$1")
            // Strip repeated ?! or !? clusters down to the first mark
            .replace(Regex("[?!؟]{2,}"), "?")
            .replace(Regex("\\s{2,}"), " ")
            .trim()

        // Drop standalone punctuation-only tokens (e.g., "?", "!", "...", "--")
        val filteredTokens = preNormalized.split(' ')
            .map { token -> token.trimStart('?', '!', '؟', '.', ',', ':', ';', '-', '«', '»') }
            .filter { token ->
                token.any { it.isLetterOrDigit() }
            }
        if (filteredTokens.isEmpty()) return null

        val cleaned = filteredTokens.joinToString(" ")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
            .let { stripLeadingUiIconNoise(it) }

        if (cleaned.length < 2) return null

        var latinCount = 0
        var rtlScriptCount = 0
        var letterCount = 0
        var digitCount = 0
        var punctuationCount = 0
        var nonSpaceCount = 0
        for (ch in cleaned) {
            if (!ch.isWhitespace()) nonSpaceCount++
            when {
                ch in 'A'..'Z' || ch in 'a'..'z' -> {
                    latinCount++
                    letterCount++
                }
                ch in '\u0600'..'\u06FF' || ch in '\uFB50'..'\uFDFF' || ch in '\uFE70'..'\uFEFF' -> {
                    rtlScriptCount++
                    letterCount++
                }
                ch.isLetter() -> letterCount++
                ch in '0'..'9' -> digitCount++
                !ch.isWhitespace() -> punctuationCount++
            }
        }

        val sourceIsRtl = sourceLanguage.equals("Arabic", ignoreCase = true) ||
            sourceLanguage.equals("Persian", ignoreCase = true)
        val targetIsRtl = targetLanguage.equals("Persian", ignoreCase = true) ||
            targetLanguage.equals("Arabic", ignoreCase = true) ||
            targetLanguage.equals("Kurdish", ignoreCase = true)

        // Prevent overlay feedback loop when translating into Persian/Arabic unless source is Arabic
        if (!sourceIsRtl && targetIsRtl && rtlScriptCount > 0 && latinCount < rtlScriptCount) {
            return null
        }

        if (letterCount < 2) return null
        if (nonSpaceCount > 0 && letterCount.toFloat() / nonSpaceCount < 0.55f && letterCount < 8) {
            return null
        }
        if (punctuationCount > letterCount) return null

        if (sourceLanguage.equals("English", ignoreCase = true)) {
            if (latinCount < 2) return null
            val words = cleaned.split(' ').filter { it.isNotBlank() }
            val multiLetterWords = words.filter { word ->
                word.count { it in 'A'..'Z' || it in 'a'..'z' } >= 2
            }
            val meaningfulWords = words.filter { word ->
                val lettersOnly = word.filter { it in 'A'..'Z' || it in 'a'..'z' }
                lettersOnly.length >= 2 || lettersOnly.equals("I", ignoreCase = true) || lettersOnly.equals("A", ignoreCase = true)
            }
            if (meaningfulWords.isEmpty()) return null
            // Reject fragmented single-letter OCR gibberish like "a ? x ! q" or "I l x k"
            if (multiLetterWords.isEmpty()) return null
            if (words.size >= 3 && multiLetterWords.size * 2 < words.size) return null
            // Reject single short HUD/hardware acronyms or stray 2-3 letter icons
            if (words.size == 1) {
                val pure = words[0].lowercase().filter { it in 'a'..'z' }
                if (pure.length < 2 || (pure.length == 2 && pure !in KNOWN_SHORT_DIALOGUE_WORDS) || pure in IGNORED_HUD_ACRONYMS) {
                    return null
                }
            }
            // Reject short consonant-only icon/HUD misreads (e.g., "xkq", "rtx", "qzx 12")
            val hasWordWithVowelOrKnown = multiLetterWords.any { word ->
                val lower = word.lowercase().filter { it in 'a'..'z' }
                lower.any { it in "aeiouy" } || lower in KNOWN_SHORT_HUD_WORDS
            }
            if (!hasWordWithVowelOrKnown && multiLetterWords.size <= 2) return null
            if (digitCount > latinCount && latinCount < 6) return null
        } else if (digitCount > letterCount && letterCount < 6) {
            return null
        }

        return cleaned
    }

    private val KNOWN_SHORT_DIALOGUE_WORDS = setOf("ok", "no", "go", "hi", "up", "in", "on", "me")
    private val KNOWN_SHORT_HUD_WORDS = setOf("npc", "rpg", "pvp", "tv", "ok", "pm", "am")
    private val IGNORED_HUD_ACRONYMS = setOf(
        "fps", "hdr", "hud", "dlc", "rtx", "dlss", "fsr", "cpu", "gpu", "ram", "ssd",
        "rgb", "usb", "hdmi", "vrr", "allm", "pov", "afk", "exp", "atk", "def", "lvl",
        "btn", "sfx", "bgm", "lcd", "led", "oled", "wifi", "lan", "wan", "nat", "ping"
    )
}
