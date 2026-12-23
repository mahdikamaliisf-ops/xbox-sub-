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
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

data class PixelCropRect(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int
)

/**
 * High-speed, zero-churn Game OCR Pipeline v3:
 * - Reusable ThreadLocal pixel buffers (eliminates multi-MB/sec GC stalls on phone)
 * - 2D Integral-Image Busy-Scene Stroke Isolator for subtitles over explosions, foliage, headlights & fog
 * - Dedicated borderless white / off-white / warm-gold subtitle pass (GTA V, RDR2, Tomb Raider, RE7/RE8)
 * - Smart quality-weighted multi-pass fusion (never stops early on truncated 6-char busy-frame reads)
 * - Multi-line Dialogue Choice structure preservation (1. / 2. / A) / B) / [X])
 */
object OcrTextPipeline {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    // Serializes JNI/TFLite calls to prevent MediaTek/MIUI native SIGSEGV crashes under concurrent zones + parallel passes
    private val mlKitMutex = Mutex()
    private const val MLKIT_MUTEX_WAIT_MS = 3_000L
    private const val MLKIT_TASK_TIMEOUT_MS = 2_500L

    private val rowScratchTl = ThreadLocal<IntArray>()
    private val pixelScratchTl = ThreadLocal<IntArray>()
    private val lumaScratchTl = ThreadLocal<IntArray>()
    private val integralScratchTl = ThreadLocal<IntArray>()

    private fun releaseThreadScratchBuffers() {
        rowScratchTl.remove()
        pixelScratchTl.remove()
        lumaScratchTl.remove()
        integralScratchTl.remove()
    }

    private fun borrowRowBuffer(minSize: Int): IntArray {
        val cur = rowScratchTl.get()
        if (cur != null && cur.size >= minSize) return cur
        return IntArray(minSize.coerceAtLeast(1024)).also { rowScratchTl.set(it) }
    }

    private fun borrowPixelBuffer(minSize: Int): IntArray {
        val cur = pixelScratchTl.get()
        if (cur != null && cur.size >= minSize && cur.size <= minSize * 4) return cur
        return IntArray(minSize).also { pixelScratchTl.set(it) }
    }

    private fun borrowLumaBuffer(minSize: Int): IntArray {
        val cur = lumaScratchTl.get()
        if (cur != null && cur.size >= minSize && cur.size <= minSize * 4) return cur
        return IntArray(minSize).also { lumaScratchTl.set(it) }
    }

    private fun borrowIntegralBuffer(minSize: Int): IntArray {
        val cur = integralScratchTl.get()
        if (cur != null && cur.size >= minSize && cur.size <= minSize * 4) return cur
        return IntArray(minSize).also { integralScratchTl.set(it) }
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
        if (sourceBitmap.isRecycled || sourceBitmap.width < 16 || sourceBitmap.height < 16) return null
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
        } catch (oom: OutOfMemoryError) {
            releaseThreadScratchBuffers()
            null
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Zero-allocation fast (<0.15ms) 24x10 luma + horizontal edge + bright-white glyph fingerprint.
     * Denser grid prevents collisions during rapid back-and-forth dialogue switches (e.g. GTA V).
     */
    fun computeZoneVisualFingerprint(bitmap: Bitmap): Long {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 8 || h < 4) return 0L
        var hash = -0x340d631b7bdddcdbL
        val cols = 24
        val rows = 10
        var brightWhiteHits = 0
        val rowPixels = borrowRowBuffer(w)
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
                val maxC = max(red, max(green, blue))
                val minC = min(red, min(green, blue))
                val chroma = maxC - minC
                val isBrightWhiteGlyph = luma >= 182 && chroma <= 62
                if (isBrightWhiteGlyph) brightWhiteHits++
                val lumaBucket = luma ushr 3
                val edgeDelta = if (prevLuma >= 0) abs(luma - prevLuma) ushr 4 else 0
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
        val isBusyBackground: Boolean,
        val contrastRange: Int
    )

    /**
     * Ultra-fast (<0.2ms) zero-allocation strided scan detecting:
     * - bright/white/gold text glyphs
     * - dark-on-light UI (in-game smartphones, journals, letters)
     * - high-clutter busy scenes (explosions, foliage, rain, headlights)
     */
    internal fun analyzeZoneTextSignal(bitmap: Bitmap): ZoneTextSignal {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 12 || h < 8) return ZoneTextSignal(false, false, false, 0)
        val sampleRows = 16.coerceAtMost(h)
        val rowPixels = borrowRowBuffer(w)
        val colStep = (w / 56).coerceAtLeast(1)

        var minL = 255
        var maxL = 0
        var lumaSum = 0L
        var totalSamples = 0
        var brightLowChromaCount = 0
        var ultraWhiteCount = 0
        var darkPixelCount = 0
        var strongEdgeCount = 0
        var whitePopEdgeCount = 0
        var midToneEdgeCount = 0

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

                val maxC = max(red, max(green, blue))
                val minC = min(red, min(green, blue))
                val chroma = maxC - minC
                if (l >= 174 && chroma <= 78) brightLowChromaCount++
                if (l >= 238 && chroma <= 28) ultraWhiteCount++
                if (l <= 98) darkPixelCount++
                if (prevL >= 0) {
                    val delta = abs(l - prevL)
                    if (delta >= 28) strongEdgeCount++
                    else if (delta in 10..27) midToneEdgeCount++
                    if (delta >= 14 && (l >= 236 || prevL >= 236)) whitePopEdgeCount++
                }
                prevL = l
                x += colStep
            }
        }
        val avgLuma = if (totalSamples > 0) (lumaSum / totalSamples).toInt() else 0
        val range = (maxL - minL).coerceAtLeast(0)
        val brightRatio = if (totalSamples > 0) brightLowChromaCount.toFloat() / totalSamples else 0f
        val ultraWhiteRatio = if (totalSamples > 0) ultraWhiteCount.toFloat() / totalSamples else 0f
        val busyRatio = if (totalSamples > 0) (strongEdgeCount + midToneEdgeCount).toFloat() / totalSamples else 0f
        val hasDaylightWhiteGlyphs = avgLuma >= 195 &&
            ultraWhiteCount >= 3 &&
            ultraWhiteRatio <= 0.55f &&
            (whitePopEdgeCount >= 2 || range >= 16)
        val hasBrightGlyphs =
            (brightLowChromaCount >= 3 && brightRatio <= 0.88f && (strongEdgeCount >= 2 || range >= 16)) ||
                hasDaylightWhiteGlyphs
        val hasDarkOnLightUi = avgLuma >= 122 && darkPixelCount >= 6 && strongEdgeCount >= 4 && range >= 40
        val isBusyBackground = range >= 42 && busyRatio >= 0.15f && avgLuma in 40..225
        return ZoneTextSignal(
            hasBrightGlyphs = hasBrightGlyphs,
            hasDarkOnLightUi = hasDarkOnLightUi,
            isBusyBackground = isBusyBackground,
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
        } catch (oom: OutOfMemoryError) {
            releaseThreadScratchBuffers()
            null
        } catch (_: Throwable) {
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
     * Builds an optimally scaled bitmap for ML Kit (capped at 1280x288 so hairline borderless
     * subtitles on 720p/1080p frames stay razor-sharp while keeping RAM/CPU light).
     */
    fun prepareScaledSubtitleBitmap(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return source
        val scale = when {
            h < 84 && w < 640 -> 2.0f
            h < 130 && w < 880 -> 1.5f
            else -> 1.0f
        }
        if (scale <= 1.05f) return source
        val targetW = (w * scale).toInt().coerceAtMost(1280)
        val targetH = (h * scale).toInt().coerceAtMost(288)
        return runCatching {
            Bitmap.createScaledBitmap(source, targetW, targetH, true)
        }.getOrDefault(source)
    }

    /**
     * Always upscales subtitle crops 2x before soft anti-aliased stroke isolation
     * (safely bounded at 1280x320 to protect memory) so thin letters (`m`, `d`, `t`, `i`)
     * keep continuous soft gray edges instead of breaking apart under hard thresholding.
     */
    fun upscaleForStrokeIsolation(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return source
        val targetW = (w * 2).coerceAtMost(1280)
        val targetH = (h * 2).coerceAtMost(320)
        if (targetW <= w && targetH <= h) return source
        return runCatching {
            Bitmap.createScaledBitmap(source, targetW, targetH, true)
        }.getOrDefault(source)
    }

    /**
     * OCR Engine v3 Busy-Scene 2D Integral-Image Stroke Isolator:
     * Designed specifically for cluttered backgrounds (foliage in Tomb Raider/RDR2, city traffic & headlights
     * in GTA IV/V, dark fog & flashlights in Resident Evil 7/Village).
     * 1. Builds a 2D Summed-Area Table (Integral Image) of luminance in O(W*H) using reusable ThreadLocal buffers.
     * 2. Computes exact O(1) 2D local neighborhood average around every pixel (radius 9x9) to reject
     *    large uniform bright sky/explosion blobs while cleanly popping thin text strokes.
     * 3. Detects dark drop-shadow halos around game subtitle letters (RDR2, Tomb Raider, RE7/8) AND
     *    borderless white/off-white/gold strokes (GTA V).
     * 4. Suppresses saturated/blown-out background rows (>62% fill) and isolated 1-pixel noise, then
     *    wraps in a 16px pure-white quiet zone so ML Kit reads text right up against crop edges.
     */
    fun buildBusySceneStrokeBitmap(source: Bitmap): Bitmap? {
        val scaled = upscaleForStrokeIsolation(source)
        val w = scaled.width
        val h = scaled.height
        if (w < 12 || h < 8) {
            if (scaled !== source) scaled.recycle()
            return null
        }

        val total = w * h
        val pixels = borrowPixelBuffer(total)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== source) scaled.recycle()

        val luma = borrowLumaBuffer(total)
        val satW = w + 1
        val sat = borrowIntegralBuffer(satW * (h + 1))
        for (x in 0..w) sat[x] = 0

        for (y in 0 until h) {
            val rowOff = y * w
            val satCurRow = (y + 1) * satW
            val satPrevRow = y * satW
            sat[satCurRow] = 0
            var rowSum = 0
            for (x in 0 until w) {
                val px = pixels[rowOff + x]
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                val yVal = (r * 30 + g * 59 + b * 11) / 100
                luma[rowOff + x] = yVal
                rowSum += yVal
                sat[satCurRow + x + 1] = sat[satPrevRow + x + 1] + rowSum
            }
        }

        val mask = BooleanArray(total)
        val rowHitCounts = IntArray(h)
        val radius = 9
        var totalHits = 0

        for (y in 0 until h) {
            val rowOff = y * w
            val y1 = (y - radius).coerceAtLeast(0)
            val y2 = (y + radius + 1).coerceAtMost(h)
            val satY1 = y1 * satW
            val satY2 = y2 * satW
            val boxH = y2 - y1
            var rowHits = 0

            for (x in 0 until w) {
                val idx = rowOff + x
                val yVal = luma[idx]
                if (yVal < 152) continue

                val px = pixels[idx]
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                val chroma = maxC - minC

                val x1 = (x - radius).coerceAtLeast(0)
                val x2 = (x + radius + 1).coerceAtMost(w)
                val area = boxH * (x2 - x1)
                val localSum = sat[satY2 + x2] - sat[satY1 + x2] - sat[satY2 + x1] + sat[satY1 + x1]
                val localAvg2D = localSum / area
                val localContrast = yVal - localAvg2D

                // Check 2px neighborhood for a subtle dark outline / shadow halo (common in RDR2/Tomb Raider/RE)
                val hasDarkHalo = (x >= 2 && luma[idx - 2] < yVal - 30) ||
                    (x + 2 < w && luma[idx + 2] < yVal - 30) ||
                    (y >= 2 && luma[idx - 2 * w] < yVal - 30) ||
                    (y + 2 < h && luma[idx + 2 * w] < yVal - 30)

                val isCrispWhiteStroke = yVal >= 186 && chroma <= 62 && (localContrast >= 11 || hasDarkHalo)
                // Ultra-bright pure white borderless GTA V text over sunlit sky/concrete/headlights
                val isUltraBrightOnSky = yVal >= 228 && chroma <= 34 && (localContrast >= 6 || hasDarkHalo)
                val isLocalPopStroke = yVal >= 164 && chroma <= 68 && localContrast >= 22
                val isWarmGoldSubtitle = yVal >= 170 && r >= 184 && g >= 164 && (r - b) in 16..140 &&
                    (localContrast >= 18 || hasDarkHalo)
                val isCyanOrMintHud = yVal >= 160 && g >= 168 && b >= 162 && localContrast >= 24

                if (isCrispWhiteStroke || isUltraBrightOnSky || isLocalPopStroke || isWarmGoldSubtitle || isCyanOrMintHud) {
                    mask[idx] = true
                    rowHits++
                    totalHits++
                }
            }
            rowHitCounts[y] = rowHits
        }

        val coverage = totalHits.toFloat() / total.toFloat()
        if (totalHits < 12 || coverage > 0.78f) {
            return null
        }

        val pad = QUIET_ZONE_PX
        val outW = w + pad * 2
        val outH = h + pad * 2
        val outPixels = IntArray(outW * outH) { 0xFFFFFFFF.toInt() }
        val maxRowBlobHits = (w * 0.64f).toInt().coerceAtLeast(24)

        var renderedPixels = 0
        for (y in 1 until h - 1) {
            // Suppress solid bright sky/explosion horizontal bars that are too dense to be text
            if (rowHitCounts[y] > maxRowBlobHits) continue
            val rowOff = y * w
            val outRowOff = (y + pad) * outW + pad
            for (x in 1 until w - 1) {
                val idx = rowOff + x
                if (mask[idx]) {
                    val hasNeighbor = mask[idx - 1] || mask[idx + 1] || mask[idx - w] || mask[idx + w]
                    if (hasNeighbor) {
                        // Soft anti-aliased core stroke in 0..55 (darker for brighter glyph pixels)
                        val yVal = luma[idx]
                        val coreGray = ((255 - yVal).coerceIn(0, 103) * 55 / 103).coerceIn(0, 55)
                        outPixels[outRowOff + x] = (0xFF shl 24) or (coreGray shl 16) or (coreGray shl 8) or coreGray
                        renderedPixels++
                        // Soft anti-aliased halo edge in 80..210 on 255 white background
                        renderSoftHaloNeighbors(idx, x, y, w, h, pad, outW, mask, luma, outPixels)
                    }
                }
            }
        }
        if (renderedPixels < 10) return null

        return Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888).apply {
            setPixels(outPixels, 0, outW, 0, 0, outW, outH)
        }
    }

    private fun renderSoftHaloNeighbors(
        idx: Int,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        pad: Int,
        outW: Int,
        mask: BooleanArray,
        luma: IntArray,
        outPixels: IntArray
    ) {
        val offsets = intArrayOf(-1, 1, -w, w)
        val dx = intArrayOf(-1, 1, 0, 0)
        val dy = intArrayOf(0, 0, -1, 1)
        for (k in 0..3) {
            val nIdx = idx + offsets[k]
            if (mask[nIdx]) continue
            val ny = luma[nIdx]
            if (ny < 95) continue
            // Map neighbor luminance (240..95) smoothly to halo gray (80..210)
            val ratio = ((240 - ny).coerceIn(0, 145)) / 145f
            val haloGray = (80 + (ratio * 130f).toInt()).coerceIn(80, 210)
            val outPos = (y + dy[k] + pad) * outW + (x + dx[k] + pad)
            val existingGray = outPixels[outPos] and 0xFF
            if (haloGray < existingGray) {
                outPixels[outPos] = (0xFF shl 24) or (haloGray shl 16) or (haloGray shl 8) or haloGray
            }
        }
    }

    /**
     * Specialized high-speed preprocessor for borderless white / off-white / light-yellow game subtitles
     * (e.g., GTA V white dialogue over bright sky, asphalt, or headlights without a dark outline).
     */
    fun buildWhiteSubtitleEnhancedBitmap(source: Bitmap): Bitmap? {
        val scaled = upscaleForStrokeIsolation(source)
        val w = scaled.width
        val h = scaled.height
        if (w < 12 || h < 8) {
            if (scaled !== source) scaled.recycle()
            return null
        }
        val total = w * h
        val pixels = borrowPixelBuffer(total)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== source) scaled.recycle()

        val luma = borrowLumaBuffer(total)
        val mask = BooleanArray(total)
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
                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                val chroma = maxC - minC

                val left = (x - localRadius).coerceAtLeast(0)
                val right = (x + localRadius + 1).coerceAtMost(w)
                val localAvg = (rowPrefix[right] - rowPrefix[left]) / (right - left)

                val isWhiteGlyph = yVal >= 190 && chroma <= 60 && (rowAvg < 212 || yVal >= localAvg + 8)
                val isPureWhiteOnBrightDaylight = yVal >= 232 && chroma <= 30 && yVal >= localAvg + 6
                val isLocalWhitePop = yVal >= 172 && chroma <= 56 && (yVal - localAvg) >= 20
                val isWarmSubtitleGlyph = yVal >= 180 && r >= 190 && g >= 178 && b >= 106 && (r - b) <= 112 &&
                    (yVal >= brightPeakThreshold || yVal >= localAvg + 18)
                val isStrongLocalPeak = yVal >= brightPeakThreshold && chroma <= 74 && yVal >= localAvg + 14

                if (isWhiteGlyph || isPureWhiteOnBrightDaylight || isLocalWhitePop || isWarmSubtitleGlyph || isStrongLocalPeak) {
                    mask[idx] = true
                    brightCount++
                }
            }
        }

        val coverage = brightCount.toFloat() / total.toFloat()
        if (brightCount < 12 || coverage > 0.80f) {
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
                        val yVal = luma[idx]
                        val coreGray = ((255 - yVal).coerceIn(0, 95) * 55 / 95).coerceIn(0, 55)
                        outPixels[outRowOff + x] = (0xFF shl 24) or (coreGray shl 16) or (coreGray shl 8) or coreGray
                        renderSoftHaloNeighbors(idx, x, y, w, h, pad, outW, mask, luma, outPixels)
                    }
                }
            }
        }

        return Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888).apply {
            setPixels(outPixels, 0, outW, 0, 0, outW, outH)
        }
    }

    /**
     * Secondary fallback for bright-background UI boxes (e.g. GTA V smartphone, RDR2 letters/journal,
     * Resident Evil notes/documents where dark text sits on a bright paper/screen background).
     */
    fun buildLocalContrastEnhancedBitmap(source: Bitmap): Bitmap? {
        val scaled = prepareScaledSubtitleBitmap(source)
        val w = scaled.width
        val h = scaled.height
        if (w < 12 || h < 8) {
            if (scaled !== source) scaled.recycle()
            return null
        }
        val total = w * h
        val pixels = borrowPixelBuffer(total)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== source) scaled.recycle()

        var minL = 255
        var maxL = 0
        val luma = borrowLumaBuffer(total)
        for (i in 0 until total) {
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

    private suspend fun runMlKitOnBitmap(
        bitmap: Bitmap,
        recycleWhenDone: Boolean
    ): com.google.mlkit.vision.text.Text? {
        val handedToTask = AtomicBoolean(false)
        fun recycleIfOwned() {
            if (recycleWhenDone && !bitmap.isRecycled) {
                runCatching { bitmap.recycle() }
            }
        }

        if (bitmap.isRecycled) {
            return null
        }

        return try {
            withTimeoutOrNull(MLKIT_MUTEX_WAIT_MS) {
                mlKitMutex.withLock {
                    if (bitmap.isRecycled) {
                        return@withLock null
                    }
                    val inputImage = InputImage.fromBitmap(bitmap, 0)
                    withTimeoutOrNull(MLKIT_TASK_TIMEOUT_MS) {
                        suspendCancellableCoroutine { cont ->
                            val task = recognizer.process(inputImage)
                            handedToTask.set(true)
                            task.addOnSuccessListener { parsed ->
                                if (cont.isActive) cont.resume(parsed)
                            }
                                .addOnFailureListener { exc ->
                                    if (cont.isActive) cont.resumeWithException(exc)
                                }
                                .addOnCanceledListener {
                                    if (cont.isActive) cont.resumeWithException(CancellationException("ML Kit OCR canceled"))
                                }
                                .addOnCompleteListener {
                                    recycleIfOwned()
                                }
                        }
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } finally {
            // Only recycle eagerly if we never submitted to ML Kit's async native executor.
            // Once submitted, addOnCompleteListener owns recycling so a timed-out native call cannot hit a recycled Bitmap.
            if (!handedToTask.get()) {
                recycleIfOwned()
            }
        }
    }

    /**
     * Scores OCR candidates so a complete clean busy-scene read always beats a truncated 6-char raw read.
     */
    internal fun scoreOcrCandidate(text: String?): Int {
        if (text.isNullOrBlank()) return 0
        val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        val cleanWords = words.count { w ->
            val letters = w.count { it in 'A'..'Z' || it in 'a'..'z' }
            letters >= 2 && letters * 2 >= w.length
        }
        val letters = text.count { it.isLetter() }
        val noise = text.count { !it.isLetterOrDigit() && !it.isWhitespace() && it !in ".,?!':;-\"()" }
        return cleanWords * 14 + letters * 2 - noise * 6
    }

    suspend fun recognizeBitmapText(
        bitmap: Bitmap,
        sourceLanguage: String,
        targetLanguage: String = "Persian",
        whiteSubtitleBoost: Boolean = true
    ): String? {
        if (bitmap.isRecycled || bitmap.width < 12 || bitmap.height < 8) {
            return null
        }
        val signal = analyzeZoneTextSignal(bitmap)
        if (signal.contrastRange < 12) {
            return null
        }

        // Pass 1: Smart-scaled original crop
        val scaledPrimary = prepareScaledSubtitleBitmap(bitmap)
        val visionPrimary = runMlKitOnBitmap(scaledPrimary, recycleWhenDone = scaledPrimary !== bitmap)
        val primaryText = visionPrimary?.let {
            cleanAndFilterOcrText(extractStableOrderedText(it), sourceLanguage, targetLanguage)
        }

        val primaryScore = scoreOcrCandidate(primaryText)
        val primarySuspiciousRatio = suspiciousTokenRatio(primaryText)
        // Trigger enhanced passes not only on empty/corrupted reads, but also when a bright/busy
        // scene returns a suspiciously short/truncated sentence (common with white borderless GTA V text).
        val needsHeavyFallback = primaryText.isNullOrBlank() ||
            primarySuspiciousRatio >= HEAVY_FALLBACK_SUSPICIOUS_RATIO ||
            hasBrokenHyphenArtifact(primaryText) ||
            (primaryScore < 58 && (signal.hasBrightGlyphs || signal.isBusyBackground))
        if (!whiteSubtitleBoost || !needsHeavyFallback) {
            return primaryText
        }

        var bestCandidate = primaryText
        var bestScore = primaryScore

        // Run Pass 2 (2D Integral-Image Busy-Scene) and Pass 3 (Borderless White Daylight Pop)
        // in PARALLEL so recall skyrockets with almost zero extra latency!
        val parallelCandidates = coroutineScope {
            val busyJob = if (signal.hasBrightGlyphs || signal.isBusyBackground) {
                async {
                    val busyIsolated = buildBusySceneStrokeBitmap(bitmap) ?: return@async null
                    val visionBusy = runMlKitOnBitmap(busyIsolated, recycleWhenDone = true) ?: return@async null
                    cleanAndFilterOcrText(extractStableOrderedText(visionBusy), sourceLanguage, targetLanguage)
                }
            } else null

            val whiteJob = if (signal.hasBrightGlyphs) {
                async {
                    val whiteIsolated = buildWhiteSubtitleEnhancedBitmap(bitmap) ?: return@async null
                    val visionWhite = runMlKitOnBitmap(whiteIsolated, recycleWhenDone = true) ?: return@async null
                    cleanAndFilterOcrText(extractStableOrderedText(visionWhite), sourceLanguage, targetLanguage)
                }
            } else null

            listOfNotNull(busyJob?.await(), whiteJob?.await())
        }

        for (candidate in parallelCandidates) {
            val candScore = scoreOcrCandidate(candidate)
            if (candScore > bestScore + 3) {
                bestCandidate = candidate
                bestScore = candScore
            }
        }

        // Pass 4: Local contrast stretch fallback (only on bright paper/smartphone/letter UI crops)
        if (signal.hasDarkOnLightUi && bestScore < 40) {
            val contrastEnhanced = buildLocalContrastEnhancedBitmap(bitmap)
            if (contrastEnhanced != null) {
                val visionContrast = runMlKitOnBitmap(contrastEnhanced, recycleWhenDone = true)
                if (visionContrast != null) {
                    val contrastText = cleanAndFilterOcrText(extractStableOrderedText(visionContrast), sourceLanguage, targetLanguage)
                    val contrastScore = scoreOcrCandidate(contrastText)
                    if (contrastScore > bestScore + 3) {
                        bestCandidate = contrastText
                    }
                }
            }
        }

        return bestCandidate
    }

    private val CHOICE_OPTION_LINE_REGEX = Regex(
        "^(?:\\d+[.)]|\\([A-Za-z0-9]\\)|\\[[A-Za-z0-9]\\]|[A-D][.)]|[-•])\\s+\\S+.*$"
    )

    /**
     * Line normalization with Dialogue-Choice preservation:
     * - Filters tiny UI noise fragments when large subtitle text dominates
     * - Sorts lines top-to-bottom, left-to-right cleanly
     * - Preserves newline separation when lines are numbered/labeled Dialogue Choices (1. / 2. / A) / B))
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
            } else if (abs(boxA.top - boxB.top) <= rowTolerance) {
                boxA.left.compareTo(boxB.left)
            } else {
                boxA.top.compareTo(boxB.top)
            }
        }

        val cleanedLines = sorted.mapNotNull { line ->
            stripLeadingUiIconNoise(line.text.trim()).takeIf { it.isNotEmpty() }
        }
        val isChoiceBlock = cleanedLines.count { CHOICE_OPTION_LINE_REGEX.matches(it) } >= 2
        if (isChoiceBlock) {
            return cleanedLines.joinToString("\n")
        }

        val merged = StringBuilder()
        for (cleanedLine in cleanedLines) {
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
     * while preserving clean multi-line Dialogue Choices when detected.
     */
    fun cleanAndFilterOcrText(
        raw: String,
        sourceLanguage: String = "English",
        targetLanguage: String = "Persian"
    ): String? {
        if (raw.isBlank()) return null

        // Preserve structured multi-line dialogue choices (e.g., "1. Spare him\n2. Walk away")
        val rawLines = raw.replace("\r\n", "\n").lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (rawLines.size >= 2 && rawLines.count { CHOICE_OPTION_LINE_REGEX.matches(it) } >= 2) {
            val cleanedChoiceLines = rawLines.mapNotNull { line ->
                val prefixMatch = Regex("^(\\d+[.)]|[A-D][.)])\\s+").find(line)
                val prefix = prefixMatch?.groupValues?.getOrNull(1)?.let { "$it " } ?: ""
                val body = if (prefixMatch != null) line.substring(prefixMatch.range.last + 1) else line
                val cleanBody = cleanSingleLineOcrText(body, sourceLanguage, targetLanguage)
                cleanBody?.let { "$prefix$it" }
            }
            if (cleanedChoiceLines.size >= 2) {
                return cleanedChoiceLines.joinToString("\n")
            }
        }

        return cleanSingleLineOcrText(raw, sourceLanguage, targetLanguage)
    }

    private fun cleanSingleLineOcrText(
        raw: String,
        sourceLanguage: String,
        targetLanguage: String
    ): String? {
        val preNormalized = raw
            .replace("-\n", "")
            .replace('\n', ' ')
            .replace('\r', ' ')
            .replace(BRACKETED_HUD_KEY_REGEX, " ")
            .replace(HUD_METRIC_REGEX, " ")
            .replace(CLOCK_TIMER_REGEX, " ")
            .replace(SLASH_RATIO_REGEX, " ")
            .replace(Regex("[|_~^`•●◆▪▫@#$%&*=+<>\\\\/\\[\\]{}]+"), " ")
            .replace(Regex("([?!؟])\\1+"), "$1")
            .replace(Regex("[?!؟]{2,}"), "?")
            .replace(Regex("\\s{2,}"), " ")
            .trim()

        val filteredTokens = preNormalized.split(' ')
            .map { token -> token.trimStart('?', '!', '؟', '.', ',', ':', ';', '-', '«', '»') }
            .filter { token -> token.any { it.isLetterOrDigit() } }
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
            if (multiLetterWords.isEmpty()) return null
            if (words.size >= 3 && multiLetterWords.size * 2 < words.size) return null
            if (words.size == 1) {
                val rawTok = words[0].trim()
                val pure = rawTok.lowercase().filter { it in 'a'..'z' }
                val hasTerminalPunct = rawTok.endsWith('.') || rawTok.endsWith('!') ||
                    rawTok.endsWith('?') || rawTok.endsWith('…')
                val isAllLowercase = pure.isNotEmpty() && rawTok.filter { it in 'A'..'Z' || it in 'a'..'z' }.all { it in 'a'..'z' }
                if (pure.length < 2 || (pure.length == 2 && pure !in KNOWN_SHORT_DIALOGUE_WORDS) || pure in IGNORED_HUD_ACRONYMS) {
                    return null
                }
                // Reject single-token lowercase background/asphalt gibberish <= 8 chars without terminal punctuation
                // while preserving real dialogue cues like "Whoa.", "Franklin!", "Hello", or "OK".
                if (isAllLowercase && pure.length <= 8 && !hasTerminalPunct) {
                    return null
                }
            }
            // Reject multi-word frames where >= 25% of tokens are vowelless/broken OCR artifacts
            // (validCount * 4 <= words.size * 3).
            if (words.size >= 2) {
                val validCount = words.count { !isSuspiciousOcrToken(it) }
                if (validCount * 4 <= words.size * 3) {
                    return null
                }
            }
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

    private const val HEAVY_FALLBACK_SUSPICIOUS_RATIO = 0.25f
    private val BROKEN_HYPHEN_ARTIFACT_REGEX = Regex("(?:\\w*\\d\\w*-\\w+|\\w+-\\d\\w*|[A-Za-z0-9]{2,}-$)")

    /**
     * Returns true when [text] contains broken-hyphen OCR artifacts such as `3r-rup` or trailing `-`.
     */
    fun hasBrokenHyphenArtifact(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        return text.trim().split(Regex("\\s+")).any { tok ->
            val cleaned = tok.trimStart('"', '\'', '(', '[').trimEnd('"', '\'', ')', ']', '.', ',', '!', '?')
            cleaned.endsWith('-') || BROKEN_HYPHEN_ARTIFACT_REGEX.containsMatchIn(cleaned)
        }
    }

    /**
     * Identifies suspicious/broken OCR tokens:
     * - letter+digit mixes (e.g. `3r-rup`, `h0me`, `t3st`)
     * - internal punctuation (excluding simple apostrophe contractions or clean word-word hyphens)
     * - mid-word case switches (lowercase -> uppercase mid-token, e.g. `haT`, `foO`)
     * - vowelless >= 4-char tokens (e.g. `xkqz`, `bght`)
     * - trailing `-`
     */
    fun isSuspiciousOcrToken(rawToken: String): Boolean {
        val trimmed = rawToken.trim().trimStart('"', '\'', '(', '[', '«', '“')
            .trimEnd('"', '\'', ')', ']', '»', '”', '.', ',', '!', '?', '…', ':', ';')
        if (trimmed.isEmpty()) return false
        if (trimmed.endsWith('-')) return true

        var hasLetter = false
        var hasDigit = false
        var sawLowercase = false
        var hasMidWordCaseSwitch = false
        var hasInternalBadPunct = false
        var lettersOnlyCount = 0
        var hasVowel = false

        for (i in trimmed.indices) {
            val ch = trimmed[i]
            when {
                ch in 'a'..'z' -> {
                    hasLetter = true
                    sawLowercase = true
                    lettersOnlyCount++
                    if (ch in "aeiouy") hasVowel = true
                }
                ch in 'A'..'Z' -> {
                    hasLetter = true
                    lettersOnlyCount++
                    if (sawLowercase) hasMidWordCaseSwitch = true
                    if (ch in "AEIOUY") hasVowel = true
                }
                ch in '0'..'9' -> {
                    hasDigit = true
                }
                ch == '\'' || ch == '’' -> {
                    // Allow normal apostrophe contractions like don't, I'm, we're
                    if (i == 0 || i == trimmed.lastIndex) hasInternalBadPunct = true
                }
                ch == '-' -> {
                    // Internal hyphen allowed only between pure letter segments
                    if (i == 0 || i == trimmed.lastIndex) hasInternalBadPunct = true
                }
                else -> {
                    if (i > 0 && i < trimmed.lastIndex) hasInternalBadPunct = true
                }
            }
        }

        if (hasLetter && hasDigit) return true
        if (hasInternalBadPunct) return true
        if (hasMidWordCaseSwitch) return true
        if (hasLetter && !hasDigit && lettersOnlyCount >= 4 && !hasVowel) {
            return true
        }
        return false
    }

    /**
     * Returns the fraction of whitespace-separated tokens in [text] flagged by [isSuspiciousOcrToken].
     */
    fun suspiciousTokenRatio(text: String?): Float {
        if (text.isNullOrBlank()) return 1f
        val tokens = text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return 1f
        val suspicious = tokens.count { isSuspiciousOcrToken(it) }
        return suspicious.toFloat() / tokens.size.toFloat()
    }

    /**
     * Returns true if any token in [text] looks like a broken/corrupted OCR artifact.
     */
    fun hasSuspiciousOcrTokens(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        return text.trim().split(Regex("\\s+")).any { it.isNotBlank() && isSuspiciousOcrToken(it) }
    }

    private val KNOWN_SHORT_DIALOGUE_WORDS = setOf("ok", "no", "go", "hi", "up", "in", "on", "me")
    private val KNOWN_SHORT_HUD_WORDS = setOf("npc", "rpg", "pvp", "tv", "ok", "pm", "am")
    private val IGNORED_HUD_ACRONYMS = setOf(
        "fps", "hdr", "hud", "dlc", "rtx", "dlss", "fsr", "cpu", "gpu", "ram", "ssd",
        "rgb", "usb", "hdmi", "vrr", "allm", "pov", "afk", "exp", "atk", "def", "lvl",
        "btn", "sfx", "bgm", "lcd", "led", "oled", "wifi", "lan", "wan", "nat", "ping"
    )
}
