package com.example.scanner.nid

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Handles perspective correction (4-corner warp), rotation, and contrast enhancement
 * for Bangladesh NID and Smart Card captures before OCR and barcode scanning.
 */
object ImagePerspectiveProcessor {

    data class CropQuad(
        val topLeft: PointF = PointF(0.06f, 0.18f),
        val topRight: PointF = PointF(0.94f, 0.18f),
        val bottomRight: PointF = PointF(0.94f, 0.82f),
        val bottomLeft: PointF = PointF(0.06f, 0.82f)
    ) {
        fun isFullFrame(): Boolean {
            return topLeft.x <= 0.02f && topLeft.y <= 0.02f &&
                topRight.x >= 0.98f && topRight.y <= 0.02f &&
                bottomRight.x >= 0.98f && bottomRight.y >= 0.98f &&
                bottomLeft.x <= 0.02f && bottomLeft.y >= 0.98f
        }
    }

    fun rotate90(source: Bitmap): Bitmap {
        val matrix = Matrix().apply { postRotate(90f) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    fun warpPerspective(source: Bitmap, quad: CropQuad): Bitmap {
        val w = source.width.toFloat()
        val h = source.height.toFloat()

        val tlX = (quad.topLeft.x * w).coerceIn(0f, w)
        val tlY = (quad.topLeft.y * h).coerceIn(0f, h)
        val trX = (quad.topRight.x * w).coerceIn(0f, w)
        val trY = (quad.topRight.y * h).coerceIn(0f, h)
        val brX = (quad.bottomRight.x * w).coerceIn(0f, w)
        val brY = (quad.bottomRight.y * h).coerceIn(0f, h)
        val blX = (quad.bottomLeft.x * w).coerceIn(0f, w)
        val blY = (quad.bottomLeft.y * h).coerceIn(0f, h)

        val topWidth = hypot(trX - tlX, trY - tlY)
        val bottomWidth = hypot(brX - blX, brY - blY)
        val leftHeight = hypot(blX - tlX, blY - tlY)
        val rightHeight = hypot(brX - trX, brY - trY)

        val targetW = maxOf(topWidth, bottomWidth).roundToInt().coerceIn(320, 2000)
        val targetH = maxOf(leftHeight, rightHeight).roundToInt().coerceIn(200, 1600)

        val srcPoints = floatArrayOf(tlX, tlY, trX, trY, brX, brY, blX, blY)
        val dstPoints = floatArrayOf(
            0f, 0f,
            targetW.toFloat(), 0f,
            targetW.toFloat(), targetH.toFloat(),
            0f, targetH.toFloat()
        )

        val matrix = Matrix()
        val mapped = matrix.setPolyToPoly(srcPoints, 0, dstPoints, 0, 4)
        if (!mapped) {
            return Bitmap.createBitmap(source)
        }

        val output = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, matrix, paint)
        return output
    }

    /**
     * Gentle single-pass luminance enhancement for laminated paper NIDs and holographic Smart Cards.
     * Tuned so thin Bengali matras and dense PDF417 bars stay sharp and unbroken.
     */
    fun enhanceForOcr(source: Bitmap): Bitmap {
        val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        val contrast = 1.32f
        val brightness = -10f
        val satMatrix = ColorMatrix().apply { setSaturation(0.10f) }
        val contrastMatrix = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, brightness,
                0f, contrast, 0f, 0f, brightness,
                0f, 0f, contrast, 0f, brightness,
                0f, 0f, 0f, 1f, 0f
            )
        )
        satMatrix.postConcat(contrastMatrix)
        paint.colorFilter = ColorMatrixColorFilter(satMatrix)
        canvas.drawBitmap(source, 0f, 0f, paint)
        return output
    }
}
