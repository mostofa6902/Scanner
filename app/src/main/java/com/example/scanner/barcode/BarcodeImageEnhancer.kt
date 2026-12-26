package com.example.scanner.barcode

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import kotlin.math.abs

/**
 * Pure-Android image restoration utilities optimized for difficult barcodes:
 * laminated Bangladesh NID PDF417 cards with diagonal shadows, glossy glare,
 * slight camera tilt, soft optical focus, and ink bleed.
 */
object BarcodeImageEnhancer {

    /**
     * Automatically locates horizontal high-transition-density bands (typical of PDF417 and 1D barcodes)
     * in O(sampleW * sampleH) time (~2-4 ms). Returns padded Rects sorted by strongest signal first.
     */
    fun detectBarcodeBands(bitmap: Bitmap, maxBands: Int = 3): List<Rect> {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 120 || h < 120) return emptyList()

        val sw = minOf(w, 280)
        val sh = ((h.toFloat() / w) * sw).toInt().coerceIn(80, 420)
        val small = Bitmap.createScaledBitmap(bitmap, sw, sh, false)
        val pixels = IntArray(sw * sh)
        small.getPixels(pixels, 0, sw, 0, 0, sw, sh)
        if (!small.isRecycled && small !== bitmap) small.recycle()

        val rowScore = FloatArray(sh)
        val xStart = (sw * 0.04f).toInt()
        val xEnd = (sw * 0.96f).toInt()
        for (y in 0 until sh) {
            val rowOffset = y * sw
            var transitions = 0f
            var prevLum = 0
            for (x in xStart until xEnd) {
                val p = pixels[rowOffset + x]
                val lum = (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
                if (x > xStart) {
                    val diff = abs(lum - prevLum)
                    if (diff >= 18) transitions += diff.coerceAtMost(90)
                }
                prevLum = lum
            }
            rowScore[y] = transitions / (xEnd - xStart).coerceAtLeast(1)
        }

        // Smooth row scores slightly to merge adjacent barcode rows into continuous bands
        val smooth = FloatArray(sh)
        val win = 2
        for (y in 0 until sh) {
            var sum = 0f
            var cnt = 0
            for (k in (y - win).coerceAtLeast(0)..(y + win).coerceAtMost(sh - 1)) {
                sum += rowScore[k]
                cnt++
            }
            smooth[y] = sum / cnt.coerceAtLeast(1)
        }

        val maxScore = smooth.maxOrNull() ?: 0f
        if (maxScore < 6f) return emptyList()

        // Find distinct peaks separated by at least 12% of image height
        val threshold = maxScore * 0.56f
        val used = BooleanArray(sh)
        val results = mutableListOf<Rect>()
        val scaleY = h.toFloat() / sh.toFloat()

        repeat(maxBands) {
            var bestY = -1
            var bestVal = threshold
            for (y in 0 until sh) {
                if (!used[y] && smooth[y] > bestVal) {
                    bestVal = smooth[y]
                    bestY = y
                }
            }
            if (bestY < 0) return@repeat

            // Expand contiguous band around peak
            var top = bestY
            while (top > 0 && smooth[top - 1] >= bestVal * 0.45f) top--
            var bottom = bestY
            while (bottom < sh - 1 && smooth[bottom + 1] >= bestVal * 0.45f) bottom++

            val bandH = (bottom - top + 1).coerceAtLeast(1)
            val padY = maxOf((bandH * 0.55f).toInt(), (sh * 0.055f).toInt())
            val origTop = ((top - padY).coerceAtLeast(0) * scaleY).toInt().coerceIn(0, h - 1)
            val origBottom = ((bottom + padY).coerceAtMost(sh - 1) * scaleY).toInt().coerceIn(origTop + 1, h)
            results.add(Rect(0, origTop, w, origBottom))

            // Suppress neighbors so the next peak selects a different region
            val suppressStart = (top - (sh * 0.09f).toInt()).coerceAtLeast(0)
            val suppressEnd = (bottom + (sh * 0.09f).toInt()).coerceAtMost(sh - 1)
            for (y in suppressStart..suppressEnd) used[y] = true
        }

        return results
    }

    /**
     * Computes a fast strided Laplacian sharpness variance on a raw camera Y-plane center band.
     * Takes < 0.5ms. Low score (< ~180) strongly indicates an out-of-focus frame.
     */
    fun computeSharpnessScore(
        yBytes: ByteArray,
        width: Int,
        height: Int
    ): Float {
        if (width < 64 || height < 64 || yBytes.size < width * height) return 500f
        val xStart = width / 5
        val xEnd = width * 4 / 5
        val yStart = height / 4
        val yEnd = height * 3 / 4
        val step = (minOf(width, height) / 48).coerceIn(4, 16)

        var sum = 0.0
        var sumSq = 0.0
        var count = 0
        var y = yStart + step
        while (y < yEnd - step) {
            val row = y * width
            var x = xStart + step
            while (x < xEnd - step) {
                val c = yBytes[row + x].toInt() and 0xFF
                val l = yBytes[row + x - step].toInt() and 0xFF
                val r = yBytes[row + x + step].toInt() and 0xFF
                val u = yBytes[row - step * width + x].toInt() and 0xFF
                val d = yBytes[row + step * width + x].toInt() and 0xFF
                val lap = (4 * c - l - r - u - d).toDouble()
                sum += lap
                sumSq += lap * lap
                count++
                x += step
            }
            y += step
        }
        if (count == 0) return 500f
        val mean = sum / count
        return (sumSq / count - mean * mean).toFloat().coerceAtLeast(0f)
    }

    fun rotateBitmap(source: Bitmap, degrees: Float): Bitmap {
        if (degrees % 360f == 0f) return source
        val matrix = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    /**
     * Rotates a cropped barcode strip by a small deskew angle using a pure white background
     * so quiet zones remain clean (never dark triangles in the corners).
     */
    fun createDeskewedBitmap(source: Bitmap, degrees: Float): Bitmap {
        if (abs(degrees) < 0.05f) return source
        val rad = Math.toRadians(abs(degrees).toDouble())
        val cos = Math.cos(rad)
        val sin = Math.sin(rad)
        val outW = (source.width * cos + source.height * sin).toInt().coerceAtLeast(1)
        val outH = (source.width * sin + source.height * cos).toInt().coerceAtLeast(1)
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        val matrix = Matrix().apply {
            postTranslate(-source.width / 2f, -source.height / 2f)
            postRotate(degrees)
            postTranslate(outW / 2f, outH / 2f)
        }
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        canvas.drawBitmap(source, matrix, paint)
        return out
    }

    /**
     * Adds a crisp white quiet-zone border around a cropped barcode strip so printed card borders
     * do not merge with PDF417 start/stop bar patterns.
     */
    fun addQuietZonePadding(src: Bitmap, padXFraction: Float = 0.045f, padYFraction: Float = 0.14f): Bitmap {
        val padX = (src.width * padXFraction).toInt().coerceIn(18, 96)
        val padY = (src.height * padYFraction).toInt().coerceIn(18, 72)
        val out = Bitmap.createBitmap(src.width + padX * 2, src.height + padY * 2, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(src, padX.toFloat(), padY.toFloat(), null)
        return out
    }

    fun stretchVertically(src: Bitmap, factor: Float = 1.38f): Bitmap {
        val targetH = (src.height * factor).toInt().coerceIn(src.height + 1, 2400)
        return Bitmap.createScaledBitmap(src, src.width, targetH, true)
    }

    fun createHighContrastBitmap(src: Bitmap, contrast: Float = 1.65f, brightness: Float = 0f): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val translate = (-0.5f * contrast + 0.5f) * 255f + brightness
        val grayscale = ColorMatrix().apply { setSaturation(0f) }
        val contrastMatrix = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, translate,
                0f, contrast, 0f, 0f, translate,
                0f, 0f, contrast, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )
        grayscale.postConcat(contrastMatrix)
        paint.colorFilter = ColorMatrixColorFilter(grayscale)
        canvas.drawBitmap(src, 0f, 0f, paint)
        return out
    }

    /**
     * Local background-illumination normalization (Retinex-style division using an integral image).
     * Completely neutralizes diagonal shadows and glossy lamination reflections while keeping
     * soft grayscale gradients intact for both ML Kit and ZXing binarizers.
     */
    fun createIlluminationNormalizedBitmap(src: Bitmap, contrastBoost: Float = 1.45f): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)

        val gray = IntArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            gray[i] = (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
        }

        val integral = LongArray(w * h)
        for (y in 0 until h) {
            var rowSum = 0L
            val rowOffset = y * w
            for (x in 0 until w) {
                rowSum += gray[rowOffset + x]
                integral[rowOffset + x] = if (y == 0) rowSum else integral[rowOffset - w + x] + rowSum
            }
        }

        val radius = (minOf(w, h) / 7).coerceIn(22, 95)
        for (y in 0 until h) {
            val y1 = (y - radius).coerceAtLeast(0)
            val y2 = (y + radius).coerceAtMost(h - 1)
            val rowOffset = y * w
            for (x in 0 until w) {
                val x1 = (x - radius).coerceAtLeast(0)
                val x2 = (x + radius).coerceAtMost(w - 1)
                val count = ((x2 - x1 + 1) * (y2 - y1 + 1)).toLong()
                var sum = integral[y2 * w + x2]
                if (y1 > 0) sum -= integral[(y1 - 1) * w + x2]
                if (x1 > 0) sum -= integral[y2 * w + (x1 - 1)]
                if (y1 > 0 && x1 > 0) sum += integral[(y1 - 1) * w + (x1 - 1)]
                val bg = (sum / count).toInt().coerceAtLeast(24)
                val rawNorm = (gray[rowOffset + x] * 228) / bg
                val boosted = ((rawNorm - 148f) * contrastBoost + 148f).toInt().coerceIn(0, 255)
                pixels[rowOffset + x] = (0xFF shl 24) or (boosted shl 16) or (boosted shl 8) or boosted
            }
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    /**
     * Fast 3x3 unsharp-mask / luminance sharpening filter.
     * Pops open thin light-grey gaps between ink-bled bars in dense soft-focus PDF417 barcodes.
     */
    fun createUnsharpMaskBitmap(src: Bitmap, amount: Float = 1.65f): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)

        val gray = IntArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            gray[i] = (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
        }

        val outPixels = IntArray(w * h)
        for (y in 0 until h) {
            val yUp = (y - 1).coerceAtLeast(0)
            val yDown = (y + 1).coerceAtMost(h - 1)
            val row = y * w
            val rowUp = yUp * w
            val rowDown = yDown * w
            for (x in 0 until w) {
                val xLeft = (x - 1).coerceAtLeast(0)
                val xRight = (x + 1).coerceAtMost(w - 1)
                val center = gray[row + x]
                val blur = (
                    gray[rowUp + xLeft] + gray[rowUp + x] * 2 + gray[rowUp + xRight] +
                        gray[row + xLeft] * 2 + center * 4 + gray[row + xRight] * 2 +
                        gray[rowDown + xLeft] + gray[rowDown + x] * 2 + gray[rowDown + xRight]
                    ) / 16
                val sharp = (center + amount * (center - blur)).toInt().coerceIn(0, 255)
                outPixels[row + x] = (0xFF shl 24) or (sharp shl 16) or (sharp shl 8) or sharp
            }
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(outPixels, 0, w, 0, 0, w, h)
        return out
    }

    /**
     * Bradley-Roth integral-image local adaptive threshold (O(W*H)).
     * Lower tPercent (6-8) keeps thin white gaps open on soft/ink-bled laminated prints;
     * higher tPercent (14-20) recovers faint or low-contrast prints.
     */
    fun createAdaptiveThresholdBitmap(
        src: Bitmap,
        tPercent: Int = 12,
        customRadius: Int = -1
    ): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)

        val gray = IntArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            gray[i] = (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
        }

        val integral = LongArray(w * h)
        for (y in 0 until h) {
            var rowSum = 0L
            val rowOffset = y * w
            for (x in 0 until w) {
                rowSum += gray[rowOffset + x]
                integral[rowOffset + x] = if (y == 0) rowSum else integral[rowOffset - w + x] + rowSum
            }
        }

        val radius = if (customRadius > 0) customRadius else (minOf(w, h) / 14).coerceIn(10, 42)
        val factor = 100 - tPercent
        for (y in 0 until h) {
            val y1 = (y - radius).coerceAtLeast(0)
            val y2 = (y + radius).coerceAtMost(h - 1)
            val rowOffset = y * w
            for (x in 0 until w) {
                val x1 = (x - radius).coerceAtLeast(0)
                val x2 = (x + radius).coerceAtMost(w - 1)
                val count = ((x2 - x1 + 1) * (y2 - y1 + 1)).toLong()
                var sum = integral[y2 * w + x2]
                if (y1 > 0) sum -= integral[(y1 - 1) * w + x2]
                if (x1 > 0) sum -= integral[y2 * w + (x1 - 1)]
                if (y1 > 0 && x1 > 0) sum += integral[(y1 - 1) * w + (x1 - 1)]
                pixels[rowOffset + x] = if (gray[rowOffset + x] * count * 100L <= sum * factor) {
                    0xFF000000.toInt()
                } else {
                    0xFFFFFFFF.toInt()
                }
            }
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    fun createCrispThresholdBitmap(src: Bitmap): Bitmap {
        val sampleW = src.width.coerceAtMost(120)
        val sampleH = src.height.coerceAtMost(120)
        val small = Bitmap.createScaledBitmap(src, sampleW, sampleH, false)
        val samplePixels = IntArray(sampleW * sampleH)
        small.getPixels(samplePixels, 0, sampleW, 0, 0, sampleW, sampleH)
        if (!small.isRecycled && small !== src) small.recycle()

        var lumSum = 0L
        for (p in samplePixels) {
            lumSum += (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
        }
        val avgLum = (lumSum / samplePixels.size.coerceAtLeast(1)).toInt().coerceIn(85, 185)
        val threshold = avgLum - 12

        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) {
            val p = pixels[i]
            val lum = (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
            pixels[i] = if (lum > threshold) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    fun createInvertedBitmap(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val invertMatrix = ColorMatrix(
            floatArrayOf(
                -1f, 0f, 0f, 0f, 255f,
                0f, -1f, 0f, 0f, 255f,
                0f, 0f, -1f, 0f, 255f,
                0f, 0f, 0f, 1f, 0f
            )
        )
        paint.colorFilter = ColorMatrixColorFilter(invertMatrix)
        canvas.drawBitmap(src, 0f, 0f, paint)
        return out
    }

    fun createCenterZoomBitmap(src: Bitmap, fraction: Float = 0.62f): Bitmap {
        val cropW = (src.width * fraction).toInt().coerceIn(100, src.width)
        val cropH = (src.height * fraction).toInt().coerceIn(100, src.height)
        val left = ((src.width - cropW) / 2).coerceIn(0, src.width - cropW)
        val top = ((src.height - cropH) / 2).coerceIn(0, src.height - cropH)
        val cropped = Bitmap.createBitmap(src, left, top, cropW, cropH)
        val targetW = maxOf(cropW, 1400).coerceAtMost(2200)
        val scale = targetW.toFloat() / cropW.coerceAtLeast(1)
        val targetH = (cropH * scale).toInt().coerceAtLeast(1)
        if (targetW == cropW) return cropped
        val scaled = Bitmap.createScaledBitmap(cropped, targetW, targetH, true)
        if (!cropped.isRecycled && cropped !== scaled) cropped.recycle()
        return scaled
    }
}
