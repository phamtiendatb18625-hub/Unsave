package com.example.tiktokunsave

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect

enum class IconState {
    SAVED_ORANGE,
    UNSAVED_WHITE,
    UNKNOWN
}

data class DetectionResult(
    val state: IconState,
    val orangeRatio: Float,
    val whiteRatio: Float,
    val tapX: Float,
    val tapY: Float
) {
    fun shortLabel(): String = when (state) {
        IconState.SAVED_ORANGE -> "CAM (đã lưu)"
        IconState.UNSAVED_WHITE -> "TRẮNG (chưa lưu)"
        IconState.UNKNOWN -> "KHÔNG RÕ"
    }
}

object BookmarkColorDetector {
    // TikTok saved bookmark is warm yellow-orange (#FACE15 -> H≈49°, S≈0.92, V≈0.98)
    private const val ORANGE_HUE_MIN = 22f
    private const val ORANGE_HUE_MAX = 65f
    private const val ORANGE_SAT_MIN = 0.45f
    private const val ORANGE_VAL_MIN = 0.50f

    // Unsaved bookmark is white / light grey
    private const val WHITE_SAT_MAX = 0.22f
    private const val WHITE_VAL_MIN = 0.65f

    // Require enough matching pixels while guarding against full-screen yellow backgrounds
    private const val ORANGE_MIN_RATIO = 0.035f
    private const val ORANGE_MAX_RATIO = 0.65f
    private const val WHITE_MIN_RATIO = 0.035f

    fun analyze(bitmap: Bitmap, region: Rect, fallbackCenterX: Float, fallbackCenterY: Float): DetectionResult {
        val left = region.left.coerceIn(0, bitmap.width - 1)
        val top = region.top.coerceIn(0, bitmap.height - 1)
        val right = region.right.coerceIn(left + 1, bitmap.width)
        val bottom = region.bottom.coerceIn(top + 1, bitmap.height)

        val step = 2
        val hsv = FloatArray(3)
        var total = 0
        var orangeCount = 0
        var whiteCount = 0
        var sumOrangeX = 0L
        var sumOrangeY = 0L

        var y = top
        while (y < bottom) {
            var x = left
            while (x < right) {
                val pixel = bitmap.getPixel(x, y)
                Color.colorToHSV(pixel, hsv)
                val h = hsv[0]
                val s = hsv[1]
                val v = hsv[2]

                if (h in ORANGE_HUE_MIN..ORANGE_HUE_MAX && s >= ORANGE_SAT_MIN && v >= ORANGE_VAL_MIN) {
                    orangeCount++
                    sumOrangeX += x
                    sumOrangeY += y
                } else if (s <= WHITE_SAT_MAX && v >= WHITE_VAL_MIN) {
                    whiteCount++
                }
                total++
                x += step
            }
            y += step
        }

        if (total == 0) {
            return DetectionResult(IconState.UNKNOWN, 0f, 0f, fallbackCenterX, fallbackCenterY)
        }

        val orangeRatio = orangeCount.toFloat() / total
        val whiteRatio = whiteCount.toFloat() / total

        val tapX = if (orangeCount > 0) sumOrangeX.toFloat() / orangeCount else fallbackCenterX
        val tapY = if (orangeCount > 0) sumOrangeY.toFloat() / orangeCount else fallbackCenterY

        val state = when {
            orangeRatio in ORANGE_MIN_RATIO..ORANGE_MAX_RATIO -> IconState.SAVED_ORANGE
            whiteRatio >= WHITE_MIN_RATIO && orangeRatio < ORANGE_MIN_RATIO -> IconState.UNSAVED_WHITE
            else -> IconState.UNKNOWN
        }

        return DetectionResult(
            state = state,
            orangeRatio = orangeRatio,
            whiteRatio = whiteRatio,
            tapX = tapX,
            tapY = tapY
        )
    }
}
